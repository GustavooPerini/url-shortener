package com.gustavo_perini.url_shortener.shortlink;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ShortLinkService {

	private static final int MAX_GENERATION_ATTEMPTS = 100;

	private final ShortLinkRepository shortLinkRepository;

	private final ShortCodeCodec shortCodeCodec;

	private final DestinationUrlValidator destinationUrlValidator;

	private final CustomAliasValidator customAliasValidator;

	private final Clock clock;

	public ShortLinkService(ShortLinkRepository shortLinkRepository, ShortCodeCodec shortCodeCodec,
			DestinationUrlValidator destinationUrlValidator, CustomAliasValidator customAliasValidator, Clock clock) {
		this.shortLinkRepository = shortLinkRepository;
		this.shortCodeCodec = shortCodeCodec;
		this.destinationUrlValidator = destinationUrlValidator;
		this.customAliasValidator = customAliasValidator;
		this.clock = clock;
	}

	@Transactional
	public ShortLink create(String destinationUrl, String customAlias, Instant expiresAt) {
		destinationUrlValidator.validate(destinationUrl);
		Instant now = Instant.now(clock);
		Instant normalizedExpiresAt = expiresAt == null ? null : expiresAt.truncatedTo(ChronoUnit.MICROS);
		if (normalizedExpiresAt != null && !normalizedExpiresAt.isAfter(now)) {
			throw new InvalidExpirationTimeException("Expiration time must be strictly in the future.");
		}
		if (customAlias != null) {
			customAliasValidator.validate(customAlias);
			return shortLinkRepository.insertIfAbsent(customAlias, destinationUrl, true, now, normalizedExpiresAt)
					.orElseThrow(() -> new CustomAliasAlreadyExistsException(customAlias));
		}
		return createWithGeneratedCode(destinationUrl, now, normalizedExpiresAt);
	}

	private ShortLink createWithGeneratedCode(String destinationUrl, Instant now, Instant expiresAt) {
		for (int attempt = 0; attempt < MAX_GENERATION_ATTEMPTS; attempt++) {
			long sequenceId = shortLinkRepository.nextSequenceValue();
			String shortCode = shortCodeCodec.encode(sequenceId);
			Optional<ShortLink> created = shortLinkRepository.insertIfAbsent(shortCode, destinationUrl, false, now,
					expiresAt);
			if (created.isPresent()) {
				return created.get();
			}
		}
		throw new IllegalStateException(
				"Failed to generate a unique Short Code after " + MAX_GENERATION_ATTEMPTS + " attempts.");
	}

	@Transactional(readOnly = true)
	public ShortLink resolveForRedirect(String shortCode) {
		ShortLink shortLink = findShortLinkOrThrow(shortCode);
		if (shortLink.isExpiredAt(Instant.now(clock))) {
			throw new ShortLinkExpiredException(shortCode);
		}
		return shortLink;
	}

	@Transactional(readOnly = true)
	public ShortLinkMetadata getMetadata(String shortCode) {
		ShortLink shortLink = findShortLinkOrThrow(shortCode);
		return new ShortLinkMetadata(shortLink, shortLink.statusAt(Instant.now(clock)));
	}

	private ShortLink findShortLinkOrThrow(String shortCode) {
		return shortLinkRepository.findByShortCode(shortCode)
				.orElseThrow(() -> new ShortLinkNotFoundException(shortCode));
	}

}
