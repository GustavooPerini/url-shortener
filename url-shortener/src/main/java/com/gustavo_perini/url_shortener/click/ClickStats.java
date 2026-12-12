package com.gustavo_perini.url_shortener.click;

import java.util.List;

public record ClickStats(
		String shortCode,
		long totalClicks,
		List<ClickTimeBucket> clicksOverTime,
		List<ReferrerClickCount> topReferrers) {

	public ClickStats {
		clicksOverTime = List.copyOf(clicksOverTime);
		topReferrers = List.copyOf(topReferrers);
	}

}
