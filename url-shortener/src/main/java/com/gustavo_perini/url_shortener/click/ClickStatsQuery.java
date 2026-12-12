package com.gustavo_perini.url_shortener.click;

import java.time.Instant;

public record ClickStatsQuery(Instant from, Instant to, ClickStatsGranularity granularity) {

	public ClickStatsQuery {
		granularity = granularity != null ? granularity : ClickStatsGranularity.DAY;
		if (from != null && to != null && from.isAfter(to)) {
			throw new InvalidClickStatsQueryException("Query parameter 'from' must not be after 'to'");
		}
	}

}
