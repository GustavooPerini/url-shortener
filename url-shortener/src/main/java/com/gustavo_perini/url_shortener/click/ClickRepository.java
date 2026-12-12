package com.gustavo_perini.url_shortener.click;

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Types;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.springframework.jdbc.core.BatchPreparedStatementSetter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class ClickRepository {

	private final JdbcTemplate jdbcTemplate;

	private final JdbcClient jdbcClient;

	public ClickRepository(JdbcTemplate jdbcTemplate, JdbcClient jdbcClient) {
		this.jdbcTemplate = jdbcTemplate;
		this.jdbcClient = jdbcClient;
	}

	@Transactional
	public void batchInsert(List<ClickEvent> events) {
		if (events.isEmpty()) {
			return;
		}
		jdbcTemplate.batchUpdate("""
				INSERT INTO clicks (short_link_id, clicked_at, referrer, user_agent)
				SELECT ?, ?, ?, ?
				WHERE EXISTS (SELECT 1 FROM short_links WHERE id = ?)
				""",
				new BatchPreparedStatementSetter() {
					@Override
					public void setValues(PreparedStatement ps, int i) throws SQLException {
						ClickEvent event = events.get(i);
						ps.setLong(1, event.shortLinkId());
						ps.setObject(2, OffsetDateTime.ofInstant(event.clickedAt(), ZoneOffset.UTC),
								Types.TIMESTAMP_WITH_TIMEZONE);
						ps.setObject(3, event.referrer(), Types.VARCHAR);
						ps.setObject(4, event.userAgent(), Types.VARCHAR);
						ps.setLong(5, event.shortLinkId());
					}

					@Override
					public int getBatchSize() {
						return events.size();
					}
				});
	}

	public long countByShortLinkId(long shortLinkId) {
		return jdbcClient.sql("""
				SELECT COUNT(*)
				FROM clicks
				WHERE short_link_id = :shortLinkId
				""")
				.param("shortLinkId", shortLinkId)
				.query(Long.class)
				.single();
	}

}
