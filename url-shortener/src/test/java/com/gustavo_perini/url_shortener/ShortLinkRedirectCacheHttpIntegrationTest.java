package com.gustavo_perini.url_shortener;

import static org.assertj.core.api.Assertions.assertThat;

import com.gustavo_perini.url_shortener.shortlink.ShortCodeCodec;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.client.RestTestClient;

@Import({ TestcontainersConfiguration.class, TestClockConfiguration.class })
@SpringBootTest(
		webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
		properties = "app.shortener.base-url=https://sho.rt"
)
class ShortLinkRedirectCacheHttpIntegrationTest {

	private static final String CACHE_KEY_PREFIX = "short-link:";

	@LocalServerPort
	private int port;

	@Autowired
	private MutableClock clock;

	@Autowired
	private StringRedisTemplate redisTemplate;

	@Autowired
	private JdbcClient jdbcClient;

	@Autowired
	private ShortCodeCodec shortCodeCodec;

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
	void activeNonExpiringShortLinkIsCachedWith24HourTtlAndServedFromRedisOnHit() {
		String destinationUrl = "https://example.com/cached-non-expiring";
		String shortCode = (String) createShortLink(destinationUrl, null, null).get("shortCode");

		restClient.get()
				.uri("/{shortCode}", shortCode)
				.exchange()
				.expectStatus().isFound()
				.expectHeader().valueEquals(HttpHeaders.LOCATION, destinationUrl)
				.expectHeader().valueEquals(HttpHeaders.CACHE_CONTROL, "no-store");

		Long ttlSeconds = redisTemplate.getExpire(CACHE_KEY_PREFIX + shortCode, TimeUnit.SECONDS);
		assertThat(ttlSeconds)
				.isNotNull()
				.isGreaterThan(Duration.ofHours(23).plusMinutes(59).toSeconds())
				.isLessThanOrEqualTo(Duration.ofHours(24).toSeconds());

		// Remove the row from PostgreSQL to verify subsequent redirects are served from Redis.
		int deleted = jdbcClient.sql("DELETE FROM short_links WHERE short_code = :shortCode")
				.param("shortCode", shortCode)
				.update();
		assertThat(deleted).isEqualTo(1);

		restClient.get()
				.uri("/{shortCode}", shortCode)
				.exchange()
				.expectStatus().isFound()
				.expectHeader().valueEquals(HttpHeaders.LOCATION, destinationUrl)
				.expectHeader().valueEquals(HttpHeaders.CACHE_CONTROL, "no-store");
	}

	@Test
	void expiringShortLinkUsesExpirationAlignedTtlCappedAt24Hours() {
		Instant now = Instant.parse("2026-11-01T10:00:00Z");
		clock.setInstant(now);

		String shortLivedCode = (String) createShortLink(
				"https://example.com/short-lived", null, now.plus(Duration.ofMinutes(5))).get("shortCode");
		String longLivedCode = (String) createShortLink(
				"https://example.com/long-lived", null, now.plus(Duration.ofHours(48))).get("shortCode");

		restClient.get()
				.uri("/{shortCode}", shortLivedCode)
				.exchange()
				.expectStatus().isFound()
				.expectHeader().valueEquals(HttpHeaders.LOCATION, "https://example.com/short-lived");

		Long shortLivedTtlSeconds = redisTemplate.getExpire(CACHE_KEY_PREFIX + shortLivedCode, TimeUnit.SECONDS);
		assertThat(shortLivedTtlSeconds)
				.isNotNull()
				.isGreaterThan(Duration.ofMinutes(4).plusSeconds(50).toSeconds())
				.isLessThanOrEqualTo(Duration.ofMinutes(5).toSeconds());

		restClient.get()
				.uri("/{shortCode}", longLivedCode)
				.exchange()
				.expectStatus().isFound()
				.expectHeader().valueEquals(HttpHeaders.LOCATION, "https://example.com/long-lived");

		Long longLivedTtlSeconds = redisTemplate.getExpire(CACHE_KEY_PREFIX + longLivedCode, TimeUnit.SECONDS);
		assertThat(longLivedTtlSeconds)
				.isNotNull()
				.isGreaterThan(Duration.ofHours(23).plusMinutes(59).toSeconds())
				.isLessThanOrEqualTo(Duration.ofHours(24).toSeconds());
	}

	@Test
	void cachedActiveShortLinkTransitionsTo410GoneImmediatelyWhenClockReachesExpiresAt() {
		Instant createdAt = Instant.parse("2026-11-02T10:00:00Z");
		Instant expiresAt = createdAt.plus(Duration.ofHours(1));
		clock.setInstant(createdAt);
		String destinationUrl = "https://example.com/cached-then-expired";

		String shortCode = (String) createShortLink(destinationUrl, null, expiresAt).get("shortCode");

		// Warm Redis cache while active.
		restClient.get()
				.uri("/{shortCode}", shortCode)
				.exchange()
				.expectStatus().isFound()
				.expectHeader().valueEquals(HttpHeaders.LOCATION, destinationUrl);

		// Verify hit right before expiry still redirects.
		clock.setInstant(expiresAt.minusMillis(1));
		restClient.get()
				.uri("/{shortCode}", shortCode)
				.exchange()
				.expectStatus().isFound()
				.expectHeader().valueEquals(HttpHeaders.LOCATION, destinationUrl);

		// Advance Clock to expiresAt while the active entry is still alive in Redis wall-clock time.
		clock.setInstant(expiresAt);
		ProblemDetail problem = expectProblem(shortCode, HttpStatus.GONE);
		assertThat(problem.getStatus()).isEqualTo(410);
		assertThat(problem.getTitle()).isEqualTo("Short Link Expired");
		assertThat(problem.getDetail()).contains(shortCode);

		Long negativeTtlSeconds = redisTemplate.getExpire(CACHE_KEY_PREFIX + shortCode, TimeUnit.SECONDS);
		assertThat(negativeTtlSeconds)
				.isNotNull()
				.isGreaterThan(50L)
				.isLessThanOrEqualTo(60L);
	}

