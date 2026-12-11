package com.gustavo_perini.url_shortener.shortlink;

public class CustomAliasAlreadyExistsException extends RuntimeException {

	public CustomAliasAlreadyExistsException(String customAlias) {
		super("Custom Alias '" + customAlias + "' is already in use.");
	}

}
