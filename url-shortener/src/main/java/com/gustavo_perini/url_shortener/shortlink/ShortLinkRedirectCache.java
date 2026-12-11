package com.gustavo_perini.url_shortener.shortlink;

import java.time.Duration;
import java.util.Optional;

public interface ShortLinkRedirectCache {

	Optional<CachedRedirect> get(String shortCode);

	void putActive(ShortLink shortLink, Duration ttl);

	void putNotFound(String shortCode, Duration ttl);

	void putExpired(String shortCode, Duration ttl);

	void evict(String shortCode);

}
