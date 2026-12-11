package com.gustavo_perini.url_shortener;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

@Testcontainers
@Import(TestClockConfiguration.class)
@SpringBootTest(
		webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
		properties = "app.shortener.base-url=https://sho.rt"
)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class RedisFallbackHttpIntegrationTest {

	@Container
	@ServiceConnection
	static PostgreSQLContainer postgres = new PostgreSQLContainer(DockerImageName.parse("postgres:17-alpine"));

	@Container
	@ServiceConnection(name = "redis")
	static GenericContainer<?> redis = new GenericContainer<>(DockerImageName.parse("redis:7-alpine"))
			.withExposedPorts(6379);

	@LocalServerPort
	private int port;

	@Autowired
	private MutableClock clock;

	private RestTestClient restClient;

	@BeforeEach
	void setUp() {
		clock.setInstant(TestClockConfiguration.DEFAULT_INSTANT);
		HttpClient noRedirectClient = HttpClient.newBuilder()
				.followRedirects(HttpClient.Redirect.NEVER)
				.build();
		restClient = RestTestClient.bindToServer(new JdkClientHttpRequestFactory(noRedirectClient))
				.baseUrl("http://localhost:" + port)
				.build();
	}

	@Test
	void redirectsAndLinkCreationFallBackToPostgresWhenRedisStops() {
		Instant now = Instant.parse("2026-12-01T10:00:00Z");
		Instant expiresAt = now.plus(Duration.ofMinutes(10));
		clock.setInstant(now);

		String activeDestination = "https://example.com/resilient-active";
		String activeCode = (String) createShortLink(activeDestination, null, null).get("shortCode");
		String expiringCode = (String) createShortLink("https://example.com/resilient-expiring", null, expiresAt)
				.get("shortCode");

		// Establish a live Redis connection and populate the cache before simulating an outage.
		restClient.get()
				.uri("/{shortCode}", activeCode)
				.exchange()
				.expectStatus().isFound()
				.expectHeader().valueEquals(HttpHeaders.LOCATION, activeDestination);

		redis.stop();

		// Active redirect falls back to PostgreSQL.
		restClient.get()
				.uri("/{shortCode}", activeCode)
				.exchange()
				.expectStatus().isFound()
				.expectHeader().valueEquals(HttpHeaders.LOCATION, activeDestination)
				.expectHeader().valueEquals(HttpHeaders.CACHE_CONTROL, "no-store");

		// Unknown Short Code still returns 404 ProblemDetail.
		ProblemDetail notFound = expectProblem("MissingDuringOutage", HttpStatus.NOT_FOUND);
		assertThat(notFound.getStatus()).isEqualTo(404);
		assertThat(notFound.getTitle()).isEqualTo("Short Link Not Found");

		// Expired Short Link still returns 410 ProblemDetail.
		clock.setInstant(expiresAt.plusSeconds(1));
		ProblemDetail expired = expectProblem(expiringCode, HttpStatus.GONE);
		assertThat(expired.getStatus()).isEqualTo(410);
		assertThat(expired.getTitle()).isEqualTo("Short Link Expired");

		// Creating new Short Links (Custom Alias and auto-generated) succeeds despite Redis eviction failure.
		String newAlias = "outage-alias";
		String aliasDestination = "https://example.com/created-during-outage";
		createShortLink(aliasDestination, newAlias, null);

		restClient.get()
				.uri("/{shortCode}", newAlias)
				.exchange()
				.expectStatus().isFound()
				.expectHeader().valueEquals(HttpHeaders.LOCATION, aliasDestination)
				.expectHeader().valueEquals(HttpHeaders.CACHE_CONTROL, "no-store");

		String generatedDestination = "https://example.com/generated-during-outage";
		String generatedCode = (String) createShortLink(generatedDestination, null, null).get("shortCode");
		restClient.get()
				.uri("/{shortCode}", generatedCode)
				.exchange()
				.expectStatus().isFound()
				.expectHeader().valueEquals(HttpHeaders.LOCATION, generatedDestination)
				.expectHeader().valueEquals(HttpHeaders.CACHE_CONTROL, "no-store");
	}

	private Map<?, ?> createShortLink(String destinationUrl, String customAlias, Instant expiresAt) {
		LinkedHashMap<String, Object> payload = new LinkedHashMap<>();
		payload.put("destinationUrl", destinationUrl);
		if (customAlias != null) {
			payload.put("customAlias", customAlias);
		}
		if (expiresAt != null) {
			payload.put("expiresAt", expiresAt.toString());
		}
		Map<?, ?> body = restClient.post()
				.uri("/api/v1/links")
				.contentType(MediaType.APPLICATION_JSON)
				.body(payload)
				.exchange()
				.expectStatus().isCreated()
				.expectBody(Map.class)
				.returnResult()
				.getResponseBody();
		assertThat(body).isNotNull();
		return body;
	}

	private ProblemDetail expectProblem(String shortCode, HttpStatus expectedStatus) {
		ProblemDetail problem = restClient.get()
				.uri("/{shortCode}", shortCode)
				.exchange()
				.expectStatus().isEqualTo(expectedStatus.value())
				.expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
				.expectBody(ProblemDetail.class)
				.returnResult()
				.getResponseBody();
		assertThat(problem).isNotNull();
		return problem;
	}

}
