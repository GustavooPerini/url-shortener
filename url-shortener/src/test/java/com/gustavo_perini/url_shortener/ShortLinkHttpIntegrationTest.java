package com.gustavo_perini.url_shortener;

import static org.assertj.core.api.Assertions.assertThat;

import com.gustavo_perini.url_shortener.shortlink.ShortCodeCodec;
import java.net.http.HttpClient;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.test.web.servlet.client.RestTestClient;

@Import({ TestcontainersConfiguration.class, TestClockConfiguration.class })
@SpringBootTest(
		webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
		properties = "app.shortener.base-url=https://sho.rt"
)
class ShortLinkHttpIntegrationTest {

	@LocalServerPort
	private int port;

	@Autowired
	private MutableClock clock;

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
	void postLinksCreatesShortLinkWithSevenCharBase62CodeAndClockTimestamp() {
		Instant fixedTime = Instant.parse("2026-06-01T12:00:00Z");
		clock.setInstant(fixedTime);

		Map<?, ?> body = createShortLink("https://example.com/articles/url-shortener?ref=test");

		String shortCode = (String) body.get("shortCode");
		assertThat(shortCode).matches("^[a-zA-Z0-9]{7}$");
		assertThat(body.get("shortUrl")).isEqualTo("https://sho.rt/" + shortCode);
		assertThat(body.get("destinationUrl")).isEqualTo("https://example.com/articles/url-shortener?ref=test");
		assertThat(body.get("createdAt")).isEqualTo(fixedTime.toString());
		assertThat(body.containsKey("expiresAt")).isTrue();
		assertThat(body.get("expiresAt")).isNull();
	}

	@Test
	void submittingSameDestinationUrlTwiceCreatesTwoDistinctShortLinks() {
		String destinationUrl = "https://example.com/same-destination";

		Map<?, ?> first = createShortLink(destinationUrl);
		Map<?, ?> second = createShortLink(destinationUrl);

		assertThat(first.get("shortCode")).isNotEqualTo(second.get("shortCode"));
		assertThat(first.get("destinationUrl")).isEqualTo(destinationUrl);
		assertThat(second.get("destinationUrl")).isEqualTo(destinationUrl);
	}

