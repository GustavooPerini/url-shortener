package com.gustavo_perini.url_shortener.web;

import com.gustavo_perini.url_shortener.click.ClickEvent;
import com.gustavo_perini.url_shortener.click.ClickEventPublisher;
import com.gustavo_perini.url_shortener.shortlink.ShortLink;
import com.gustavo_perini.url_shortener.shortlink.ShortLinkService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Tag(name = "Redirects", description = "Resolve Short Codes to their Destination URLs")
public class RedirectController {

	private final ShortLinkService shortLinkService;

	private final ClickEventPublisher clickEventPublisher;

	private final Clock clock;

	public RedirectController(ShortLinkService shortLinkService, ClickEventPublisher clickEventPublisher, Clock clock) {
		this.shortLinkService = shortLinkService;
		this.clickEventPublisher = clickEventPublisher;
		this.clock = clock;
	}

	@GetMapping("/{shortCode}")
	@Operation(
			summary = "Redirect to Destination URL",
			description = "Redirects the caller to the Destination URL associated with the given Short Code.")
	@ApiResponses({
			@ApiResponse(
					responseCode = "302",
					description = "Redirect to Destination URL",
					headers = {
							@Header(name = HttpHeaders.LOCATION, description = "Destination URL",
									schema = @Schema(type = "string", format = "uri")),
							@Header(name = HttpHeaders.CACHE_CONTROL, description = "Always no-store",
									schema = @Schema(type = "string", example = "no-store"))
					}),
			@ApiResponse(
					responseCode = "404",
					description = "Short Link not found",
					content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
							schema = @Schema(implementation = ProblemDetail.class))),
			@ApiResponse(
					responseCode = "410",
					description = "Short Link has expired",
					content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
							schema = @Schema(implementation = ProblemDetail.class)))
	})
	public ResponseEntity<Void> redirect(
			@Parameter(description = "Case-sensitive Short Code", example = "vINN7By")
			@PathVariable String shortCode,
			@Parameter(hidden = true)
			@RequestHeader(value = HttpHeaders.REFERER, required = false) String referrer,
			@Parameter(hidden = true)
			@RequestHeader(value = HttpHeaders.USER_AGENT, required = false) String userAgent) {
		ShortLink shortLink = shortLinkService.resolveForRedirect(shortCode);
		clickEventPublisher.publish(new ClickEvent(
				shortLink.id(),
				shortLink.shortCode(),
				Instant.now(clock).truncatedTo(ChronoUnit.MICROS),
				normalizeHeader(referrer),
				normalizeHeader(userAgent)));
		return ResponseEntity.status(HttpStatus.FOUND)
				.location(URI.create(shortLink.destinationUrl()))
				.cacheControl(CacheControl.noStore())
				.build();
	}

	private static String normalizeHeader(String value) {
		return value == null || value.isBlank() ? null : value;
	}

}
