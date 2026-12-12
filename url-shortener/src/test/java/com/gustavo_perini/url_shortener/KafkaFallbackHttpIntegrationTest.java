package com.gustavo_perini.url_shortener;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.gustavo_perini.url_shortener.web.ClickAnalyticsController.ClickStatsResponse;
import com.gustavo_perini.url_shortener.web.ClickAnalyticsController.ClickTimeBucketResponse;
import com.gustavo_perini.url_shortener.web.ClickAnalyticsController.ReferrerStatsResponse;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
@ExtendWith(OutputCaptureExtension.class)
@Import(TestClockConfiguration.class)
@SpringBootTest(
		webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
		properties = "app.shortener.base-url=https://sho.rt"
)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class KafkaFallbackHttpIntegrationTest {

	@Container
	@ServiceConnection
	static PostgreSQLContainer postgres = TestcontainersConfiguration.newPostgresContainer();

	@Container
	@ServiceConnection(name = "redis")
	static GenericContainer<?> redis = TestcontainersConfiguration.newRedisContainer();

	@Container
	@ServiceConnection
	static KafkaContainer kafka = TestcontainersConfiguration.newKafkaContainer();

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
	void redirectsStillReturn302WithoutBlockingAndLogFailureWhenKafkaStops(CapturedOutput output) {
		String activeDestination = "https://example.com/kafka-resilient";
		String activeCode = (String) client.createShortLink(activeDestination, null, null).get("shortCode");

		// Verify normal Click ingestion before simulating Kafka outage.
		client.expectRedirect(activeCode, activeDestination);
		client.awaitTotalClicks(activeCode, 1L);

		kafka.stop();

		// Active redirects must still return 302 cleanly without blocking on Kafka producer timeouts.
		long startNanos = System.nanoTime();
		client.expectRedirect(activeCode, activeDestination, "https://example.org/outage", "OutageAgent/1.0");
		long elapsedMillis = Duration.ofNanos(System.nanoTime() - startNanos).toMillis();
		assertThat(elapsedMillis).isLessThan(500L);

		// Creating and redirecting a brand-new Short Link also succeeds during Kafka outage.
		String newDestination = "https://example.com/created-during-kafka-outage";
		String newCode = (String) client.createShortLink(newDestination, "kafka-outage-alias", null).get("shortCode");
		client.expectRedirect(newCode, newDestination);

		// Stats endpoint continues serving previously persisted totals from PostgreSQL.
		Instant expectedDayBucket = TestClockConfiguration.DEFAULT_INSTANT.truncatedTo(ChronoUnit.DAYS);
		assertThat(client.getClickStats(activeCode)).isEqualTo(new ClickStatsResponse(
				activeCode,
				1L,
				List.of(new ClickTimeBucketResponse(expectedDayBucket, 1L)),
				List.of(new ReferrerStatsResponse("Direct", 1L))));

		// Failed async publish is logged.
		await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(output.getOut())
				.contains("Failed to publish Click event for Short Code '" + activeCode + "'"));
	}

}
