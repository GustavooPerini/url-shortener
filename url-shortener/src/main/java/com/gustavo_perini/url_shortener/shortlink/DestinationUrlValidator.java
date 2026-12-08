package com.gustavo_perini.url_shortener.shortlink;

import com.gustavo_perini.url_shortener.config.ShortenerProperties;
import java.net.URI;
import java.net.URISyntaxException;
import org.springframework.stereotype.Component;

@Component
public class DestinationUrlValidator {

	public static final int MAX_LENGTH = 2048;

	private static final int MIN_PORT = 1;

	private static final int MAX_PORT = 65535;

	private final ShortenerProperties shortenerProperties;

	public DestinationUrlValidator(ShortenerProperties shortenerProperties) {
		this.shortenerProperties = shortenerProperties;
	}

	public void validate(String destinationUrl) {
		if (destinationUrl == null || destinationUrl.isBlank()) {
			throw new InvalidDestinationUrlException("Destination URL must not be blank.");
		}
		if (destinationUrl.length() > MAX_LENGTH) {
			throw new InvalidDestinationUrlException(
					"Destination URL must not exceed " + MAX_LENGTH + " characters.");
		}

		URI uri;
		try {
			uri = new URI(destinationUrl);
		}
		catch (URISyntaxException ex) {
			throw new InvalidDestinationUrlException("Destination URL is malformed.");
		}

		String scheme = uri.getScheme();
		if (scheme == null || (!scheme.equalsIgnoreCase("http") && !scheme.equalsIgnoreCase("https"))) {
			throw new InvalidDestinationUrlException("Destination URL must use the http or https scheme.");
		}

		String host = uri.getHost();
		if (host == null || host.isBlank()) {
			throw new InvalidDestinationUrlException("Destination URL must include a valid host.");
		}

		int port = uri.getPort();
		if (port != -1 && (port < MIN_PORT || port > MAX_PORT)) {
			throw new InvalidDestinationUrlException("Destination URL has an invalid port.");
		}

		if (normalizeHost(host).equalsIgnoreCase(normalizeHost(shortenerProperties.configuredHost()))) {
			throw new InvalidDestinationUrlException(
					"Destination URL must not point to this URL shortener's own host.");
		}
	}

	private static String normalizeHost(String host) {
		int end = host.length();
		while (end > 0 && host.charAt(end - 1) == '.') {
			end--;
		}
		return host.substring(0, end);
	}

}
