package com.gustavo_perini.url_shortener.shortlink;

public sealed interface CachedRedirect {

	record Active(ShortLink shortLink) implements CachedRedirect {
	}

	record NotFound() implements CachedRedirect {
	}

	record Expired() implements CachedRedirect {
	}

}
