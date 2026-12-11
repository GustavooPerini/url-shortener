package com.gustavo_perini.url_shortener.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties(prefix = "app.shortener.cache")
public record RedirectCacheProperties(
		@DefaultValue("24h") Duration activeTtl,
		@DefaultValue("60s") Duration negativeTtl) {

	public RedirectCacheProperties {
		if (activeTtl == null || activeTtl.isZero() || activeTtl.isNegative()) {
			throw new IllegalArgumentException("app.shortener.cache.active-ttl must be positive");
		}
		if (negativeTtl == null || negativeTtl.isZero() || negativeTtl.isNegative()) {
			throw new IllegalArgumentException("app.shortener.cache.negative-ttl must be positive");
		}
	}

}
