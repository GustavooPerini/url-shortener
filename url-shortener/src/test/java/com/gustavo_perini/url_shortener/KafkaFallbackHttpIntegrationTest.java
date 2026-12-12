package com.gustavo_perini.url_shortener;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.Map;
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
import org.testcontainers.utility.DockerImageName;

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
	void redirectsStillReturn302WithoutBlockingAndLogFailureWhenKafkaStops(CapturedOutput output) {
		String activeDestination = "https://example.com/kafka-resilient";
		String activeCode = (String) client.createShortLink(activeDestination, null, null).get("shortCode");

		// Verify normal Click ingestion before simulating Kafka outage.
		client.expectRedirect(activeCode, activeDestination);
		await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
			Map<?, ?> stats = client.getClickStats(activeCode);
			assertThat(((Number) stats.get("totalClicks")).longValue()).isEqualTo(1L);
		});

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
		Map<?, ?> stats = client.getClickStats(activeCode);
		assertThat(stats.get("shortCode")).isEqualTo(activeCode);
		assertThat(((Number) stats.get("totalClicks")).longValue()).isEqualTo(1L);

		// Failed async publish is logged.
		await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(output.getOut())
				.contains("Failed to publish Click event for Short Code '" + activeCode + "'"));
	}

}
