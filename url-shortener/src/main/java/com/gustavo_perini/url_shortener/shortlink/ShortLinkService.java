package com.gustavo_perini.url_shortener.shortlink;

import java.time.Clock;
import java.time.Instant;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ShortLinkService {

	private final ShortLinkRepository shortLinkRepository;

	private final ShortCodeCodec shortCodeCodec;

	private final DestinationUrlValidator destinationUrlValidator;

	private final Clock clock;

	public ShortLinkService(ShortLinkRepository shortLinkRepository, ShortCodeCodec shortCodeCodec,
			DestinationUrlValidator destinationUrlValidator, Clock clock) {
		this.shortLinkRepository = shortLinkRepository;
		this.shortCodeCodec = shortCodeCodec;
		this.destinationUrlValidator = destinationUrlValidator;
		this.clock = clock;
	}

	@Transactional
	public ShortLink create(String destinationUrl) {
		destinationUrlValidator.validate(destinationUrl);
		long sequenceId = shortLinkRepository.nextSequenceValue();
		String shortCode = shortCodeCodec.encode(sequenceId);
		Instant now = Instant.now(clock);
		return shortLinkRepository.insert(shortCode, destinationUrl, false, now, null);
	}

	@Transactional(readOnly = true)
	public ShortLink resolveForRedirect(String shortCode) {
		return shortLinkRepository.findByShortCode(shortCode)
				.orElseThrow(() -> new ShortLinkNotFoundException(shortCode));
	}

}
