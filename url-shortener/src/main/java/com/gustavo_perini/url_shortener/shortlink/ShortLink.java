package com.gustavo_perini.url_shortener.shortlink;

import java.time.Instant;

public record ShortLink(
		long id,
		String shortCode,
		String destinationUrl,
		boolean isCustomAlias,
		Instant createdAt,
		Instant expiresAt) {

	public boolean isExpiredAt(Instant instant) {
		return expiresAt != null && !instant.isBefore(expiresAt);
	}

	public ShortLinkStatus statusAt(Instant instant) {
		return isExpiredAt(instant) ? ShortLinkStatus.EXPIRED : ShortLinkStatus.ACTIVE;
	}

}
