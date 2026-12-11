package com.gustavo_perini.url_shortener.shortlink;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

@Component
public class CustomAliasValidator {

	public static final int MIN_LENGTH = 3;

	public static final int MAX_LENGTH = 64;

	private static final Pattern ALLOWED_PATTERN = Pattern.compile("[a-zA-Z0-9_-]+");

	private static final Set<String> RESERVED_ALIASES = Set.of(
			"api",
			"actuator",
			"swagger-ui",
			"v3",
			"favicon.ico",
			"robots.txt"
	);

	public void validate(String customAlias) {
		if (customAlias == null || customAlias.isBlank()) {
			throw new InvalidCustomAliasException("Custom Alias must not be blank.");
		}
		if (RESERVED_ALIASES.contains(customAlias.toLowerCase(Locale.ROOT))) {
			throw new InvalidCustomAliasException(
					"Custom Alias '" + customAlias + "' is reserved and cannot be used.");
		}
		if (customAlias.length() < MIN_LENGTH || customAlias.length() > MAX_LENGTH) {
			throw new InvalidCustomAliasException(
					"Custom Alias must be between " + MIN_LENGTH + " and " + MAX_LENGTH + " characters.");
		}
		if (!ALLOWED_PATTERN.matcher(customAlias).matches()) {
			throw new InvalidCustomAliasException(
					"Custom Alias may only contain ASCII letters, digits, hyphens, and underscores.");
		}
	}

}
