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

	static final String DIRECT_REFERRER = "Direct";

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

	public List<ClickTimeBucket> aggregateClicksOverTime(long shortLinkId, ClickStatsQuery query) {
		String sql = """
				SELECT date_trunc(:granularity, clicked_at, 'UTC') AS bucket,
				       COUNT(*) AS clicks
				FROM clicks
				""" + buildWhereClause(query) + """
				GROUP BY bucket
				ORDER BY bucket ASC
				""";
		return bindRangeParams(jdbcClient.sql(sql)
				.param("granularity", query.granularity().postgresTruncUnit()), shortLinkId, query)
				.query((rs, rowNum) -> new ClickTimeBucket(
						rs.getObject("bucket", OffsetDateTime.class).toInstant(),
						rs.getLong("clicks")))
				.list();
	}

	public List<ReferrerClickCount> aggregateTopReferrers(long shortLinkId, ClickStatsQuery query, int limit) {
		String sql = """
				SELECT COALESCE(referrer, :directReferrer) COLLATE "C" AS normalized_referrer,
				       COUNT(*) AS clicks
				FROM clicks
				""" + buildWhereClause(query) + """
				GROUP BY normalized_referrer
				ORDER BY clicks DESC, normalized_referrer ASC
				LIMIT :limit
				""";
		return bindRangeParams(jdbcClient.sql(sql)
				.param("directReferrer", DIRECT_REFERRER)
				.param("limit", limit), shortLinkId, query)
				.query((rs, rowNum) -> new ReferrerClickCount(
						rs.getString("normalized_referrer"),
						rs.getLong("clicks")))
				.list();
	}

	private static String buildWhereClause(ClickStatsQuery query) {
		StringBuilder where = new StringBuilder("WHERE short_link_id = :shortLinkId\n");
		if (query.from() != null) {
			where.append("  AND clicked_at >= :from\n");
		}
		if (query.to() != null) {
			where.append("  AND clicked_at <= :to\n");
		}
		return where.toString();
	}

	private static JdbcClient.StatementSpec bindRangeParams(
			JdbcClient.StatementSpec spec,
			long shortLinkId,
			ClickStatsQuery query) {
		JdbcClient.StatementSpec bound = spec.param("shortLinkId", shortLinkId);
		if (query.from() != null) {
			bound = bound.param("from", OffsetDateTime.ofInstant(query.from(), ZoneOffset.UTC),
					Types.TIMESTAMP_WITH_TIMEZONE);
		}
		if (query.to() != null) {
			bound = bound.param("to", OffsetDateTime.ofInstant(query.to(), ZoneOffset.UTC),
					Types.TIMESTAMP_WITH_TIMEZONE);
		}
		return bound;
	}

}
