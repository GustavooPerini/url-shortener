package com.gustavo_perini.url_shortener.click;

import com.gustavo_perini.url_shortener.shortlink.ShortLink;
import com.gustavo_perini.url_shortener.shortlink.ShortLinkNotFoundException;
import com.gustavo_perini.url_shortener.shortlink.ShortLinkRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ClickAnalyticsService {

	private final ShortLinkRepository shortLinkRepository;

	private final ClickRepository clickRepository;

	public ClickAnalyticsService(ShortLinkRepository shortLinkRepository, ClickRepository clickRepository) {
		this.shortLinkRepository = shortLinkRepository;
		this.clickRepository = clickRepository;
	}

	@Transactional(readOnly = true)
	public ClickStats getStats(String shortCode) {
		ShortLink shortLink = shortLinkRepository.findByShortCode(shortCode)
				.orElseThrow(() -> new ShortLinkNotFoundException(shortCode));
		long totalClicks = clickRepository.countByShortLinkId(shortLink.id());
		return new ClickStats(shortLink.shortCode(), totalClicks);
	}

}
