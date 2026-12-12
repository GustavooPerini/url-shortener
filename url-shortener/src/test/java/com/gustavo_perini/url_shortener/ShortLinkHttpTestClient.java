package com.gustavo_perini.url_shortener;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.gustavo_perini.url_shortener.web.ClickAnalyticsController.ClickStatsResponse;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.web.util.UriComponentsBuilder;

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
		return getJsonMap("/api/v1/links/{shortCode}", shortCode);
	}

	ClickStatsResponse getClickStats(String shortCode) {
		ClickStatsResponse body = restClient.get()
				.uri("/api/v1/links/{shortCode}/stats", shortCode)
				.exchange()
				.expectStatus().isOk()
				.expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_JSON)
				.expectBody(ClickStatsResponse.class)
				.returnResult()
				.getResponseBody();
		assertThat(body).isNotNull();
		return body;
	}

	Map<?, ?> getClickStatsRaw(String shortCode, ClickStatsParams params) {
		return getJsonMap(buildClickStatsUri(shortCode, params));
	}

	ProblemDetail expectClickStatsProblem(String shortCode, ClickStatsParams params, HttpStatus expectedStatus) {
		return expectProblem(expectedStatus, buildClickStatsUri(shortCode, params));
	}

	private static URI buildClickStatsUri(String shortCode, ClickStatsParams params) {
		UriComponentsBuilder builder = UriComponentsBuilder.fromPath("/api/v1/links/{shortCode}/stats");
		if (params.from() != null) {
			builder.queryParam("from", params.from());
		}
		if (params.to() != null) {
			builder.queryParam("to", params.to());
		}
		if (params.granularity() != null) {
			builder.queryParam("granularity", params.granularity());
		}
		return builder.buildAndExpand(shortCode).encode().toUri();
	}

	void awaitTotalClicks(String shortCode, long expectedTotalClicks) {
		await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
			ClickStatsResponse stats = getClickStats(shortCode);
			assertThat(stats.shortCode()).isEqualTo(shortCode);
			assertThat(stats.totalClicks()).isEqualTo(expectedTotalClicks);
		});
	}

	ProblemDetail expectClickStatsProblem(String shortCode, HttpStatus expectedStatus) {
		return expectProblem(expectedStatus, "/api/v1/links/{shortCode}/stats", shortCode);
	}

	Map<?, ?> getOpenApiSpec() {
		return getJsonMap("/v3/api-docs");
	}

	ProblemDetail expectRedirectProblem(String shortCode, HttpStatus expectedStatus) {
		return expectProblem(expectedStatus, "/{shortCode}", shortCode);
	}

	private Map<?, ?> getJsonMap(String uriTemplate, Object... uriVariables) {
		return getJsonMap(UriComponentsBuilder.fromPath(uriTemplate).buildAndExpand(uriVariables).encode().toUri());
	}

	private Map<?, ?> getJsonMap(URI uri) {
		Map<?, ?> body = restClient.get()
				.uri(uri)
				.exchange()
				.expectStatus().isOk()
				.expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_JSON)
				.expectBody(Map.class)
				.returnResult()
				.getResponseBody();
		assertThat(body).isNotNull();
		return body;
	}

	private ProblemDetail expectProblem(HttpStatus expectedStatus, String uriTemplate, Object... uriVariables) {
		return expectProblem(expectedStatus,
				UriComponentsBuilder.fromPath(uriTemplate).buildAndExpand(uriVariables).encode().toUri());
	}

	private ProblemDetail expectProblem(HttpStatus expectedStatus, URI uri) {
		ProblemDetail problem = restClient.get()
				.uri(uri)
				.exchange()
				.expectStatus().isEqualTo(expectedStatus.value())
				.expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
				.expectBody(ProblemDetail.class)
				.returnResult()
				.getResponseBody();
		assertThat(problem).isNotNull();
		return problem;
	}

	record ClickStatsParams(String from, String to, String granularity) {

		static ClickStatsParams none() {
			return new ClickStatsParams(null, null, null);
		}

		static ClickStatsParams granularity(String granularity) {
			return new ClickStatsParams(null, null, granularity);
		}

		static ClickStatsParams from(String from) {
			return new ClickStatsParams(from, null, null);
		}

		static ClickStatsParams to(String to) {
			return new ClickStatsParams(null, to, null);
		}

		static ClickStatsParams range(String from, String to) {
			return new ClickStatsParams(from, to, null);
		}

		static ClickStatsParams of(String from, String to, String granularity) {
			return new ClickStatsParams(from, to, granularity);
		}

	}

}
