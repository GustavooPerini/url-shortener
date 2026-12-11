package com.gustavo_perini.url_shortener.shortlink;

public class ShortLinkExpiredException extends RuntimeException {

	public ShortLinkExpiredException(String shortCode) {
		super("Short Link for Short Code '" + shortCode + "' has expired.");
	}

}
