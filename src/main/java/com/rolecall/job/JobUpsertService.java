package com.rolecall.job;

import com.rolecall.config.RolecallProperties;
import com.rolecall.pool.BoardPool;
import com.rolecall.pool.BoardPoolRepository;
import com.rolecall.pool.BoardStatus;
import com.rolecall.provider.NormalizedPosting;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class JobUpsertService {

  private static final String UPSERT_SQL =
      """
      INSERT INTO jobs (provider, company_token, external_id, company_name, title,
                        location, url, description, department, team, posted_at,
                        first_seen_at, last_seen_at, closed_at)
      VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, now(), now(), NULL)
      ON CONFLICT (provider, company_token, external_id) DO UPDATE SET
        company_name = EXCLUDED.company_name,
        title        = EXCLUDED.title,
        location     = EXCLUDED.location,
        url          = EXCLUDED.url,
        description  = EXCLUDED.description,
        department   = EXCLUDED.department,
        team         = EXCLUDED.team,
        posted_at    = EXCLUDED.posted_at,
        last_seen_at = now(),
        closed_at    = NULL
      RETURNING (xmax = 0) AS inserted
      """;

  private final JdbcTemplate jdbc;
  private final BoardPoolRepository boards;
  private final int failureThreshold;

  public JobUpsertService(
      JdbcTemplate jdbc, BoardPoolRepository boards, RolecallProperties properties) {
    this.jdbc = jdbc;
    this.boards = boards;
    this.failureThreshold = properties.ingest().failureThreshold();
  }

  /** Upsert a parsed board's postings, expire its vanished jobs, update bookkeeping. */
  @Transactional
  public int applyParsedBoard(
      BoardPool board,
      List<NormalizedPosting> postings,
      String newEtag,
      String newLastModified,
      String newContentHash) {
    int inserted = 0;
    for (NormalizedPosting p : postings) {
      Boolean wasInsert = jdbc.queryForObject(
          UPSERT_SQL,
          Boolean.class,
          board.getProvider().name(),
          board.getToken(),
          p.externalId(),
          board.getCompanyName(),
          p.title(),
          p.location(),
          p.url(),
          p.description(),
          p.department(),
          p.team(),
          p.postedAt() == null ? null : Timestamp.from(p.postedAt()));
      if (Boolean.TRUE.equals(wasInsert)) inserted++;
    }

    // now() is constant within this transaction: rows touched above have
    // last_seen_at = now(); anything older left the board -> close it.
    jdbc.update(
        """
        UPDATE jobs SET closed_at = now()
        WHERE provider = ? AND company_token = ? AND closed_at IS NULL AND last_seen_at < now()
        """,
        board.getProvider().name(),
        board.getToken());

    Instant now = Instant.now();
    board.setLastFetchedAt(now);
    board.setLastParsedAt(now);
    board.setLastSuccessAt(now);
    board.setEtag(newEtag);
    board.setLastModified(newLastModified);
    board.setContentHash(newContentHash);
    board.setConsecutiveFailures(0);
    board.setStatus(BoardStatus.OK);
    boards.save(board);
    return inserted;
  }

  /** 304 / unchanged-hash path: cheap bookkeeping, and crucially NO expiry. */
  @Transactional
  public void recordSkip(BoardPool board) {
    Instant now = Instant.now();
    board.setLastFetchedAt(now);
    board.setLastSuccessAt(now);
    board.setConsecutiveFailures(0);
    board.setStatus(BoardStatus.OK);
    boards.save(board);
  }

  @Transactional
  public void recordFailure(BoardPool board, String message) {
    int failures = board.getConsecutiveFailures() + 1;
    board.setConsecutiveFailures(failures);
    board.setLastFetchedAt(Instant.now());
    board.setStatus(failures >= failureThreshold ? BoardStatus.DEAD : BoardStatus.ERROR);
    boards.save(board);
  }
}