	@Test
	void unknownShortCodeIsNegativelyCachedFor60SecondsWithoutHittingPostgres() {
		String unknownCode = "NoSuchNeg404";

		ProblemDetail first = expectProblem(unknownCode, HttpStatus.NOT_FOUND);
		assertThat(first.getStatus()).isEqualTo(404);
		assertThat(first.getTitle()).isEqualTo("Short Link Not Found");

		Long ttlSeconds = redisTemplate.getExpire(CACHE_KEY_PREFIX + unknownCode, TimeUnit.SECONDS);
		assertThat(ttlSeconds)
				.isNotNull()
				.isGreaterThan(50L)
				.isLessThanOrEqualTo(60L);

		// Insert directly into PostgreSQL (bypassing API write eviction) to prove the next lookup hits Redis.
		jdbcClient.sql("""
				INSERT INTO short_links (short_code, destination_url, is_custom_alias, created_at, expires_at)
				VALUES (:shortCode, :destinationUrl, true, :createdAt, NULL)
				""")
				.param("shortCode", unknownCode)
				.param("destinationUrl", "https://example.com/bypassed-write-eviction")
				.param("createdAt", OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC))
				.update();

		ProblemDetail cached = expectProblem(unknownCode, HttpStatus.NOT_FOUND);
		assertThat(cached.getStatus()).isEqualTo(404);
		assertThat(cached.getTitle()).isEqualTo("Short Link Not Found");
	}

	@Test
	void expiredShortLinkIsNegativelyCachedFor60SecondsWithoutHittingPostgres() {
		Instant createdAt = Instant.parse("2026-11-03T10:00:00Z");
		Instant expiresAt = createdAt.plus(Duration.ofMinutes(10));
		clock.setInstant(createdAt);

		String shortCode = (String) createShortLink("https://example.com/expired-neg-cache", null, expiresAt)
				.get("shortCode");

		clock.setInstant(expiresAt.plusSeconds(1));
		ProblemDetail first = expectProblem(shortCode, HttpStatus.GONE);
		assertThat(first.getStatus()).isEqualTo(410);
		assertThat(first.getTitle()).isEqualTo("Short Link Expired");

		Long ttlSeconds = redisTemplate.getExpire(CACHE_KEY_PREFIX + shortCode, TimeUnit.SECONDS);
		assertThat(ttlSeconds)
				.isNotNull()
				.isGreaterThan(50L)
				.isLessThanOrEqualTo(60L);

		// Delete row from PostgreSQL; a DB fallback would now return 404, whereas Redis serves 410.
		int deleted = jdbcClient.sql("DELETE FROM short_links WHERE short_code = :shortCode")
				.param("shortCode", shortCode)
				.update();
		assertThat(deleted).isEqualTo(1);

		ProblemDetail cached = expectProblem(shortCode, HttpStatus.GONE);
		assertThat(cached.getStatus()).isEqualTo(410);
		assertThat(cached.getTitle()).isEqualTo("Short Link Expired");
	}

	@Test
	void creatingCustomAliasImmediatelyEvictsNegativelyCached404Entry() {
		String alias = "claimed-after-404";
		String destinationUrl = "https://example.com/freshly-claimed-alias";

		expectProblem(alias, HttpStatus.NOT_FOUND);
		assertThat(redisTemplate.hasKey(CACHE_KEY_PREFIX + alias)).isTrue();

		createShortLink(destinationUrl, alias, null);

		restClient.get()
				.uri("/{shortCode}", alias)
				.exchange()
				.expectStatus().isFound()
				.expectHeader().valueEquals(HttpHeaders.LOCATION, destinationUrl)
				.expectHeader().valueEquals(HttpHeaders.CACHE_CONTROL, "no-store");
	}

	@Test
	void creatingAutoGeneratedShortLinkEvictsNegativelyCached404Entry() {
		String baselineCode = (String) createShortLink("https://example.com/baseline-evict", null, null)
				.get("shortCode");
		String upcomingCode = shortCodeCodec.encode(shortCodeCodec.decode(baselineCode) + 1);
		String destinationUrl = "https://example.com/auto-generated-after-probe";

		expectProblem(upcomingCode, HttpStatus.NOT_FOUND);
		assertThat(redisTemplate.hasKey(CACHE_KEY_PREFIX + upcomingCode)).isTrue();

		String createdCode = (String) createShortLink(destinationUrl, null, null).get("shortCode");
		assertThat(createdCode).isEqualTo(upcomingCode);

		restClient.get()
				.uri("/{shortCode}", createdCode)
				.exchange()
				.expectStatus().isFound()
				.expectHeader().valueEquals(HttpHeaders.LOCATION, destinationUrl)
				.expectHeader().valueEquals(HttpHeaders.CACHE_CONTROL, "no-store");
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

}
