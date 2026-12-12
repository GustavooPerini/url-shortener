package com.gustavo_perini.url_shortener.click;

import com.gustavo_perini.url_shortener.shortlink.ShortLink;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

public record ClickEvent(
		long shortLinkId,
		String shortCode,
		Instant clickedAt,
		String referrer,
		String userAgent) {

	public static ClickEvent of(ShortLink shortLink, Instant clickedAt, String referrer, String userAgent) {
		return new ClickEvent(
				shortLink.id(),
				shortLink.shortCode(),
				clickedAt.truncatedTo(ChronoUnit.MICROS),
				normalizeHeader(referrer),
				normalizeHeader(userAgent));
	}

	private static String normalizeHeader(String value) {
		return value == null || value.isBlank() ? null : value;
	}

}
