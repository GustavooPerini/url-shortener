package com.gustavo_perini.url_shortener.click;

import com.gustavo_perini.url_shortener.shortlink.ShortLink;
import com.gustavo_perini.url_shortener.shortlink.ShortLinkNotFoundException;
import com.gustavo_perini.url_shortener.shortlink.ShortLinkRepository;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ClickAnalyticsService {

	private static final int TOP_REFERRERS_LIMIT = 10;

	private final ShortLinkRepository shortLinkRepository;

	private final ClickRepository clickRepository;

	public ClickAnalyticsService(ShortLinkRepository shortLinkRepository, ClickRepository clickRepository) {
		this.shortLinkRepository = shortLinkRepository;
		this.clickRepository = clickRepository;
	}

	@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
	public ClickStats getStats(String shortCode, ClickStatsQuery query) {
		ShortLink shortLink = shortLinkRepository.findByShortCode(shortCode)
				.orElseThrow(() -> new ShortLinkNotFoundException(shortCode));
		List<ClickTimeBucket> clicksOverTime = clickRepository.aggregateClicksOverTime(shortLink.id(), query);
		List<ReferrerClickCount> topReferrers = clickRepository.aggregateTopReferrers(
				shortLink.id(),
				query,
				TOP_REFERRERS_LIMIT);
		long totalClicks = clicksOverTime.stream().mapToLong(ClickTimeBucket::clicks).sum();
		return new ClickStats(shortLink.shortCode(), totalClicks, clicksOverTime, topReferrers);
	}

}
