package com.gustavo_perini.url_shortener.web;

import com.gustavo_perini.url_shortener.click.ClickAnalyticsService;
import com.gustavo_perini.url_shortener.click.ClickStats;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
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
			description = "Returns the total recorded Clicks for the Short Link identified by the given Short Code.")
	@ApiResponses({
			@ApiResponse(
					responseCode = "200",
					description = "Click statistics returned",
					content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
							schema = @Schema(implementation = ClickStatsResponse.class))),
			@ApiResponse(
					responseCode = "404",
					description = "Short Link not found",
					content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
							schema = @Schema(implementation = ProblemDetail.class)))
	})
	public ResponseEntity<ClickStatsResponse> getStats(
			@Parameter(description = "Case-sensitive Short Code", example = "vINN7By")
			@PathVariable String shortCode) {
		ClickStats stats = clickAnalyticsService.getStats(shortCode);
		return ResponseEntity.ok(new ClickStatsResponse(stats.shortCode(), stats.totalClicks()));
	}

	public record ClickStatsResponse(
			@Schema(description = "Generated 7-character Base62 Short Code or Custom Alias", example = "vINN7By")
			String shortCode,
			@Schema(description = "Total number of recorded Clicks", example = "42")
			long totalClicks) {
	}

}
