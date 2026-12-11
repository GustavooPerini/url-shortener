package com.gustavo_perini.url_shortener.shortlink;

import com.gustavo_perini.url_shortener.config.RedirectCacheProperties;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
public class RedisShortLinkCache {

	public static final String KEY_PREFIX = "short-link:";

	private static final Logger log = LoggerFactory.getLogger(RedisShortLinkCache.class);

	private final StringRedisTemplate redisTemplate;

	private final ObjectMapper objectMapper;

	private final RedirectCacheProperties cacheProperties;

	public RedisShortLinkCache(StringRedisTemplate redisTemplate, ObjectMapper objectMapper,
			RedirectCacheProperties cacheProperties) {
		this.redisTemplate = redisTemplate;
		this.objectMapper = objectMapper;
		this.cacheProperties = cacheProperties;
	}

	public Optional<CachedRedirect> get(String shortCode) {
		try {
			String rawValue = redisTemplate.opsForValue().get(cacheKey(shortCode));
			if (rawValue == null) {
				return Optional.empty();
			}
			CacheEntry entry = objectMapper.readValue(rawValue, CacheEntry.class);
			if (entry == null || entry.type() == null) {
				log.warn("Ignoring malformed redirect cache entry for Short Code '{}'", shortCode);
				return Optional.empty();
			}
			return switch (entry.type()) {
				case ACTIVE -> entry.shortLink() == null
						? Optional.empty()
						: Optional.of(new CachedRedirect.Active(entry.shortLink()));
				case NOT_FOUND -> Optional.of(new CachedRedirect.NotFound());
				case EXPIRED -> Optional.of(new CachedRedirect.Expired());
			};
		}
		catch (RuntimeException ex) {
			log.warn("Redis read failed for Short Code '{}'; falling back to PostgreSQL: {}",
					shortCode, ex.getMessage());
			return Optional.empty();
		}
	}

	public void putActive(ShortLink shortLink, Instant now) {
		Duration ttl = computeActiveTtl(shortLink, now);
		putEntry(shortLink.shortCode(), new CacheEntry(CacheEntryType.ACTIVE, shortLink), ttl);
	}

	public void putNotFound(String shortCode) {
		putEntry(shortCode, new CacheEntry(CacheEntryType.NOT_FOUND, null), cacheProperties.negativeTtl());
	}

	public void putExpired(String shortCode) {
		putEntry(shortCode, new CacheEntry(CacheEntryType.EXPIRED, null), cacheProperties.negativeTtl());
	}

	public void evict(String shortCode) {
		try {
			redisTemplate.delete(cacheKey(shortCode));
		}
		catch (RuntimeException ex) {
			log.warn("Redis eviction failed for Short Code '{}'; continuing without eviction: {}",
					shortCode, ex.getMessage());
		}
	}

	private Duration computeActiveTtl(ShortLink shortLink, Instant now) {
		Duration defaultTtl = cacheProperties.activeTtl();
		if (shortLink.expiresAt() == null) {
			return defaultTtl;
		}
		Duration remaining = Duration.between(now, shortLink.expiresAt());
		return remaining.compareTo(defaultTtl) < 0 ? remaining : defaultTtl;
	}

	private void putEntry(String shortCode, CacheEntry entry, Duration ttl) {
		if (ttl == null || ttl.toMillis() <= 0) {
			return;
		}
		try {
			String serialized = objectMapper.writeValueAsString(entry);
			redisTemplate.opsForValue().set(cacheKey(shortCode), serialized, ttl);
		}
		catch (RuntimeException ex) {
			log.warn("Redis write failed for Short Code '{}'; continuing without caching: {}",
					shortCode, ex.getMessage());
		}
	}

	private static String cacheKey(String shortCode) {
		return KEY_PREFIX + shortCode;
	}

	private enum CacheEntryType {
		ACTIVE,
		NOT_FOUND,
		EXPIRED
	}

	private record CacheEntry(CacheEntryType type, ShortLink shortLink) {
	}

}
