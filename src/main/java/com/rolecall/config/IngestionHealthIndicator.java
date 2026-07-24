package com.rolecall.config;

import java.time.Instant;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Surfaces ingestion state under /actuator/health as the "ingestion" component. */
@Component("ingestion")
public class IngestionHealthIndicator implements HealthIndicator {

  private final JdbcTemplate jdbc;

  public IngestionHealthIndicator(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public Health health() {
    Long poolSize = jdbc.queryForObject(
        "SELECT count(*) FROM board_pool WHERE active", Long.class);
    Long openJobs = jdbc.queryForObject(
        "SELECT count(*) FROM jobs WHERE closed_at IS NULL", Long.class);
    Instant lastSweep = jdbc.query(
        "SELECT max(last_success_at) FROM board_pool",
        rs -> rs.next() && rs.getTimestamp(1) != null ? rs.getTimestamp(1).toInstant() : null);
    return Health.up()
        .withDetail("activeBoards", poolSize)
        .withDetail("openJobs", openJobs)
        .withDetail("lastSuccessfulSweep", lastSweep == null ? "never" : lastSweep.toString())
        .build();
  }
}
