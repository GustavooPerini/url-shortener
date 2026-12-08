package com.gustavo_perini.url_shortener;

import java.time.Instant;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

@TestConfiguration(proxyBeanMethods = false)
public class TestClockConfiguration {

	public static final Instant DEFAULT_INSTANT = Instant.parse("2026-01-15T10:30:00Z");

	@Bean
	MutableClock clock() {
		return new MutableClock(DEFAULT_INSTANT);
	}

}
