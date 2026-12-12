package com.gustavo_perini.url_shortener;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.test.annotation.DirtiesContext;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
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

	@Container
	@ServiceConnection
	static KafkaContainer kafka = new KafkaContainer(DockerImageName.parse("apache/kafka-native:4.0.0"));

	@LocalServerPort
	private int port;

	@Autowired
	private MutableClock clock;

	private ShortLinkHttpTestClient client;

	@BeforeEach
	void setUp() {
		clock.setInstant(TestClockConfiguration.DEFAULT_INSTANT);
		client = new ShortLinkHttpTestClient(port);
	}

	@Test
	void redirectsAndLinkCreationFallBackToPostgresWhenRedisStops() {
		Instant now = Instant.parse("2026-12-01T10:00:00Z");
		Instant expiresAt = now.plus(Duration.ofMinutes(10));
		clock.setInstant(now);

		String activeDestination = "https://example.com/resilient-active";
		String activeCode = (String) client.createShortLink(activeDestination, null, null).get("shortCode");
		String expiringCode = (String) client.createShortLink("https://example.com/resilient-expiring", null, expiresAt)
				.get("shortCode");

		// Establish a live Redis connection and populate the cache before simulating an outage.
		client.expectRedirect(activeCode, activeDestination);

		redis.stop();

		// Active redirect falls back to PostgreSQL.
		client.expectRedirect(activeCode, activeDestination);

		// Unknown Short Code still returns 404 ProblemDetail.
		ProblemDetail notFound = client.expectRedirectProblem("MissingDuringOutage", HttpStatus.NOT_FOUND);
		assertThat(notFound.getStatus()).isEqualTo(404);
		assertThat(notFound.getTitle()).isEqualTo("Short Link Not Found");

		// Expired Short Link still returns 410 ProblemDetail.
		clock.setInstant(expiresAt.plusSeconds(1));
		ProblemDetail expired = client.expectRedirectProblem(expiringCode, HttpStatus.GONE);
		assertThat(expired.getStatus()).isEqualTo(410);
		assertThat(expired.getTitle()).isEqualTo("Short Link Expired");

		// Creating new Short Links (Custom Alias and auto-generated) succeeds despite Redis eviction failure.
		String newAlias = "outage-alias";
		String aliasDestination = "https://example.com/created-during-outage";
		client.createShortLink(aliasDestination, newAlias, null);
		client.expectRedirect(newAlias, aliasDestination);

		String generatedDestination = "https://example.com/generated-during-outage";
		String generatedCode = (String) client.createShortLink(generatedDestination, null, null).get("shortCode");
		client.expectRedirect(generatedCode, generatedDestination);
	}

}
