package com.gustavo_perini.url_shortener.shortlink;

import com.gustavo_perini.url_shortener.config.RedirectCacheProperties;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class ShortLinkService {

	private static final int MAX_GENERATION_ATTEMPTS = 100;

	private final ShortLinkRepository shortLinkRepository;

	private final ShortCodeCodec shortCodeCodec;

	private final DestinationUrlValidator destinationUrlValidator;

	private final CustomAliasValidator customAliasValidator;

	private final ShortLinkRedirectCache redirectCache;

	private final RedirectCacheProperties cacheProperties;

	private final TransactionTemplate transactionTemplate;

	private final Clock clock;

	public ShortLinkService(ShortLinkRepository shortLinkRepository, ShortCodeCodec shortCodeCodec,
			DestinationUrlValidator destinationUrlValidator, CustomAliasValidator customAliasValidator,
			ShortLinkRedirectCache redirectCache, RedirectCacheProperties cacheProperties,
			TransactionTemplate transactionTemplate, Clock clock) {
		this.shortLinkRepository = shortLinkRepository;
		this.shortCodeCodec = shortCodeCodec;
		this.destinationUrlValidator = destinationUrlValidator;
		this.customAliasValidator = customAliasValidator;
		this.redirectCache = redirectCache;
		this.cacheProperties = cacheProperties;
		this.transactionTemplate = transactionTemplate;
		this.clock = clock;
	}

	public ShortLink create(String destinationUrl, String customAlias, Instant expiresAt) {
		destinationUrlValidator.validate(destinationUrl);
		Instant now = Instant.now(clock);
		Instant normalizedExpiresAt = expiresAt == null ? null : expiresAt.truncatedTo(ChronoUnit.MICROS);
		if (normalizedExpiresAt != null && !normalizedExpiresAt.isAfter(now)) {
			throw new InvalidExpirationTimeException("Expiration time must be strictly in the future.");
		}
		if (customAlias != null) {
			customAliasValidator.validate(customAlias);
		}
		ShortLink created = transactionTemplate.execute(status -> {
			if (customAlias != null) {
				return shortLinkRepository.insertIfAbsent(customAlias, destinationUrl, true, now, normalizedExpiresAt)
						.orElseThrow(() -> new CustomAliasAlreadyExistsException(customAlias));
			}
			return createWithGeneratedCode(destinationUrl, now, normalizedExpiresAt);
		});
		if (created == null) {
			throw new IllegalStateException("Transaction returned null while creating Short Link.");
		}
		redirectCache.evict(created.shortCode());
		return created;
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

	public ShortLink resolveForRedirect(String shortCode) {
		Instant now = Instant.now(clock);
		Optional<CachedRedirect> cached = redirectCache.get(shortCode);
		if (cached.isPresent()) {
			return switch (cached.get()) {
				case CachedRedirect.Active active -> {
					if (active.shortLink().isExpiredAt(now)) {
						redirectCache.putExpired(shortCode, cacheProperties.negativeTtl());
						throw new ShortLinkExpiredException(shortCode);
					}
					yield active.shortLink();
				}
				case CachedRedirect.Expired _ -> throw new ShortLinkExpiredException(shortCode);
				case CachedRedirect.NotFound _ -> throw new ShortLinkNotFoundException(shortCode);
			};
		}
		Optional<ShortLink> found = shortLinkRepository.findByShortCode(shortCode);
		if (found.isEmpty()) {
			redirectCache.putNotFound(shortCode, cacheProperties.negativeTtl());
			throw new ShortLinkNotFoundException(shortCode);
		}
		ShortLink shortLink = found.get();
		if (shortLink.isExpiredAt(now)) {
			redirectCache.putExpired(shortCode, cacheProperties.negativeTtl());
			throw new ShortLinkExpiredException(shortCode);
		}
		redirectCache.putActive(shortLink, computeActiveTtl(shortLink, now));
		return shortLink;
	}

	private Duration computeActiveTtl(ShortLink shortLink, Instant now) {
		Duration defaultTtl = cacheProperties.activeTtl();
		if (shortLink.expiresAt() == null) {
			return defaultTtl;
		}
		Duration remaining = Duration.between(now, shortLink.expiresAt());
		return remaining.compareTo(defaultTtl) < 0 ? remaining : defaultTtl;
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
