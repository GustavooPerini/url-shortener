package com.gustavo_perini.url_shortener.web;

import com.gustavo_perini.url_shortener.config.ShortenerProperties;
import com.gustavo_perini.url_shortener.shortlink.ShortLink;
import com.gustavo_perini.url_shortener.shortlink.ShortLinkMetadata;
import com.gustavo_perini.url_shortener.shortlink.ShortLinkService;
import com.gustavo_perini.url_shortener.shortlink.ShortLinkStatus;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.Instant;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/links")
@Tag(name = "Short Links", description = "Create and manage Short Links")
public class ShortLinkController {

	private final ShortLinkService shortLinkService;

	private final ShortenerProperties shortenerProperties;

	public ShortLinkController(ShortLinkService shortLinkService, ShortenerProperties shortenerProperties) {
		this.shortLinkService = shortLinkService;
		this.shortenerProperties = shortenerProperties;
	}

	@PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
	@Operation(
			summary = "Create a Short Link",
			description = "Creates a new distinct Short Link with an obfuscated 7-character Base62 Short Code or an optional Custom Alias for the given Destination URL.")
	@ApiResponses({
			@ApiResponse(
					responseCode = "201",
					description = "Short Link created",
					content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
							schema = @Schema(implementation = CreateShortLinkResponse.class))),
			@ApiResponse(
					responseCode = "400",
					description = "Invalid Destination URL, Custom Alias, or expiration time",
					content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
							schema = @Schema(implementation = ProblemDetail.class))),
			@ApiResponse(
					responseCode = "409",
					description = "Custom Alias is already in use",
					content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
							schema = @Schema(implementation = ProblemDetail.class)))
	})
	public ResponseEntity<CreateShortLinkResponse> create(@RequestBody CreateShortLinkRequest request) {
		ShortLink shortLink = shortLinkService.create(
				request.destinationUrl(),
				request.customAlias(),
				request.expiresAt());
		CreateShortLinkResponse response = new CreateShortLinkResponse(
				shortLink.shortCode(),
				shortenerProperties.shortUrlFor(shortLink.shortCode()),
				shortLink.destinationUrl(),
				shortLink.createdAt(),
				shortLink.expiresAt());
		return ResponseEntity.status(HttpStatus.CREATED).body(response);
	}

	@GetMapping(path = "/{shortCode}", produces = MediaType.APPLICATION_JSON_VALUE)
	@Operation(
			summary = "Inspect Short Link metadata",
			description = "Returns configuration metadata and live lifecycle status (ACTIVE or EXPIRED) for a Short Link without redirecting or recording a Click.")
	@ApiResponses({
			@ApiResponse(
					responseCode = "200",
					description = "Short Link metadata returned",
					content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
							schema = @Schema(implementation = ShortLinkMetadataResponse.class))),
			@ApiResponse(
					responseCode = "404",
					description = "Short Link not found",
					content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
							schema = @Schema(implementation = ProblemDetail.class)))
	})
	public ResponseEntity<ShortLinkMetadataResponse> getMetadata(
			@Parameter(description = "Case-sensitive Short Code", example = "vINN7By")
			@PathVariable String shortCode) {
		ShortLinkMetadata metadata = shortLinkService.getMetadata(shortCode);
		ShortLink shortLink = metadata.shortLink();
		ShortLinkMetadataResponse response = new ShortLinkMetadataResponse(
				shortLink.shortCode(),
				shortenerProperties.shortUrlFor(shortLink.shortCode()),
				shortLink.destinationUrl(),
				shortLink.isCustomAlias(),
				shortLink.createdAt(),
				shortLink.expiresAt(),
				metadata.status());
		return ResponseEntity.ok(response);
	}

	public record CreateShortLinkRequest(
			@Schema(description = "Target http or https URL to shorten (max 2048 characters)",
					example = "https://example.com/articles/url-shortener",
					requiredMode = Schema.RequiredMode.REQUIRED)
			String destinationUrl,
			@Schema(description = "Optional case-sensitive Custom Alias (3 to 64 characters matching [a-zA-Z0-9_-])",
					example = "my-custom-link",
					requiredMode = Schema.RequiredMode.NOT_REQUIRED)
			String customAlias,
			@Schema(description = "Optional ISO-8601 UTC expiration timestamp strictly in the future; omit for a non-expiring Short Link",
					example = "2027-01-01T00:00:00Z",
					requiredMode = Schema.RequiredMode.NOT_REQUIRED)
			Instant expiresAt) {
	}

	public record CreateShortLinkResponse(
			@Schema(description = "Generated 7-character Base62 Short Code or requested Custom Alias", example = "vINN7By")
			String shortCode,
			@Schema(description = "Full redirectable URL for the Short Link", example = "http://localhost:8080/vINN7By")
			String shortUrl,
			@Schema(description = "Target Destination URL", example = "https://example.com/articles/url-shortener")
			String destinationUrl,
			@Schema(description = "UTC timestamp when the Short Link was created")
			Instant createdAt,
			@Schema(description = "Optional UTC timestamp when the Short Link expires, or null if non-expiring")
			Instant expiresAt) {
	}

	public record ShortLinkMetadataResponse(
			@Schema(description = "Generated 7-character Base62 Short Code or Custom Alias", example = "vINN7By")
			String shortCode,
			@Schema(description = "Full redirectable URL for the Short Link", example = "http://localhost:8080/vINN7By")
			String shortUrl,
			@Schema(description = "Target Destination URL", example = "https://example.com/articles/url-shortener")
			String destinationUrl,
			@Schema(description = "Whether the Short Code was explicitly chosen as a Custom Alias", example = "false")
			boolean customAlias,
			@Schema(description = "UTC timestamp when the Short Link was created")
			Instant createdAt,
			@Schema(description = "Optional UTC timestamp when the Short Link expires, or null if non-expiring")
			Instant expiresAt,
			@Schema(description = "Live lifecycle status evaluated at request time", example = "ACTIVE")
			ShortLinkStatus status) {
	}

}
