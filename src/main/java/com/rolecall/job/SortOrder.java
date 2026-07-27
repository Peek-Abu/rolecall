package com.rolecall.job;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/**
 * Result ordering for /v1/jobs. The SQL fragment is baked into the enum rather
 * than derived from the request so the ORDER BY clause can never carry caller
 * input into the statement.
 */
public enum SortOrder {
  /** Best text match first; recency breaks ties. */
  RELEVANCE("score DESC, coalesce(j.posted_at, j.first_seen_at) DESC, j.id"),
  /**
   * Newest first. Falls back to first_seen_at because a large share of postings
   * carry no posted_at, and sorting on posted_at alone would bury them.
   */
  NEWEST("coalesce(j.posted_at, j.first_seen_at) DESC, score DESC, j.id");

  private final String sqlClause;

  SortOrder(String sqlClause) {
    this.sqlClause = sqlClause;
  }

  public String sqlClause() {
    return sqlClause;
  }

  /** Parses the {@code sort} query param; null/blank means {@link #RELEVANCE}. */
  public static SortOrder parse(String value) {
    if (value == null || value.isBlank()) return RELEVANCE;
    return switch (value.trim().toLowerCase()) {
      case "relevance" -> RELEVANCE;
      case "newest" -> NEWEST;
      default -> throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST, "invalid 'sort' value (expected relevance or newest)");
    };
  }
}
