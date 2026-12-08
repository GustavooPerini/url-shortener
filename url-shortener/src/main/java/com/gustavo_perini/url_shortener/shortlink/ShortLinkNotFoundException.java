package com.gustavo_perini.url_shortener.shortlink;

public class ShortLinkNotFoundException extends RuntimeException {

	public ShortLinkNotFoundException(String shortCode) {
		super("No Short Link found for Short Code '" + shortCode + "'.");
	}

}
