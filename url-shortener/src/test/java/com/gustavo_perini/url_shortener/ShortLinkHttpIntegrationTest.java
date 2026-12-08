package com.gustavo_perini.url_shortener;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpClient;
import java.time.Instant;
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

		Map<?, ?> body = restClient.post()
				.uri("/api/v1/links")
				.contentType(MediaType.APPLICATION_JSON)
				.body(Map.of("destinationUrl", "https://example.com/articles/url-shortener?ref=test"))
				.exchange()
				.expectStatus().isCreated()
				.expectBody(Map.class)
				.returnResult()
				.getResponseBody();

		assertThat(body).isNotNull();
		String shortCode = (String) body.get("shortCode");
		assertThat(shortCode).matches("^[a-zA-Z0-9]{7}$");
		assertThat(body.get("shortUrl")).isEqualTo("https://sho.rt/" + shortCode);
		assertThat(body.get("destinationUrl")).isEqualTo("https://example.com/articles/url-shortener?ref=test");
		assertThat(body.get("createdAt")).isEqualTo(fixedTime.toString());
	}

	@Test
	void submittingSameDestinationUrlTwiceCreatesTwoDistinctShortLinks() {
		String destinationUrl = "https://example.com/same-destination";

		Map<?, ?> first = restClient.post()
				.uri("/api/v1/links")
				.contentType(MediaType.APPLICATION_JSON)
				.body(Map.of("destinationUrl", destinationUrl))
				.exchange()
				.expectStatus().isCreated()
				.expectBody(Map.class)
				.returnResult()
				.getResponseBody();

		Map<?, ?> second = restClient.post()
				.uri("/api/v1/links")
				.contentType(MediaType.APPLICATION_JSON)
				.body(Map.of("destinationUrl", destinationUrl))
				.exchange()
				.expectStatus().isCreated()
				.expectBody(Map.class)
				.returnResult()
				.getResponseBody();

		assertThat(first).isNotNull();
		assertThat(second).isNotNull();
		assertThat(first.get("shortCode")).isNotEqualTo(second.get("shortCode"));
		assertThat(first.get("destinationUrl")).isEqualTo(destinationUrl);
		assertThat(second.get("destinationUrl")).isEqualTo(destinationUrl);
	}

	@Test
	void postLinksAcceptsHttpSchemeAndMaxLength2048DestinationUrl() {
		String prefix = "http://example.com/";
		String maxLengthUrl = prefix + "a".repeat(2048 - prefix.length());
		assertThat(maxLengthUrl).hasSize(2048);

		Map<?, ?> body = restClient.post()
				.uri("/api/v1/links")
				.contentType(MediaType.APPLICATION_JSON)
				.body(Map.of("destinationUrl", maxLengthUrl))
				.exchange()
				.expectStatus().isCreated()
				.expectBody(Map.class)
				.returnResult()
				.getResponseBody();

		assertThat(body).isNotNull();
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
			"javascript:alert(1)",
			"ftp://files.example.com/archive.tar.gz",
			"file:///etc/passwd",
			"data:text/html,hello",
			"https://sho.rt/abc1234",
			"http://SHO.RT/xyz",
			"https://sho.rt:8443/path"
	})
	void postLinksRejectsInvalidNonHttpOrSelfShorteningUrlsWithProblemDetail(String invalidUrl) {
		ProblemDetail problem = restClient.post()
				.uri("/api/v1/links")
				.contentType(MediaType.APPLICATION_JSON)
				.body(Map.of("destinationUrl", invalidUrl))
				.exchange()
				.expectStatus().isBadRequest()
				.expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
				.expectBody(ProblemDetail.class)
				.returnResult()
				.getResponseBody();

		assertThat(problem).isNotNull();
		assertThat(problem.getStatus()).isEqualTo(400);
		assertThat(problem.getTitle()).isNotBlank();
		assertThat(problem.getDetail()).isNotBlank();
	}

	@Test
	void postLinksRejectsDestinationUrlExceeding2048CharactersWithProblemDetail() {
		String prefix = "https://example.com/";
		String tooLongUrl = prefix + "a".repeat(2049 - prefix.length());
		assertThat(tooLongUrl).hasSize(2049);

		ProblemDetail problem = restClient.post()
				.uri("/api/v1/links")
				.contentType(MediaType.APPLICATION_JSON)
				.body(Map.of("destinationUrl", tooLongUrl))
				.exchange()
				.expectStatus().isBadRequest()
				.expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
				.expectBody(ProblemDetail.class)
				.returnResult()
				.getResponseBody();

		assertThat(problem).isNotNull();
		assertThat(problem.getStatus()).isEqualTo(400);
		assertThat(problem.getDetail()).isNotBlank();
	}

	@Test
	void postLinksRejectsMissingDestinationUrlWithProblemDetail() {
		ProblemDetail problem = restClient.post()
				.uri("/api/v1/links")
				.contentType(MediaType.APPLICATION_JSON)
				.body("{}")
				.exchange()
				.expectStatus().isBadRequest()
				.expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
				.expectBody(ProblemDetail.class)
				.returnResult()
				.getResponseBody();

		assertThat(problem).isNotNull();
		assertThat(problem.getStatus()).isEqualTo(400);
		assertThat(problem.getDetail()).isNotBlank();
	}

	@Test
	void getShortCodeRedirectsWith302LocationAndNoStoreCacheControl() {
		String destinationUrl = "https://example.com/docs/redirect-target?tab=overview#top";
		Map<?, ?> created = restClient.post()
				.uri("/api/v1/links")
				.contentType(MediaType.APPLICATION_JSON)
				.body(Map.of("destinationUrl", destinationUrl))
				.exchange()
				.expectStatus().isCreated()
				.expectBody(Map.class)
				.returnResult()
				.getResponseBody();

		assertThat(created).isNotNull();
		String shortCode = (String) created.get("shortCode");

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
		Map<?, ?> created = restClient.post()
				.uri("/api/v1/links")
				.contentType(MediaType.APPLICATION_JSON)
				.body(Map.of("destinationUrl", "https://example.com/case-sensitive"))
				.exchange()
				.expectStatus().isCreated()
				.expectBody(Map.class)
				.returnResult()
				.getResponseBody();

		assertThat(created).isNotNull();
		String shortCode = (String) created.get("shortCode");
		String swappedCase = swapFirstLetterCase(shortCode);

		if (!swappedCase.equals(shortCode)) {
			restClient.get()
					.uri("/{shortCode}", swappedCase)
					.exchange()
					.expectStatus().isNotFound()
					.expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
		}
	}

	@Test
	@SuppressWarnings("unchecked")
	void openApiSpecDocumentsShortenAndRedirectEndpointsAccurately() {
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
		assertThat(paths).containsKeys("/api/v1/links", "/{shortCode}");

		Map<String, Object> postLinks = (Map<String, Object>) ((Map<String, Object>) paths.get("/api/v1/links")).get("post");
		Map<String, Object> postResponses = (Map<String, Object>) postLinks.get("responses");
		assertThat(postResponses).containsKeys("201", "400");

		Map<String, Object> getRedirect = (Map<String, Object>) ((Map<String, Object>) paths.get("/{shortCode}")).get("get");
		Map<String, Object> redirectResponses = (Map<String, Object>) getRedirect.get("responses");
		assertThat(redirectResponses).containsKeys("302", "404");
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
