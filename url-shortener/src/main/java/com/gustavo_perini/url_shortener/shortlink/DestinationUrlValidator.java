package com.gustavo_perini.url_shortener.shortlink;

import com.gustavo_perini.url_shortener.config.ShortenerProperties;
import java.net.URI;
import java.net.URISyntaxException;
import org.springframework.stereotype.Component;

@Component
public class DestinationUrlValidator {

	public static final int MAX_LENGTH = 2048;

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

		if (host.equalsIgnoreCase(shortenerProperties.configuredHost())) {
			throw new InvalidDestinationUrlException(
					"Destination URL must not point to this URL shortener's own host.");
		}
	}

}
