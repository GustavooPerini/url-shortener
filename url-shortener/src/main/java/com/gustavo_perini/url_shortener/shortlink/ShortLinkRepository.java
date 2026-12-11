package com.gustavo_perini.url_shortener.shortlink;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class ShortLinkRepository {

	private final JdbcClient jdbcClient;

	public ShortLinkRepository(JdbcClient jdbcClient) {
		this.jdbcClient = jdbcClient;
	}

	public long nextSequenceValue() {
		return jdbcClient.sql("SELECT nextval('short_link_seq')")
				.query(Long.class)
				.single();
	}

	public Optional<ShortLink> insertIfAbsent(String shortCode, String destinationUrl, boolean isCustomAlias,
			Instant createdAt, Instant expiresAt) {
		OffsetDateTime expiresAtUtc = expiresAt == null ? null : OffsetDateTime.ofInstant(expiresAt, ZoneOffset.UTC);
		return jdbcClient.sql("""
				INSERT INTO short_links (short_code, destination_url, is_custom_alias, created_at, expires_at)
				VALUES (:shortCode, :destinationUrl, :isCustomAlias, :createdAt, :expiresAt)
				ON CONFLICT (short_code) DO NOTHING
				RETURNING id, short_code, destination_url, is_custom_alias, created_at, expires_at
				""")
				.param("shortCode", shortCode)
				.param("destinationUrl", destinationUrl)
				.param("isCustomAlias", isCustomAlias)
				.param("createdAt", OffsetDateTime.ofInstant(createdAt, ZoneOffset.UTC))
				.param("expiresAt", expiresAtUtc, Types.TIMESTAMP_WITH_TIMEZONE)
				.query(ShortLinkRepository::mapRow)
				.optional();
	}

	public Optional<ShortLink> findByShortCode(String shortCode) {
		return jdbcClient.sql("""
				SELECT id, short_code, destination_url, is_custom_alias, created_at, expires_at
				FROM short_links
				WHERE short_code = :shortCode
				""")
				.param("shortCode", shortCode)
				.query(ShortLinkRepository::mapRow)
				.optional();
	}

	private static ShortLink mapRow(ResultSet rs, int rowNum) throws SQLException {
		OffsetDateTime createdAt = rs.getObject("created_at", OffsetDateTime.class);
		OffsetDateTime expiresAt = rs.getObject("expires_at", OffsetDateTime.class);
		return new ShortLink(
				rs.getLong("id"),
				rs.getString("short_code"),
				rs.getString("destination_url"),
				rs.getBoolean("is_custom_alias"),
				createdAt.toInstant(),
				expiresAt == null ? null : expiresAt.toInstant());
	}

}
