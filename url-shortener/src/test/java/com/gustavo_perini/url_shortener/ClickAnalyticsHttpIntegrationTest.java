package com.gustavo_perini.url_shortener;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.jdbc.core.simple.JdbcClient;

@Import({ TestcontainersConfiguration.class, TestClockConfiguration.class })
@SpringBootTest(
		webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
		properties = "app.shortener.base-url=https://sho.rt"
)
class ClickAnalyticsHttpIntegrationTest {

	@LocalServerPort
	private int port;

	@Autowired
	private MutableClock clock;

	@Autowired
	private JdbcClient jdbcClient;

	private ShortLinkHttpTestClient client;

	@BeforeEach
	void setUp() {
		clock.setInstant(TestClockConfiguration.DEFAULT_INSTANT);
		client = new ShortLinkHttpTestClient(port);
	}

	@Test
	void activeRedirectsPublishClicksViaKafkaAndReportTotalClicksOnStatsEndpoint() {
		Instant createdAt = Instant.parse("2026-12-01T10:00:00Z");
		Instant firstClickAt = Instant.parse("2026-12-01T10:05:00Z");
		Instant secondClickAt = Instant.parse("2026-12-01T10:10:00Z");
		clock.setInstant(createdAt);

		String destinationUrl = "https://example.com/tracked-article";
		String shortCode = (String) client.createShortLink(destinationUrl, null, null).get("shortCode");

		Map<?, ?> initialStats = client.getClickStats(shortCode);
		assertThat(initialStats.get("shortCode")).isEqualTo(shortCode);
		assertThat(((Number) initialStats.get("totalClicks")).longValue()).isEqualTo(0L);

		clock.setInstant(firstClickAt);
		client.expectRedirect(shortCode, destinationUrl, "https://news.ycombinator.com/", "Mozilla/5.0 TestAgent");

		clock.setInstant(secondClickAt);
		client.expectRedirect(shortCode, destinationUrl, null, "curl/8.7.1");

		await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
			Map<?, ?> stats = client.getClickStats(shortCode);
			assertThat(stats.get("shortCode")).isEqualTo(shortCode);
			assertThat(((Number) stats.get("totalClicks")).longValue()).isEqualTo(2L);
		});

		List<PersistedClick> persistedClicks = jdbcClient.sql("""
				SELECT c.clicked_at, c.referrer, c.user_agent
				FROM clicks c
				JOIN short_links sl ON sl.id = c.short_link_id
				WHERE sl.short_code = :shortCode
				ORDER BY c.clicked_at ASC
				""")
				.param("shortCode", shortCode)
				.query((rs, rowNum) -> new PersistedClick(
						rs.getObject("clicked_at", OffsetDateTime.class).toInstant(),
						rs.getString("referrer"),
						rs.getString("user_agent")))
				.list();

		assertThat(persistedClicks).containsExactly(
				new PersistedClick(firstClickAt, "https://news.ycombinator.com/", "Mozilla/5.0 TestAgent"),
				new PersistedClick(secondClickAt, null, "curl/8.7.1"));
	}

	@Test
	void getClickStatsReturns404ProblemDetailForUnknownAndWrongCaseShortCodes() {
		client.createShortLink("https://example.com/stats-case", "StatsCase", null);

		assertStatsNotFound("NoSuchStats1");
		assertStatsNotFound("statscase");
	}

	@Test
	void notFoundGoneAndMetadataRequestsDoNotCountAsClicks() {
		Instant createdAt = Instant.parse("2026-12-02T10:00:00Z");
		Instant expiresAt = createdAt.plus(Duration.ofMinutes(10));
		clock.setInstant(createdAt);

		String destinationUrl = "https://example.com/expiring-tracked";
		String shortCode = (String) client.createShortLink(destinationUrl, null, expiresAt).get("shortCode");

		// Record one active Click before expiration.
		client.expectRedirect(shortCode, destinationUrl);
		await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
			Map<?, ?> stats = client.getClickStats(shortCode);
			assertThat(((Number) stats.get("totalClicks")).longValue()).isEqualTo(1L);
		});

		// Metadata inspections must not record Clicks.
		client.getLinkMetadata(shortCode);
		client.getLinkMetadata(shortCode);

		// Expire the Short Link and send multiple 410 Gone requests.
		clock.setInstant(expiresAt.plusSeconds(1));
		client.expectRedirectProblem(shortCode, HttpStatus.GONE);
		client.expectRedirectProblem(shortCode, HttpStatus.GONE);

		// Send 404 Not Found requests.
		client.expectRedirectProblem("UnknownClick404", HttpStatus.NOT_FOUND);
		client.expectRedirectProblem("UnknownClick404", HttpStatus.NOT_FOUND);

		// Redirect a sentinel link and wait for its Click to be ingested to drain the pipeline.
		String sentinelDestination = "https://example.com/sentinel-drain";
		String sentinelCode = (String) client.createShortLink(sentinelDestination, null, null).get("shortCode");
		client.expectRedirect(sentinelCode, sentinelDestination);
		await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
			Map<?, ?> sentinelStats = client.getClickStats(sentinelCode);
			assertThat(((Number) sentinelStats.get("totalClicks")).longValue()).isEqualTo(1L);
		});

		// Historical stats for the expired Short Link remain available and unchanged at 1.
		Map<?, ?> expiredStats = client.getClickStats(shortCode);
		assertThat(expiredStats.get("shortCode")).isEqualTo(shortCode);
		assertThat(((Number) expiredStats.get("totalClicks")).longValue()).isEqualTo(1L);

		// Unknown Short Code still returns 404 on /stats.
		assertStatsNotFound("UnknownClick404");
	}

	@Test
	void burstOfActiveRedirectsIncludingRedisCacheHitsAreBatchPersisted() {
		String destinationUrl = "https://example.com/burst-target";
		String customAlias = "burst-clicks-test";
		client.createShortLink(destinationUrl, customAlias, null);

		int redirectCount = 25;
		for (int i = 0; i < redirectCount; i++) {
			client.expectRedirect(customAlias, destinationUrl, "https://referrer.example/" + i, "BurstAgent/" + i);
		}

		await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
			Map<?, ?> stats = client.getClickStats(customAlias);
			assertThat(stats.get("shortCode")).isEqualTo(customAlias);
			assertThat(((Number) stats.get("totalClicks")).longValue()).isEqualTo(redirectCount);
		});
	}

	@Test
	@SuppressWarnings("unchecked")
	void openApiSpecDocumentsClickStatsEndpoint() {
		Map<String, Object> spec = (Map<String, Object>) client.getOpenApiSpec();
		Map<String, Object> paths = (Map<String, Object>) spec.get("paths");
		assertThat(paths).containsKey("/api/v1/links/{shortCode}/stats");

		Map<String, Object> getStats = (Map<String, Object>) ((Map<String, Object>) paths
				.get("/api/v1/links/{shortCode}/stats")).get("get");
		Map<String, Object> responses = (Map<String, Object>) getStats.get("responses");
		assertThat(responses).containsKeys("200", "404");

		Map<String, Object> components = (Map<String, Object>) spec.get("components");
		Map<String, Object> schemas = (Map<String, Object>) components.get("schemas");
		Map<String, Object> statsSchema = (Map<String, Object>) schemas.get("ClickStatsResponse");
		assertThat(statsSchema).isNotNull();
		Map<String, Object> properties = (Map<String, Object>) statsSchema.get("properties");
		assertThat(properties).containsKeys("shortCode", "totalClicks");
	}

	private void assertStatsNotFound(String shortCode) {
		ProblemDetail problem = client.expectClickStatsProblem(shortCode, HttpStatus.NOT_FOUND);
		assertThat(problem.getStatus()).isEqualTo(404);
		assertThat(problem.getTitle()).isEqualTo("Short Link Not Found");
		assertThat(problem.getDetail()).contains(shortCode);
	}

	private record PersistedClick(Instant clickedAt, String referrer, String userAgent) {
	}

}
