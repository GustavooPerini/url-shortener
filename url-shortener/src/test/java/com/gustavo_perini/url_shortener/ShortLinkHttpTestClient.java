package com.gustavo_perini.url_shortener;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpClient;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.test.web.servlet.client.RestTestClient;

final class ShortLinkHttpTestClient {

	private final RestTestClient restClient;

	ShortLinkHttpTestClient(int port) {
		HttpClient noRedirectClient = HttpClient.newBuilder()
				.followRedirects(HttpClient.Redirect.NEVER)
				.build();
		this.restClient = RestTestClient.bindToServer(new JdkClientHttpRequestFactory(noRedirectClient))
				.baseUrl("http://localhost:" + port)
				.build();
	}

	Map<?, ?> createShortLink(String destinationUrl, String customAlias, Instant expiresAt) {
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

	void expectRedirect(String shortCode, String expectedDestinationUrl) {
		expectRedirect(shortCode, expectedDestinationUrl, null, null);
	}

	void expectRedirect(String shortCode, String expectedDestinationUrl, String referrer, String userAgent) {
		var request = restClient.get()
				.uri("/{shortCode}", shortCode);
		if (referrer != null) {
			request = request.header(HttpHeaders.REFERER, referrer);
		}
		if (userAgent != null) {
			request = request.header(HttpHeaders.USER_AGENT, userAgent);
		}
		request.exchange()
				.expectStatus().isFound()
				.expectHeader().valueEquals(HttpHeaders.LOCATION, expectedDestinationUrl)
				.expectHeader().valueEquals(HttpHeaders.CACHE_CONTROL, "no-store");
	}

	Map<?, ?> getLinkMetadata(String shortCode) {
		Map<?, ?> body = restClient.get()
				.uri("/api/v1/links/{shortCode}", shortCode)
				.exchange()
				.expectStatus().isOk()
				.expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_JSON)
				.expectBody(Map.class)
				.returnResult()
				.getResponseBody();
		assertThat(body).isNotNull();
		return body;
	}

	Map<?, ?> getClickStats(String shortCode) {
		Map<?, ?> body = restClient.get()
				.uri("/api/v1/links/{shortCode}/stats", shortCode)
				.exchange()
				.expectStatus().isOk()
				.expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_JSON)
				.expectBody(Map.class)
				.returnResult()
				.getResponseBody();
		assertThat(body).isNotNull();
		return body;
	}

	ProblemDetail expectClickStatsProblem(String shortCode, HttpStatus expectedStatus) {
		ProblemDetail problem = restClient.get()
				.uri("/api/v1/links/{shortCode}/stats", shortCode)
				.exchange()
				.expectStatus().isEqualTo(expectedStatus.value())
				.expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
				.expectBody(ProblemDetail.class)
				.returnResult()
				.getResponseBody();
		assertThat(problem).isNotNull();
		return problem;
	}

	Map<?, ?> getOpenApiSpec() {
		Map<?, ?> spec = restClient.get()
				.uri("/v3/api-docs")
				.exchange()
				.expectStatus().isOk()
				.expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_JSON)
				.expectBody(Map.class)
				.returnResult()
				.getResponseBody();
		assertThat(spec).isNotNull();
		return spec;
	}

	ProblemDetail expectRedirectProblem(String shortCode, HttpStatus expectedStatus) {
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
