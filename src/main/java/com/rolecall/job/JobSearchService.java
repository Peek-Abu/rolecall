package com.rolecall.job;

import java.sql.Array;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class JobSearchService {

  private final JdbcTemplate jdbc;

  public JobSearchService(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  public SearchResponse search(
      List<String> include,
      List<String> exclude,
      List<String> location,
      Instant since,
      boolean openOnly,
      int page,
      int pageSize) {
    List<String> includeTerms = clean(include);
    List<String> excludeTerms = clean(exclude);
    List<String> locationTerms = clean(location);
    boolean hasInclude = !includeTerms.isEmpty();

    StringBuilder where = new StringBuilder("WHERE TRUE");
    List<Object> filterParams = new ArrayList<>();

    if (hasInclude) {
      where.append(" AND j.search_vector @@ ").append(tsQueryExpr(includeTerms.size()));
      filterParams.addAll(includeTerms);
    }
    for (String term : excludeTerms) {
      where.append(" AND lower(j.title) NOT LIKE ?");
      filterParams.add("%" + term.toLowerCase() + "%");
    }
    if (!locationTerms.isEmpty()) {
      where.append(" AND (");
      for (int i = 0; i < locationTerms.size(); i++) {
        if (i > 0) where.append(" OR ");
        where.append("lower(coalesce(j.location, '')) LIKE ?");
        filterParams.add("%" + locationTerms.get(i).toLowerCase() + "%");
      }
      where.append(")");
    }
    if (since != null) {
      where.append(" AND coalesce(j.posted_at, j.first_seen_at) >= ?");
      filterParams.add(Timestamp.from(since));
    }
    if (openOnly) {
      where.append(" AND j.closed_at IS NULL");
    }

    String scoreExpr = hasInclude
        ? "ts_rank(j.search_vector, " + tsQueryExpr(includeTerms.size()) + ")"
        : "0.0";

    String sql =
        "SELECT j.id, j.company_name, j.provider, j.company_token, j.title, j.location, j.url, j.posted_at, "
            + scoreExpr + " AS score, "
            + "ARRAY(SELECT t FROM unnest(?) AS t WHERE j.search_vector @@ websearch_to_tsquery('english', t)) AS matched "
            + "FROM jobs j " + where
            + " ORDER BY score DESC, j.posted_at DESC NULLS LAST, j.id"
            + " LIMIT ? OFFSET ?";

    int offset = (page - 1) * pageSize;
    List<JobDto> jobs = jdbc.query(
        con -> {
          PreparedStatement ps = con.prepareStatement(sql);
          int i = 1;
          // Bind order MUST follow the SQL text: score expr terms come before
          // the matched-array param in the SELECT list, then WHERE, then paging.
          if (hasInclude) {
            for (String term : includeTerms) ps.setString(i++, term);
          }
          ps.setArray(i++, textArray(con, includeTerms));
          for (Object p : filterParams) ps.setObject(i++, p);
          ps.setInt(i++, pageSize);
          ps.setInt(i, offset);
          return ps;
        },
        (rs, rowNum) -> mapRow(rs));

    String countSql = "SELECT count(*) FROM jobs j " + where;
    Long total = jdbc.query(
        con -> {
          PreparedStatement ps = con.prepareStatement(countSql);
          int i = 1;
          for (Object p : filterParams) ps.setObject(i++, p);
          return ps;
        },
        rs -> rs.next() ? rs.getLong(1) : 0L);

    long totalCount = total == null ? 0 : total;
    return new SearchResponse(jobs, page, pageSize, totalCount, (long) offset + jobs.size() < totalCount);
  }

  /** ORs N websearch_to_tsquery('english', ?) terms into one tsquery expression. */
  private static String tsQueryExpr(int termCount) {
    StringBuilder sb = new StringBuilder("(");
    for (int i = 0; i < termCount; i++) {
      if (i > 0) sb.append(" || ");
      sb.append("websearch_to_tsquery('english', ?)");
    }
    return sb.append(")").toString();
  }

  private static Array textArray(Connection con, List<String> terms) throws SQLException {
    return con.createArrayOf("text", terms.toArray(new String[0]));
  }

  private static JobDto mapRow(ResultSet rs) throws SQLException {
    Array matchedArray = rs.getArray("matched");
    List<String> matched = matchedArray == null
        ? List.of()
        : Arrays.asList((String[]) matchedArray.getArray());
    Timestamp postedAt = rs.getTimestamp("posted_at");
    return new JobDto(
        rs.getLong("id"),
        rs.getString("company_name"),
        rs.getString("provider").toLowerCase(),
        rs.getString("company_token"),
        rs.getString("title"),
        rs.getString("location"),
        rs.getString("url"),
        postedAt == null ? null : postedAt.toInstant(),
        rs.getDouble("score"),
        matched);
  }

  private static List<String> clean(List<String> terms) {
    if (terms == null) return List.of();
    return terms.stream().map(String::trim).filter(s -> !s.isEmpty()).toList();
  }
}
