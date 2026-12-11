package com.gustavo_perini.url_shortener.shortlink;

public class InvalidExpirationTimeException extends RuntimeException {

	public InvalidExpirationTimeException(String message) {
		super(message);
	}

}
