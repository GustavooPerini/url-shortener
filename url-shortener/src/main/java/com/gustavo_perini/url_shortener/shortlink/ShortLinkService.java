package com.gustavo_perini.url_shortener.shortlink;

import java.time.Clock;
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

	private final RedisShortLinkCache redirectCache;

	private final TransactionTemplate transactionTemplate;

	private final Clock clock;

	public ShortLinkService(ShortLinkRepository shortLinkRepository, ShortCodeCodec shortCodeCodec,
			DestinationUrlValidator destinationUrlValidator, CustomAliasValidator customAliasValidator,
			RedisShortLinkCache redirectCache, TransactionTemplate transactionTemplate, Clock clock) {
		this.shortLinkRepository = shortLinkRepository;
		this.shortCodeCodec = shortCodeCodec;
		this.destinationUrlValidator = destinationUrlValidator;
		this.customAliasValidator = customAliasValidator;
		this.redirectCache = redirectCache;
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
				case CachedRedirect.Active active -> requireActiveForRedirect(active.shortLink(), now);
				case CachedRedirect.Expired _ -> throw new ShortLinkExpiredException(shortCode);
				case CachedRedirect.NotFound _ -> throw new ShortLinkNotFoundException(shortCode);
			};
		}
		ShortLink shortLink = shortLinkRepository.findByShortCode(shortCode)
				.orElseThrow(() -> {
					redirectCache.putNotFound(shortCode);
					return new ShortLinkNotFoundException(shortCode);
				});
		requireActiveForRedirect(shortLink, now);
		redirectCache.putActive(shortLink, now);
		return shortLink;
	}

	private ShortLink requireActiveForRedirect(ShortLink shortLink, Instant now) {
		if (shortLink.isExpiredAt(now)) {
			redirectCache.putExpired(shortLink.shortCode());
			throw new ShortLinkExpiredException(shortLink.shortCode());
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
