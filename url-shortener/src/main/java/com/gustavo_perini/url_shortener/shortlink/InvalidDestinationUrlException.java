package com.gustavo_perini.url_shortener.shortlink;

public class InvalidDestinationUrlException extends RuntimeException {

	public InvalidDestinationUrlException(String message) {
		super(message);
	}

}