	@Test
	void postLinksAcceptsHttpSchemeAndMaxLength2048DestinationUrl() {
		String prefix = "http://example.com/";
		String maxLengthUrl = prefix + "a".repeat(2048 - prefix.length());
		assertThat(maxLengthUrl).hasSize(2048);

		Map<?, ?> body = createShortLink(maxLengthUrl);

		assertThat(body.get("destinationUrl")).isEqualTo(maxLengthUrl);
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"",
			"   ",
			"not a url",
			"example.com/missing-scheme",
			"/relative/path",
			"https://",
			"http://:8080/no-host",
			"https://exa mple.com/space",
			"https://example.com:0/invalid-port",
			"https://example.com:99999/out-of-range-port",
			"javascript:alert(1)",
			"ftp://files.example.com/archive.tar.gz",
			"file:///etc/passwd",
			"data:text/html,hello",
			"https://sho.rt/abc1234",
			"https://sho.rt./abc1234",
			"http://SHO.RT/xyz",
			"https://sho.rt:8443/path"
	})
	void postLinksRejectsInvalidNonHttpOrSelfShorteningUrlsWithProblemDetail(String invalidUrl) {
		ProblemDetail problem = expectBadRequestProblem(Map.of("destinationUrl", invalidUrl));

		assertThat(problem.getStatus()).isEqualTo(400);
		assertThat(problem.getTitle()).isNotBlank();
		assertThat(problem.getDetail()).isNotBlank();
	}

	@Test
	void postLinksRejectsDestinationUrlExceeding2048CharactersWithProblemDetail() {
		String prefix = "https://example.com/";
		String tooLongUrl = prefix + "a".repeat(2049 - prefix.length());
		assertThat(tooLongUrl).hasSize(2049);

		ProblemDetail problem = expectBadRequestProblem(Map.of("destinationUrl", tooLongUrl));

		assertThat(problem.getStatus()).isEqualTo(400);
		assertThat(problem.getDetail()).isNotBlank();
	}

	@Test
	void postLinksRejectsMissingDestinationUrlWithProblemDetail() {
		ProblemDetail problem = expectBadRequestProblem("{}");

		assertThat(problem.getStatus()).isEqualTo(400);
		assertThat(problem.getDetail()).isNotBlank();
	}

	@Test
	void getShortCodeRedirectsWith302LocationAndNoStoreCacheControl() {
		String destinationUrl = "https://example.com/docs/redirect-target?tab=overview#top";
		String shortCode = (String) createShortLink(destinationUrl).get("shortCode");

		restClient.get()
				.uri("/{shortCode}", shortCode)
				.exchange()
				.expectStatus().isFound()
				.expectHeader().valueEquals(HttpHeaders.LOCATION, destinationUrl)
				.expectHeader().valueEquals(HttpHeaders.CACHE_CONTROL, "no-store");
	}

	@Test
	void getUnknownShortCodeReturns404ProblemDetail() {
		ProblemDetail problem = restClient.get()
				.uri("/{shortCode}", "NoSuch1")
				.exchange()
				.expectStatus().isNotFound()
				.expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
				.expectBody(ProblemDetail.class)
				.returnResult()
				.getResponseBody();

		assertThat(problem).isNotNull();
		assertThat(problem.getStatus()).isEqualTo(404);
		assertThat(problem.getTitle()).isEqualTo("Short Link Not Found");
		assertThat(problem.getDetail()).contains("NoSuch1");
	}

	@Test
	void getShortCodeMatchesCaseSensitively() {
		String shortCode = (String) createShortLink("https://example.com/case-sensitive").get("shortCode");
		String swappedCase = swapFirstLetterCase(shortCode);
		for (int attempt = 0; attempt < 5 && swappedCase.equals(shortCode); attempt++) {
			shortCode = (String) createShortLink("https://example.com/case-sensitive").get("shortCode");
			swappedCase = swapFirstLetterCase(shortCode);
		}
		assertThat(swappedCase)
				.as("expected at least one alphabetic character in Short Code to verify case-sensitivity")
				.isNotEqualTo(shortCode);

		restClient.get()
				.uri("/{shortCode}", swappedCase)
				.exchange()
				.expectStatus().isNotFound()
				.expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
	}

	@Test
	@SuppressWarnings("unchecked")
	void openApiSpecDocumentsShortenRedirectAndMetadataEndpointsAccurately() {
		Map<String, Object> spec = restClient.get()
				.uri("/v3/api-docs")
				.exchange()
				.expectStatus().isOk()
				.expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_JSON)
				.expectBody(Map.class)
				.returnResult()
				.getResponseBody();

		assertThat(spec).isNotNull();
		Map<String, Object> info = (Map<String, Object>) spec.get("info");
		assertThat(info.get("title")).isEqualTo("URL Shortener API");

		Map<String, Object> paths = (Map<String, Object>) spec.get("paths");
		assertThat(paths).containsKeys("/api/v1/links", "/api/v1/links/{shortCode}", "/{shortCode}");

		Map<String, Object> postLinks = (Map<String, Object>) ((Map<String, Object>) paths.get("/api/v1/links")).get("post");
		Map<String, Object> postResponses = (Map<String, Object>) postLinks.get("responses");
		assertThat(postResponses).containsKeys("201", "400", "409");

		Map<String, Object> getMetadata = (Map<String, Object>) ((Map<String, Object>) paths.get("/api/v1/links/{shortCode}")).get("get");
		Map<String, Object> metadataResponses = (Map<String, Object>) getMetadata.get("responses");
		assertThat(metadataResponses).containsKeys("200", "404");

		Map<String, Object> components = (Map<String, Object>) spec.get("components");
		Map<String, Object> schemas = (Map<String, Object>) components.get("schemas");
		Map<String, Object> metadataSchema = (Map<String, Object>) schemas.get("ShortLinkMetadataResponse");
		assertThat(metadataSchema).isNotNull();
		Map<String, Object> metadataProperties = (Map<String, Object>) metadataSchema.get("properties");
		assertThat(metadataProperties).containsKeys(
				"shortCode", "shortUrl", "destinationUrl", "customAlias", "createdAt", "expiresAt", "status");
		Map<String, Object> statusProperty = (Map<String, Object>) metadataProperties.get("status");
		assertThat((Iterable<String>) statusProperty.get("enum")).containsExactlyInAnyOrder("ACTIVE", "EXPIRED");

		Map<String, Object> getRedirect = (Map<String, Object>) ((Map<String, Object>) paths.get("/{shortCode}")).get("get");
		Map<String, Object> redirectResponses = (Map<String, Object>) getRedirect.get("responses");
		assertThat(redirectResponses).containsKeys("302", "404", "410");
	}

	@Test
	void swaggerUiIsAccessibleAndNotShadowedByShortCodeRoute() {
		restClient.get()
				.uri("/swagger-ui.html")
				.exchange()
				.expectStatus().isFound()
				.expectHeader().valueMatches(HttpHeaders.LOCATION, ".*/swagger-ui/index\\.html");

		String html = restClient.get()
				.uri("/swagger-ui/index.html")
				.exchange()
				.expectStatus().isOk()
				.expectHeader().contentTypeCompatibleWith(MediaType.TEXT_HTML)
				.expectBody(String.class)
				.returnResult()
				.getResponseBody();

		assertThat(html).contains("Swagger UI");
	}

	@Test
	void postLinksWithCustomAliasCreatesShortLinkAndRedirects() {
		Instant fixedTime = Instant.parse("2026-06-02T09:30:00Z");
		clock.setInstant(fixedTime);
		String destinationUrl = "https://example.com/custom-alias-target";
		String customAlias = "Launch_2026-v1";

		Map<?, ?> body = createShortLink(destinationUrl, customAlias);

		assertThat(body.get("shortCode")).isEqualTo(customAlias);
		assertThat(body.get("shortUrl")).isEqualTo("https://sho.rt/" + customAlias);
		assertThat(body.get("destinationUrl")).isEqualTo(destinationUrl);
		assertThat(body.get("createdAt")).isEqualTo(fixedTime.toString());

		restClient.get()
				.uri("/{shortCode}", customAlias)
				.exchange()
				.expectStatus().isFound()
				.expectHeader().valueEquals(HttpHeaders.LOCATION, destinationUrl)
				.expectHeader().valueEquals(HttpHeaders.CACHE_CONTROL, "no-store");
	}

	@Test
	void postLinksAcceptsCustomAliasAtMin3AndMax64LengthBoundaries() {
		String minAlias = "a-1";
		String maxAlias = "A".repeat(64);

		Map<?, ?> minCreated = createShortLink("https://example.com/min-alias", minAlias);
		Map<?, ?> maxCreated = createShortLink("https://example.com/max-alias", maxAlias);

		assertThat(minCreated.get("shortCode")).isEqualTo(minAlias);
		assertThat(maxCreated.get("shortCode")).isEqualTo(maxAlias);
	}

	@Test
	void customAliasesAreCaseSensitiveForUniquenessAndRedirects() {
		String upperTarget = "https://example.com/upper-case-alias";
		String lowerTarget = "https://example.com/lower-case-alias";

		Map<?, ?> upper = createShortLink(upperTarget, "MyLink");
		Map<?, ?> lower = createShortLink(lowerTarget, "mylink");

		assertThat(upper.get("shortCode")).isEqualTo("MyLink");
		assertThat(lower.get("shortCode")).isEqualTo("mylink");

		restClient.get()
				.uri("/{shortCode}", "MyLink")
				.exchange()
				.expectStatus().isFound()
				.expectHeader().valueEquals(HttpHeaders.LOCATION, upperTarget);

		restClient.get()
				.uri("/{shortCode}", "mylink")
				.exchange()
				.expectStatus().isFound()
				.expectHeader().valueEquals(HttpHeaders.LOCATION, lowerTarget);

		restClient.get()
				.uri("/{shortCode}", "MYLINK")
				.exchange()
				.expectStatus().isNotFound()
				.expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"",
			"   ",
			"ab",
			"my alias",
			"my/alias",
			"my.alias",
			"my@alias",
			"café123",
			"valid\n"
	})
	void postLinksRejectsInvalidCustomAliasSyntaxOrLengthWithProblemDetail(String invalidAlias) {
		ProblemDetail problem = expectBadRequestProblem(
				Map.of("destinationUrl", "https://example.com/valid", "customAlias", invalidAlias));

		assertThat(problem.getStatus()).isEqualTo(400);
		assertThat(problem.getTitle()).isEqualTo("Invalid Custom Alias");
		assertThat(problem.getDetail()).isNotBlank();
	}

	@Test
	void postLinksRejectsCustomAliasExceeding64CharactersWithProblemDetail() {
		String tooLongAlias = "a".repeat(65);

		ProblemDetail problem = expectBadRequestProblem(
				Map.of("destinationUrl", "https://example.com/valid", "customAlias", tooLongAlias));

		assertThat(problem.getStatus()).isEqualTo(400);
		assertThat(problem.getTitle()).isEqualTo("Invalid Custom Alias");
		assertThat(problem.getDetail()).isNotBlank();
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"api",
			"API",
			"actuator",
			"Actuator",
			"swagger-ui",
			"Swagger-UI",
			"v3",
			"V3",
			"favicon.ico",
			"FAVICON.ICO",
			"robots.txt",
			"ROBOTS.TXT"
	})
	void postLinksRejectsReservedPathNamesAsCustomAliasWithProblemDetail(String reservedAlias) {
		ProblemDetail problem = expectBadRequestProblem(
				Map.of("destinationUrl", "https://example.com/valid", "customAlias", reservedAlias));

		assertThat(problem.getStatus()).isEqualTo(400);
		assertThat(problem.getTitle()).isEqualTo("Invalid Custom Alias");
		assertThat(problem.getDetail()).containsIgnoringCase("reserved");
	}

	@Test
	void postLinksReturns409ConflictProblemDetailWhenCustomAliasAlreadyExists() {
		String originalDestination = "https://example.com/original-alias-owner";
		createShortLink(originalDestination, "taken-alias");

		ProblemDetail problem = expectConflictProblem(
				Map.of("destinationUrl", "https://example.com/second-caller", "customAlias", "taken-alias"));

		assertThat(problem.getStatus()).isEqualTo(409);
		assertThat(problem.getTitle()).isEqualTo("Custom Alias Already Exists");
		assertThat(problem.getDetail()).contains("taken-alias");

		restClient.get()
				.uri("/{shortCode}", "taken-alias")
				.exchange()
				.expectStatus().isFound()
				.expectHeader().valueEquals(HttpHeaders.LOCATION, originalDestination);
	}

	@Test
	void postLinksReturns409ConflictWhenCustomAliasMatchesExistingAutoGeneratedShortCode() {
		String originalDestination = "https://example.com/auto-generated-owner";
		String generatedCode = (String) createShortLink(originalDestination).get("shortCode");

		ProblemDetail problem = expectConflictProblem(
				Map.of("destinationUrl", "https://example.com/hijack-attempt", "customAlias", generatedCode));

		assertThat(problem.getStatus()).isEqualTo(409);
		assertThat(problem.getTitle()).isEqualTo("Custom Alias Already Exists");
		assertThat(problem.getDetail()).contains(generatedCode);
	}

	@Test
	void postLinksAutoGeneratesUnusedShortCodeWhenUpcomingCodesAreClaimedAsCustomAliases() {
		String baselineCode = (String) createShortLink("https://example.com/baseline").get("shortCode");
		long baselineSequence = shortCodeCodec.decode(baselineCode);
		String nextCode1 = shortCodeCodec.encode(baselineSequence + 1);
		String nextCode2 = shortCodeCodec.encode(baselineSequence + 2);

		String firstClaimedDestination = "https://example.com/claimed-first-upcoming";
		String secondClaimedDestination = "https://example.com/claimed-second-upcoming";
		String autoDestination = "https://example.com/auto-after-collision";

		createShortLink(firstClaimedDestination, nextCode1);
		createShortLink(secondClaimedDestination, nextCode2);

		Map<?, ?> generatedAfterCollision = createShortLink(autoDestination);
		String generatedCode = (String) generatedAfterCollision.get("shortCode");

		assertThat(generatedCode)
				.matches("^[a-zA-Z0-9]{7}$")
				.isNotEqualTo(nextCode1)
				.isNotEqualTo(nextCode2);

		restClient.get()
				.uri("/{shortCode}", nextCode1)
				.exchange()
				.expectStatus().isFound()
				.expectHeader().valueEquals(HttpHeaders.LOCATION, firstClaimedDestination);

		restClient.get()
				.uri("/{shortCode}", nextCode2)
				.exchange()
				.expectStatus().isFound()
				.expectHeader().valueEquals(HttpHeaders.LOCATION, secondClaimedDestination);

		restClient.get()
				.uri("/{shortCode}", generatedCode)
				.exchange()
				.expectStatus().isFound()
				.expectHeader().valueEquals(HttpHeaders.LOCATION, autoDestination);
	}

	@Test
	void postLinksWithFutureExpiresAtReturnsExpiresAtInCreatedResponse() {
		Instant now = Instant.parse("2026-07-01T10:00:00Z");
		Instant expiresAt = Instant.parse("2026-07-02T10:00:00Z");
		clock.setInstant(now);

		Map<?, ?> body = createShortLink("https://example.com/expiring-link", null, expiresAt);

		String shortCode = (String) body.get("shortCode");
		assertThat(shortCode).matches("^[a-zA-Z0-9]{7}$");
		assertThat(body.get("createdAt")).isEqualTo(now.toString());
		assertThat(body.get("expiresAt")).isEqualTo(expiresAt.toString());
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"2026-07-01T09:59:59Z",
			"2026-07-01T10:00:00Z",
			"2026-07-01T10:00:00.000000100Z"
	})
	void postLinksRejectsPastOrCurrentExpiresAtWith400ProblemDetail(String nonFutureExpiresAt) {
		clock.setInstant(Instant.parse("2026-07-01T10:00:00Z"));

		ProblemDetail problem = expectBadRequestProblem(Map.of(
				"destinationUrl", "https://example.com/not-future",
				"expiresAt", nonFutureExpiresAt));

		assertThat(problem.getStatus()).isEqualTo(400);
		assertThat(problem.getTitle()).isEqualTo("Invalid Expiration Time");
		assertThat(problem.getDetail()).containsIgnoringCase("future");
	}

	@Test
	void postLinksRejectsMalformedExpiresAtWith400ProblemDetail() {
		ProblemDetail problem = expectBadRequestProblem(Map.of(
				"destinationUrl", "https://example.com/malformed-expiration",
				"expiresAt", "not-a-timestamp"));

		assertThat(problem.getStatus()).isEqualTo(400);
		assertThat(problem.getTitle()).isNotBlank();
		assertThat(problem.getDetail()).isNotBlank();
	}

	@Test
	void getShortCodeRedirectsBeforeExpiresAtAndReturns410GoneAtAndAfterExpiresAt() {
		Instant createdAt = Instant.parse("2026-08-01T12:00:00Z");
		Instant expiresAt = Instant.parse("2026-08-01T13:00:00Z");
		clock.setInstant(createdAt);
		String destinationUrl = "https://example.com/temporary-destination";

		String shortCode = (String) createShortLink(destinationUrl, null, expiresAt).get("shortCode");

		clock.setInstant(expiresAt.minusMillis(1));
		restClient.get()
				.uri("/{shortCode}", shortCode)
				.exchange()
				.expectStatus().isFound()
				.expectHeader().valueEquals(HttpHeaders.LOCATION, destinationUrl)
				.expectHeader().valueEquals(HttpHeaders.CACHE_CONTROL, "no-store");

		clock.setInstant(expiresAt);
		ProblemDetail atExpiry = expectGoneProblem(shortCode);
		assertThat(atExpiry.getStatus()).isEqualTo(410);
		assertThat(atExpiry.getTitle()).isEqualTo("Short Link Expired");
		assertThat(atExpiry.getDetail()).contains(shortCode);

		clock.setInstant(expiresAt.plusSeconds(3600));
		ProblemDetail afterExpiry = expectGoneProblem(shortCode);
		assertThat(afterExpiry.getStatus()).isEqualTo(410);
		assertThat(afterExpiry.getTitle()).isEqualTo("Short Link Expired");
		assertThat(afterExpiry.getDetail()).contains(shortCode);
	}

	@Test
	void nonExpiringShortLinkContinuesToRedirectFarInTheFuture() {
		Instant createdAt = Instant.parse("2026-08-01T12:00:00Z");
		clock.setInstant(createdAt);
		String destinationUrl = "https://example.com/permanent-destination";

		String shortCode = (String) createShortLink(destinationUrl).get("shortCode");

		clock.setInstant(Instant.parse("2099-12-31T23:59:59Z"));
		restClient.get()
				.uri("/{shortCode}", shortCode)
				.exchange()
				.expectStatus().isFound()
				.expectHeader().valueEquals(HttpHeaders.LOCATION, destinationUrl)
				.expectHeader().valueEquals(HttpHeaders.CACHE_CONTROL, "no-store");
	}

	@Test
	void expiredCustomAliasIsPermanentlyRetiredAndCannotBeReclaimed() {
		Instant createdAt = Instant.parse("2026-09-01T08:00:00Z");
		Instant expiresAt = Instant.parse("2026-09-01T09:00:00Z");
		clock.setInstant(createdAt);
		String alias = "retired-promo";
		String originalDestination = "https://example.com/old-promo";

		Map<?, ?> created = createShortLink(originalDestination, alias, expiresAt);
		assertThat(created.get("shortCode")).isEqualTo(alias);
		assertThat(created.get("expiresAt")).isEqualTo(expiresAt.toString());

		restClient.get()
				.uri("/{shortCode}", alias)
				.exchange()
				.expectStatus().isFound()
				.expectHeader().valueEquals(HttpHeaders.LOCATION, originalDestination);

		clock.setInstant(expiresAt.plusSeconds(60));
		expectGoneProblem(alias);

		ProblemDetail conflict = expectConflictProblem(Map.of(
				"destinationUrl", "https://example.com/hijacked-promo",
				"customAlias", alias,
				"expiresAt", expiresAt.plusSeconds(7200).toString()));

		assertThat(conflict.getStatus()).isEqualTo(409);
		assertThat(conflict.getTitle()).isEqualTo("Custom Alias Already Exists");
		assertThat(conflict.getDetail()).contains(alias);

		expectGoneProblem(alias);
	}

	@Test
	void expiredAutoGeneratedShortCodeIsPermanentlyRetiredAndCannotBeClaimedAsCustomAlias() {
		Instant createdAt = Instant.parse("2026-09-02T08:00:00Z");
		Instant expiresAt = Instant.parse("2026-09-02T09:00:00Z");
		clock.setInstant(createdAt);

		String shortCode = (String) createShortLink("https://example.com/expiring-auto", null, expiresAt)
				.get("shortCode");

		clock.setInstant(expiresAt);
		expectGoneProblem(shortCode);

		ProblemDetail conflict = expectConflictProblem(Map.of(
				"destinationUrl", "https://example.com/reclaim-auto-code",
				"customAlias", shortCode));

		assertThat(conflict.getStatus()).isEqualTo(409);
		assertThat(conflict.getTitle()).isEqualTo("Custom Alias Already Exists");
		assertThat(conflict.getDetail()).contains(shortCode);

		expectGoneProblem(shortCode);
	}

	@Test
	void getLinkMetadataReturns200WithActiveAutoGeneratedShortLinkDetails() {
		Instant createdAt = Instant.parse("2026-10-01T10:15:30Z");
		clock.setInstant(createdAt);
		String destinationUrl = "https://example.com/metadata-auto-generated";

		String shortCode = (String) createShortLink(destinationUrl).get("shortCode");

		Map<?, ?> metadata = getLinkMetadata(shortCode);

		assertThat(metadata.get("shortCode")).isEqualTo(shortCode);
		assertThat(metadata.get("shortUrl")).isEqualTo("https://sho.rt/" + shortCode);
		assertThat(metadata.get("destinationUrl")).isEqualTo(destinationUrl);
		assertThat(metadata.get("customAlias")).isEqualTo(false);
		assertThat(metadata.get("createdAt")).isEqualTo(createdAt.toString());
		assertThat(metadata.containsKey("expiresAt")).isTrue();
		assertThat(metadata.get("expiresAt")).isNull();
		assertThat(metadata.get("status")).isEqualTo("ACTIVE");

		clock.setInstant(Instant.parse("2099-12-31T23:59:59Z"));
		assertThat(getLinkMetadata(shortCode).get("status")).isEqualTo("ACTIVE");
	}

	@Test
	void getLinkMetadataReflectsCustomAliasAndLiveTransitionFromActiveToExpired() {
		Instant createdAt = Instant.parse("2026-10-02T08:00:00Z");
		Instant expiresAt = Instant.parse("2026-10-02T09:00:00Z");
		clock.setInstant(createdAt);
		String customAlias = "launch-meta-2026";
		String destinationUrl = "https://example.com/metadata-custom-alias";

		createShortLink(destinationUrl, customAlias, expiresAt);

		clock.setInstant(expiresAt.minusMillis(1));
		Map<?, ?> activeMetadata = getLinkMetadata(customAlias);
		assertThat(activeMetadata.get("shortCode")).isEqualTo(customAlias);
		assertThat(activeMetadata.get("shortUrl")).isEqualTo("https://sho.rt/" + customAlias);
		assertThat(activeMetadata.get("destinationUrl")).isEqualTo(destinationUrl);
		assertThat(activeMetadata.get("customAlias")).isEqualTo(true);
		assertThat(activeMetadata.get("createdAt")).isEqualTo(createdAt.toString());
		assertThat(activeMetadata.get("expiresAt")).isEqualTo(expiresAt.toString());
		assertThat(activeMetadata.get("status")).isEqualTo("ACTIVE");

		clock.setInstant(expiresAt);
		expectGoneProblem(customAlias);
		Map<?, ?> expiredAtBoundary = getLinkMetadata(customAlias);
		assertThat(expiredAtBoundary.get("shortCode")).isEqualTo(customAlias);
		assertThat(expiredAtBoundary.get("customAlias")).isEqualTo(true);
		assertThat(expiredAtBoundary.get("expiresAt")).isEqualTo(expiresAt.toString());
		assertThat(expiredAtBoundary.get("status")).isEqualTo("EXPIRED");

		clock.setInstant(expiresAt.plusSeconds(3600));
		Map<?, ?> expiredAfterBoundary = getLinkMetadata(customAlias);
		assertThat(expiredAfterBoundary.get("status")).isEqualTo("EXPIRED");
	}

	@Test
	void getLinkMetadataReturns404ProblemDetailForUnknownAndWrongCaseShortCodes() {
		createShortLink("https://example.com/case-meta", "CaseMeta");

		ProblemDetail unknown = restClient.get()
				.uri("/api/v1/links/{shortCode}", "NoSuchMeta1")
				.exchange()
				.expectStatus().isNotFound()
				.expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
				.expectBody(ProblemDetail.class)
				.returnResult()
				.getResponseBody();

		assertThat(unknown).isNotNull();
		assertThat(unknown.getStatus()).isEqualTo(404);
		assertThat(unknown.getTitle()).isEqualTo("Short Link Not Found");
		assertThat(unknown.getDetail()).contains("NoSuchMeta1");

		ProblemDetail wrongCase = restClient.get()
				.uri("/api/v1/links/{shortCode}", "casemeta")
				.exchange()
				.expectStatus().isNotFound()
				.expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
				.expectBody(ProblemDetail.class)
				.returnResult()
				.getResponseBody();

		assertThat(wrongCase).isNotNull();
		assertThat(wrongCase.getStatus()).isEqualTo(404);
		assertThat(wrongCase.getTitle()).isEqualTo("Short Link Not Found");
		assertThat(wrongCase.getDetail()).contains("casemeta");
	}

	private Map<?, ?> getLinkMetadata(String shortCode) {
		Map<?, ?> body = restClient.get()
				.uri("/api/v1/links/{shortCode}", shortCode)
				.exchange()
				.expectStatus().isOk()
				.expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_JSON)
				.expectHeader().doesNotExist(HttpHeaders.LOCATION)
				.expectBody(Map.class)
				.returnResult()
				.getResponseBody();
		assertThat(body).isNotNull();
		return body;
	}

	private Map<?, ?> createShortLink(String destinationUrl) {
		return createShortLink(destinationUrl, null, null);
	}

	private Map<?, ?> createShortLink(String destinationUrl, String customAlias) {
		return createShortLink(destinationUrl, customAlias, null);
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

	private ProblemDetail expectBadRequestProblem(Object requestBody) {
		return expectProblem(requestBody, HttpStatus.BAD_REQUEST);
	}

	private ProblemDetail expectConflictProblem(Object requestBody) {
		return expectProblem(requestBody, HttpStatus.CONFLICT);
	}

	private ProblemDetail expectGoneProblem(String shortCode) {
		ProblemDetail problem = restClient.get()
				.uri("/{shortCode}", shortCode)
				.exchange()
				.expectStatus().isEqualTo(HttpStatus.GONE)
				.expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
				.expectBody(ProblemDetail.class)
				.returnResult()
				.getResponseBody();
		assertThat(problem).isNotNull();
		return problem;
	}

	private ProblemDetail expectProblem(Object requestBody, HttpStatus expectedStatus) {
		ProblemDetail problem = restClient.post()
				.uri("/api/v1/links")
				.contentType(MediaType.APPLICATION_JSON)
				.body(requestBody)
				.exchange()
				.expectStatus().isEqualTo(expectedStatus.value())
				.expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
				.expectBody(ProblemDetail.class)
				.returnResult()
				.getResponseBody();
		assertThat(problem).isNotNull();
		return problem;
	}

	private static String swapFirstLetterCase(String value) {
		char[] chars = value.toCharArray();
		for (int i = 0; i < chars.length; i++) {
			if (Character.isUpperCase(chars[i])) {
				chars[i] = Character.toLowerCase(chars[i]);
				return new String(chars);
			}
			if (Character.isLowerCase(chars[i])) {
				chars[i] = Character.toUpperCase(chars[i]);
				return new String(chars);
			}
		}
		return value;
	}

}
