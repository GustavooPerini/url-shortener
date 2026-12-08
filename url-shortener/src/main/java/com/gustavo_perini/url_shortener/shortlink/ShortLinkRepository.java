package com.gustavo_perini.url_shortener.shortlink;

import java.sql.ResultSet;
import java.sql.SQLException;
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

	public ShortLink insert(String shortCode, String destinationUrl, Instant createdAt) {
		return jdbcClient.sql("""
				INSERT INTO short_links (short_code, destination_url, created_at)
				VALUES (:shortCode, :destinationUrl, :createdAt)
				RETURNING id, short_code, destination_url, created_at
				""")
				.param("shortCode", shortCode)
				.param("destinationUrl", destinationUrl)
				.param("createdAt", OffsetDateTime.ofInstant(createdAt, ZoneOffset.UTC))
				.query(ShortLinkRepository::mapRow)
				.single();
	}

	public Optional<ShortLink> findByShortCode(String shortCode) {
		return jdbcClient.sql("""
				SELECT id, short_code, destination_url, created_at
				FROM short_links
				WHERE short_code = :shortCode
				""")
				.param("shortCode", shortCode)
				.query(ShortLinkRepository::mapRow)
				.optional();
	}

	private static ShortLink mapRow(ResultSet rs, int rowNum) throws SQLException {
		OffsetDateTime createdAt = rs.getObject("created_at", OffsetDateTime.class);
		return new ShortLink(
				rs.getLong("id"),
				rs.getString("short_code"),
				rs.getString("destination_url"),
				createdAt.toInstant());
	}

}
