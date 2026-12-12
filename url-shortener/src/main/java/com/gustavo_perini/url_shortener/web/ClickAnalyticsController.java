package com.gustavo_perini.url_shortener.web;

import com.gustavo_perini.url_shortener.click.ClickAnalyticsService;
import com.gustavo_perini.url_shortener.click.ClickStats;
import com.gustavo_perini.url_shortener.click.ClickStatsGranularity;
import com.gustavo_perini.url_shortener.click.ClickStatsQuery;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.Instant;
import java.util.List;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/links")
@Tag(name = "Click Analytics", description = "Query Click analytics for Short Links")
public class ClickAnalyticsController {

	private final ClickAnalyticsService clickAnalyticsService;

	public ClickAnalyticsController(ClickAnalyticsService clickAnalyticsService) {
		this.clickAnalyticsService = clickAnalyticsService;
	}

	@GetMapping(path = "/{shortCode}/stats", produces = MediaType.APPLICATION_JSON_VALUE)
	@Operation(
			summary = "Get Click statistics for a Short Link",
			description = "Returns total Clicks, time-series breakdown, and top HTTP referrers for the Short Link, optionally filtered by a UTC time range.")
	@ApiResponses({
			@ApiResponse(
					responseCode = "200",
					description = "Click statistics returned",
					content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
							schema = @Schema(implementation = ClickStatsResponse.class))),
			@ApiResponse(
					responseCode = "400",
					description = "Invalid query parameters (malformed timestamp, unsupported granularity, or from after to)",
					content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
							schema = @Schema(implementation = ProblemDetail.class))),
			@ApiResponse(
					responseCode = "404",
					description = "Short Link not found",
					content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
							schema = @Schema(implementation = ProblemDetail.class)))
	})
	public ResponseEntity<ClickStatsResponse> getStats(
			@Parameter(description = "Case-sensitive Short Code", example = "vINN7By")
			@PathVariable String shortCode,
			@Parameter(description = "Optional inclusive start of the UTC time range (ISO-8601 UTC timestamp)",
					example = "2026-12-01T00:00:00Z")
			@RequestParam(required = false) Instant from,
			@Parameter(description = "Optional inclusive end of the UTC time range (ISO-8601 UTC timestamp)",
					example = "2026-12-02T00:00:00Z")
			@RequestParam(required = false) Instant to,
			@Parameter(description = "Time bucket granularity for clicksOverTime (HOUR or DAY; defaults to DAY)",
					example = "DAY")
			@RequestParam(defaultValue = "DAY") ClickStatsGranularity granularity) {
		ClickStats stats = clickAnalyticsService.getStats(shortCode, new ClickStatsQuery(from, to, granularity));
		List<ClickTimeBucketResponse> clicksOverTime = stats.clicksOverTime().stream()
				.map(bucket -> new ClickTimeBucketResponse(bucket.bucket(), bucket.clicks()))
				.toList();
		List<ReferrerStatsResponse> topReferrers = stats.topReferrers().stream()
				.map(entry -> new ReferrerStatsResponse(entry.referrer(), entry.clicks()))
				.toList();
		return ResponseEntity.ok(new ClickStatsResponse(
				stats.shortCode(),
				stats.totalClicks(),
				clicksOverTime,
				topReferrers));
	}

	public record ClickStatsResponse(
			@Schema(description = "Generated 7-character Base62 Short Code or Custom Alias", example = "vINN7By")
			String shortCode,
			@Schema(description = "Total number of recorded Clicks within the requested window", example = "42")
			long totalClicks,
			@Schema(description = "Chronologically ordered Click counts grouped by UTC time bucket")
			List<ClickTimeBucketResponse> clicksOverTime,
			@Schema(description = "Top 10 HTTP referrers ranked by Click count descending (missing referrers grouped as 'Direct')")
			List<ReferrerStatsResponse> topReferrers) {
	}

	public record ClickTimeBucketResponse(
			@Schema(description = "UTC start timestamp of the time bucket", example = "2026-12-01T00:00:00Z")
			Instant bucket,
			@Schema(description = "Number of Clicks recorded in this bucket", example = "12")
			long clicks) {
	}

	public record ReferrerStatsResponse(
			@Schema(description = "HTTP Referer header value, or 'Direct' when no Referer header was sent",
					example = "https://news.ycombinator.com/")
			String referrer,
			@Schema(description = "Number of Clicks from this referrer", example = "15")
			long clicks) {
	}

}
