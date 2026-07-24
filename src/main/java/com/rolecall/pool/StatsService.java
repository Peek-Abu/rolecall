package com.rolecall.pool;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** Aggregate operational counts for the admin stats endpoint. */
@Service
public class StatsService {

  public record Stats(BoardStats boards, JobStats jobs, Instant lastSuccessfulSweep) {}

  public record BoardStats(
      long total, long active, Map<String, Long> byStatus, Map<String, Long> byProvider) {}

  public record JobStats(long total, long open, long closed) {}

  private final JdbcTemplate jdbc;

  public StatsService(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  public Stats getStats() {
    long boardsTotal = count("SELECT count(*) FROM board_pool");
    long boardsActive = count("SELECT count(*) FROM board_pool WHERE active");
    Map<String, Long> byStatus =
        groupCount("SELECT status, count(*) FROM board_pool GROUP BY status");
    Map<String, Long> byProvider =
        groupCount("SELECT provider, count(*) FROM board_pool GROUP BY provider");

    long jobsTotal = count("SELECT count(*) FROM jobs");
    long jobsOpen = count("SELECT count(*) FROM jobs WHERE closed_at IS NULL");

    Instant lastSweep = jdbc.query(
        "SELECT max(last_success_at) FROM board_pool",
        rs -> rs.next() && rs.getTimestamp(1) != null ? rs.getTimestamp(1).toInstant() : null);

    return new Stats(
        new BoardStats(boardsTotal, boardsActive, byStatus, byProvider),
        new JobStats(jobsTotal, jobsOpen, jobsTotal - jobsOpen),
        lastSweep);
  }

  private long count(String sql) {
    Long n = jdbc.queryForObject(sql, Long.class);
    return n == null ? 0 : n;
  }

  private Map<String, Long> groupCount(String sql) {
    Map<String, Long> map = new LinkedHashMap<>();
    jdbc.query(sql, rs -> {
      map.put(rs.getString(1), rs.getLong(2));
    });
    return map;
  }
}
