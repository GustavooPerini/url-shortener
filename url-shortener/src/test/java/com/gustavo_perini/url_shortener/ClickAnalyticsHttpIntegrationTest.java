package com.gustavo_perini.url_shortener;

import static org.assertj.core.api.Assertions.assertThat;

import com.gustavo_perini.url_shortener.ShortLinkHttpTestClient.ClickStatsParams;
import com.gustavo_perini.url_shortener.web.ClickAnalyticsController.ClickStatsResponse;
import com.gustavo_perini.url_shortener.web.ClickAnalyticsController.ClickTimeBucketResponse;
import com.gustavo_perini.url_shortener.web.ClickAnalyticsController.ReferrerStatsResponse;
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

		ClickStatsResponse initialStats = client.getClickStats(shortCode);
		assertThat(initialStats).isEqualTo(new ClickStatsResponse(shortCode, 0L, List.of(), List.of()));

		clock.setInstant(firstClickAt);
		client.expectRedirect(shortCode, destinationUrl, "https://news.ycombinator.com/", "Mozilla/5.0 TestAgent");

		clock.setInstant(secondClickAt);
		client.expectRedirect(shortCode, destinationUrl, null, "curl/8.7.1");

		client.awaitTotalClicks(shortCode, 2L);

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
		client.awaitTotalClicks(shortCode, 1L);

		// Metadata inspections must not record Clicks.
		client.getLinkMetadata(shortCode);
		client.getLinkMetadata(shortCode);

		// Expire the Short Link and send multiple 410 Gone requests.
		clock.setInstant(expiresAt.plusSeconds(1));
		client.expectRedirectProblem(shortCode, HttpStatus.GONE);
		client.expectRedirectProblem(shortCode, HttpStatus.GONE);

		// Send 404 Not Found requests for both an unclaimed code and an alias we will claim afterward.
		client.expectRedirectProblem("StillUnknown404", HttpStatus.NOT_FOUND);
		String claimedAfter404 = "claimed-after-404-clicks";
		client.expectRedirectProblem(claimedAfter404, HttpStatus.NOT_FOUND);
		client.expectRedirectProblem(claimedAfter404, HttpStatus.NOT_FOUND);

		// Claim the previously 404'd alias without redirecting to it.
		client.createShortLink("https://example.com/claimed-later", claimedAfter404, null);

		// Redirect a sentinel link and wait for its Click to be ingested to drain the pipeline.
		String sentinelDestination = "https://example.com/sentinel-drain";
		String sentinelCode = (String) client.createShortLink(sentinelDestination, null, null).get("shortCode");
		client.expectRedirect(sentinelCode, sentinelDestination);
		client.awaitTotalClicks(sentinelCode, 1L);

		// Historical stats for the expired Short Link remain available and unchanged at 1.
		assertThat(client.getClickStats(shortCode)).isEqualTo(new ClickStatsResponse(
				shortCode,
				1L,
				List.of(new ClickTimeBucketResponse(Instant.parse("2026-12-02T00:00:00Z"), 1L)),
				List.of(new ReferrerStatsResponse("Direct", 1L))));

		// Earlier 404s for the now-claimed alias must not have recorded any Clicks.
		assertThat(client.getClickStats(claimedAfter404)).isEqualTo(
				new ClickStatsResponse(claimedAfter404, 0L, List.of(), List.of()));

		// Unclaimed unknown Short Code still returns 404 on /stats.
		assertStatsNotFound("StillUnknown404");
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

		client.awaitTotalClicks(customAlias, redirectCount);
		ClickStatsResponse burstStats = client.getClickStats(customAlias);
		assertThat(burstStats.topReferrers()).hasSize(10);
	}

	@Test
	void clicksOverTimeAggregatesClicksByDayByDefaultAndByHourWhenRequested() {
		String destinationUrl = "https://example.com/time-series-article";
		clock.setInstant(Instant.parse("2026-12-03T00:30:00Z"));
		String shortCode = (String) client.createShortLink(destinationUrl, null, null).get("shortCode");

		// Include early-morning UTC timestamps (01:15Z, 01:45Z) to prove bucketing uses UTC, not local timezone.
		clock.setInstant(Instant.parse("2026-12-03T01:15:00Z"));
		client.expectRedirect(shortCode, destinationUrl);

		clock.setInstant(Instant.parse("2026-12-03T01:45:00Z"));
		client.expectRedirect(shortCode, destinationUrl);

		clock.setInstant(Instant.parse("2026-12-03T14:30:00Z"));
		client.expectRedirect(shortCode, destinationUrl);

		clock.setInstant(Instant.parse("2026-12-05T08:05:00Z"));
		client.expectRedirect(shortCode, destinationUrl);

		client.awaitTotalClicks(shortCode, 4L);

		Map<?, ?> defaultStats = client.getClickStatsRaw(shortCode, ClickStatsParams.none());
		assertThat(defaultStats.get("shortCode")).isEqualTo(shortCode);
		assertThat(((Number) defaultStats.get("totalClicks")).longValue()).isEqualTo(4L);
		assertThat(defaultStats.get("clicksOverTime")).isEqualTo(List.of(
				Map.of("bucket", "2026-12-03T00:00:00Z", "clicks", 3),
				Map.of("bucket", "2026-12-05T00:00:00Z", "clicks", 1)));

		Map<?, ?> hourlyStats = client.getClickStatsRaw(shortCode, ClickStatsParams.granularity("HOUR"));
		assertThat(((Number) hourlyStats.get("totalClicks")).longValue()).isEqualTo(4L);
		assertThat(hourlyStats.get("clicksOverTime")).isEqualTo(List.of(
				Map.of("bucket", "2026-12-03T01:00:00Z", "clicks", 2),
				Map.of("bucket", "2026-12-03T14:00:00Z", "clicks", 1),
				Map.of("bucket", "2026-12-05T08:00:00Z", "clicks", 1)));

		Map<?, ?> explicitDayStats = client.getClickStatsRaw(shortCode, ClickStatsParams.granularity("DAY"));
		assertThat(explicitDayStats.get("clicksOverTime")).isEqualTo(defaultStats.get("clicksOverTime"));
	}

	@Test
	void topReferrersRanksByClickCountAndGroupsMissingReferrersCleanly() {
		String destinationUrl = "https://example.com/referrer-breakdown";
		clock.setInstant(Instant.parse("2026-12-04T12:00:00Z"));
		String shortCode = (String) client.createShortLink(destinationUrl, null, null).get("shortCode");

		client.expectRedirect(shortCode, destinationUrl, "https://news.ycombinator.com/", "Agent/1");
		client.expectRedirect(shortCode, destinationUrl, "https://news.ycombinator.com/", "Agent/2");
		client.expectRedirect(shortCode, destinationUrl, "https://news.ycombinator.com/", "Agent/3");
		client.expectRedirect(shortCode, destinationUrl, null, "Agent/4");
		client.expectRedirect(shortCode, destinationUrl, "   ", "Agent/5");
		client.expectRedirect(shortCode, destinationUrl, "https://lobste.rs/", "Agent/6");
		client.expectRedirect(shortCode, destinationUrl, "https://lobste.rs/", "Agent/7");
		client.expectRedirect(shortCode, destinationUrl, "https://beta.example/", "Agent/8");
		client.expectRedirect(shortCode, destinationUrl, "https://alpha.example/", "Agent/9");

		client.awaitTotalClicks(shortCode, 9L);

		Map<?, ?> stats = client.getClickStatsRaw(shortCode, ClickStatsParams.none());
		assertThat(((Number) stats.get("totalClicks")).longValue()).isEqualTo(9L);
		assertThat(stats.get("topReferrers")).isEqualTo(List.of(
				Map.of("referrer", "https://news.ycombinator.com/", "clicks", 3),
				Map.of("referrer", "Direct", "clicks", 2),
				Map.of("referrer", "https://lobste.rs/", "clicks", 2),
				Map.of("referrer", "https://alpha.example/", "clicks", 1),
				Map.of("referrer", "https://beta.example/", "clicks", 1)));
	}

	@Test
	void fromAndToFiltersRestrictTotalClicksTimeSeriesAndTopReferrers() {
		String destinationUrl = "https://example.com/filtered-analytics";
		clock.setInstant(Instant.parse("2026-12-06T08:00:00Z"));
		String shortCode = (String) client.createShortLink(destinationUrl, null, null).get("shortCode");

		clock.setInstant(Instant.parse("2026-12-06T09:00:00Z"));
		client.expectRedirect(shortCode, destinationUrl, "https://before.example/", "Agent/1");

		clock.setInstant(Instant.parse("2026-12-06T10:00:00Z"));
		client.expectRedirect(shortCode, destinationUrl, "https://window.example/", "Agent/2");

		clock.setInstant(Instant.parse("2026-12-06T11:30:00Z"));
		client.expectRedirect(shortCode, destinationUrl, null, "Agent/3");

		clock.setInstant(Instant.parse("2026-12-07T10:00:00Z"));
		client.expectRedirect(shortCode, destinationUrl, "https://window.example/", "Agent/4");

		clock.setInstant(Instant.parse("2026-12-07T10:00:01Z"));
		client.expectRedirect(shortCode, destinationUrl, "https://after.example/", "Agent/5");

		client.awaitTotalClicks(shortCode, 5L);

		// Bounded inclusive window [from, to] with HOUR granularity.
		Map<?, ?> bounded = client.getClickStatsRaw(
				shortCode, ClickStatsParams.of("2026-12-06T10:00:00Z", "2026-12-07T10:00:00Z", "HOUR"));
		assertThat(((Number) bounded.get("totalClicks")).longValue()).isEqualTo(3L);
		assertThat(bounded.get("clicksOverTime")).isEqualTo(List.of(
				Map.of("bucket", "2026-12-06T10:00:00Z", "clicks", 1),
				Map.of("bucket", "2026-12-06T11:00:00Z", "clicks", 1),
				Map.of("bucket", "2026-12-07T10:00:00Z", "clicks", 1)));
		assertThat(bounded.get("topReferrers")).isEqualTo(List.of(
				Map.of("referrer", "https://window.example/", "clicks", 2),
				Map.of("referrer", "Direct", "clicks", 1)));

		// Lower bound (from) only.
		Map<?, ?> fromOnly = client.getClickStatsRaw(shortCode, ClickStatsParams.from("2026-12-07T00:00:00Z"));
		assertThat(((Number) fromOnly.get("totalClicks")).longValue()).isEqualTo(2L);
		assertThat(fromOnly.get("clicksOverTime")).isEqualTo(List.of(
				Map.of("bucket", "2026-12-07T00:00:00Z", "clicks", 2)));
		assertThat(fromOnly.get("topReferrers")).isEqualTo(List.of(
				Map.of("referrer", "https://after.example/", "clicks", 1),
				Map.of("referrer", "https://window.example/", "clicks", 1)));

		// Upper bound (to) only.
		Map<?, ?> toOnly = client.getClickStatsRaw(shortCode, ClickStatsParams.to("2026-12-06T10:00:00Z"));
		assertThat(((Number) toOnly.get("totalClicks")).longValue()).isEqualTo(2L);
		assertThat(toOnly.get("clicksOverTime")).isEqualTo(List.of(
				Map.of("bucket", "2026-12-06T00:00:00Z", "clicks", 2)));
		assertThat(toOnly.get("topReferrers")).isEqualTo(List.of(
				Map.of("referrer", "https://before.example/", "clicks", 1),
				Map.of("referrer", "https://window.example/", "clicks", 1)));

		// Exact single-instant window (from == to).
		Map<?, ?> exactInstant = client.getClickStatsRaw(
				shortCode, ClickStatsParams.range("2026-12-06T10:00:00Z", "2026-12-06T10:00:00Z"));
		assertThat(((Number) exactInstant.get("totalClicks")).longValue()).isEqualTo(1L);
		assertThat(exactInstant.get("topReferrers")).isEqualTo(List.of(
				Map.of("referrer", "https://window.example/", "clicks", 1)));

		// Empty window outside recorded Clicks.
		Map<?, ?> emptyWindow = client.getClickStatsRaw(
				shortCode, ClickStatsParams.range("2026-12-10T00:00:00Z", "2026-12-11T00:00:00Z"));
		assertThat(((Number) emptyWindow.get("totalClicks")).longValue()).isEqualTo(0L);
		assertThat(emptyWindow.get("clicksOverTime")).isEqualTo(List.of());
		assertThat(emptyWindow.get("topReferrers")).isEqualTo(List.of());
	}

	@Test
	void invalidQueryParametersReturn400ProblemDetail() {
		String shortCode = (String) client.createShortLink("https://example.com/validation-stats", null, null)
				.get("shortCode");

		ProblemDetail fromAfterTo = client.expectClickStatsProblem(
				shortCode,
				ClickStatsParams.range("2026-12-07T00:00:00Z", "2026-12-06T00:00:00Z"),
				HttpStatus.BAD_REQUEST);
		assertThat(fromAfterTo.getStatus()).isEqualTo(400);
		assertThat(fromAfterTo.getTitle()).isEqualTo("Invalid Click Stats Query");
		assertThat(fromAfterTo.getDetail()).contains("from").contains("to");

		assertStatsBadRequest(shortCode, ClickStatsParams.from("not-a-timestamp"));
		assertStatsBadRequest(shortCode, ClickStatsParams.from("2026-12-06"));
		assertStatsBadRequest(shortCode, ClickStatsParams.from("2026-12-06T10:00:00"));
		assertStatsBadRequest(shortCode, ClickStatsParams.to("not-a-timestamp"));
		assertStatsBadRequest(shortCode, ClickStatsParams.granularity("WEEK"));
		assertStatsBadRequest(shortCode, ClickStatsParams.granularity("MINUTE"));
		assertStatsBadRequest(shortCode, ClickStatsParams.granularity("day"));
	}

	private void assertStatsBadRequest(String shortCode, ClickStatsParams params) {
		ProblemDetail problem = client.expectClickStatsProblem(shortCode, params, HttpStatus.BAD_REQUEST);
		assertThat(problem.getStatus()).isEqualTo(400);
		assertThat(problem.getTitle()).isNotBlank();
		assertThat(problem.getDetail()).isNotBlank();
	}

	@Test
	@SuppressWarnings("unchecked")
	void openApiSpecDocumentsClickStatsEndpoint() {
		Map<String, Object> spec = (Map<String, Object>) client.getOpenApiSpec();
		Map<String, Object> paths = (Map<String, Object>) spec.get("paths");
		assertThat(paths).containsKey("/api/v1/links/{shortCode}/stats");

		Map<String, Object> getStats = (Map<String, Object>) ((Map<String, Object>) paths
				.get("/api/v1/links/{shortCode}/stats")).get("get");
		List<Map<String, Object>> parameters = (List<Map<String, Object>>) getStats.get("parameters");
		assertThat(parameters)
				.extracting(param -> (String) param.get("name"))
				.contains("shortCode", "from", "to", "granularity");
		Map<String, Object> granularityParam = parameters.stream()
				.filter(param -> "granularity".equals(param.get("name")))
				.findFirst()
				.orElseThrow();
		Map<String, Object> granularitySchema = (Map<String, Object>) granularityParam.get("schema");
		assertThat((List<String>) granularitySchema.get("enum")).containsExactly("HOUR", "DAY");
		assertThat(granularitySchema.get("default")).isEqualTo("DAY");

		Map<String, Object> responses = (Map<String, Object>) getStats.get("responses");
		assertThat(responses).containsKeys("200", "400", "404");

		Map<String, Object> components = (Map<String, Object>) spec.get("components");
		Map<String, Object> schemas = (Map<String, Object>) components.get("schemas");
		Map<String, Object> statsSchema = (Map<String, Object>) schemas.get("ClickStatsResponse");
		assertThat(statsSchema).isNotNull();
		Map<String, Object> properties = (Map<String, Object>) statsSchema.get("properties");
		assertThat(properties).containsKeys("shortCode", "totalClicks", "clicksOverTime", "topReferrers");

		Map<String, Object> bucketSchema = (Map<String, Object>) schemas.get("ClickTimeBucketResponse");
		assertThat(bucketSchema).isNotNull();
		assertThat((Map<String, Object>) bucketSchema.get("properties")).containsKeys("bucket", "clicks");

		Map<String, Object> referrerSchema = (Map<String, Object>) schemas.get("ReferrerStatsResponse");
		assertThat(referrerSchema).isNotNull();
		assertThat((Map<String, Object>) referrerSchema.get("properties")).containsKeys("referrer", "clicks");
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
