package com.gustavo_perini.url_shortener.click;

import java.time.Instant;

public record ClickEvent(
		long shortLinkId,
		String shortCode,
		Instant clickedAt,
		String referrer,
		String userAgent) {

}
