package com.gustavo_perini.url_shortener.config;

import java.net.URI;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties(prefix = "app.shortener")
public record ShortenerProperties(
		@DefaultValue("http://localhost:8080") URI baseUrl) {

	public ShortenerProperties {
		if (baseUrl == null || baseUrl.getHost() == null || baseUrl.getHost().isBlank()) {
			throw new IllegalArgumentException("app.shortener.base-url must be a valid URI with a host");
		}
	}

	public String shortUrlFor(String shortCode) {
		String base = baseUrl.toString();
		if (base.endsWith("/")) {
			return base + shortCode;
		}
		return base + "/" + shortCode;
	}

	public String configuredHost() {
		return baseUrl.getHost();
	}

}
