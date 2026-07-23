package com.rolecall.job;

import static org.assertj.core.api.Assertions.assertThat;

import com.rolecall.AbstractPostgresTest;
import com.rolecall.pool.BoardPool;
import com.rolecall.pool.BoardPoolRepository;
import com.rolecall.pool.BoardStatus;
import com.rolecall.pool.Provider;
import com.rolecall.provider.NormalizedPosting;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

@SpringBootTest
class JobUpsertServiceTest extends AbstractPostgresTest {

  @Autowired JobUpsertService service;
  @Autowired BoardPoolRepository boards;
  @Autowired JdbcTemplate jdbc;

  BoardPool board;

  static NormalizedPosting posting(String id, String title) {
    return new NormalizedPosting(
        id, title, "Remote", "https://x.example/" + id,
        Instant.parse("2026-07-18T00:00:00Z"), "React and TypeScript.", "Engineering", null);
  }

  @BeforeEach
  void setUp() {
    jdbc.update("DELETE FROM jobs");
    jdbc.update("DELETE FROM board_pool");
    board = boards.save(new BoardPool(Provider.GREENHOUSE, "acme", "Acme"));
  }

  @Test
  void insertsNewAndDedupesOnSecondParse() {
    int first = service.applyParsedBoard(board, List.of(posting("1", "A"), posting("2", "B")), "\"e1\"", null, "h1");
    assertThat(first).isEqualTo(2);
    int second = service.applyParsedBoard(board, List.of(posting("1", "A"), posting("3", "C")), "\"e2\"", null, "h2");
    assertThat(second).isEqualTo(1);
    Integer total = jdbc.queryForObject("SELECT count(*) FROM jobs", Integer.class);
    assertThat(total).isEqualTo(3);
  }

  @Test
  void expiresJobsMissingFromAParsedRunAndReopensOnReturn() {
    service.applyParsedBoard(board, List.of(posting("1", "A"), posting("2", "B")), null, null, "h1");
    // second parse: job 2 vanished
    service.applyParsedBoard(board, List.of(posting("1", "A")), null, null, "h2");
    assertThat(closedAt("2")).isNotNull();
    assertThat(closedAt("1")).isNull();
    // third parse: job 2 came back -> reopened
    service.applyParsedBoard(board, List.of(posting("1", "A"), posting("2", "B")), null, null, "h3");
    assertThat(closedAt("2")).isNull();
  }

  @Test
  void skippedBoardNeverExpires_theConditionalRequestRegression() {
    service.applyParsedBoard(board, List.of(posting("1", "A"), posting("2", "B")), "\"e1\"", null, "h1");
    // Board unchanged next sweep: 304 -> recordSkip. Jobs must remain open.
    service.recordSkip(board);
    assertThat(closedAt("1")).isNull();
    assertThat(closedAt("2")).isNull();
    BoardPool reloaded = boards.findById(board.getId()).orElseThrow();
    assertThat(reloaded.getLastFetchedAt()).isNotNull();
    // last_parsed_at unchanged by the skip: still the parse time, not the skip time
    assertThat(reloaded.getLastParsedAt()).isBefore(reloaded.getLastFetchedAt());
  }

  @Test
  void boardBookkeepingOnParse() {
    service.applyParsedBoard(board, List.of(posting("1", "A")), "\"e9\"", "Mon, 20 Jul 2026 00:00:00 GMT", "hash9");
    BoardPool reloaded = boards.findById(board.getId()).orElseThrow();
    assertThat(reloaded.getEtag()).isEqualTo("\"e9\"");
    assertThat(reloaded.getLastModified()).isEqualTo("Mon, 20 Jul 2026 00:00:00 GMT");
    assertThat(reloaded.getContentHash()).isEqualTo("hash9");
    assertThat(reloaded.getStatus()).isEqualTo(BoardStatus.OK);
    assertThat(reloaded.getConsecutiveFailures()).isZero();
    assertThat(reloaded.getLastParsedAt()).isNotNull();
  }

  @Test
  void failuresEscalateToDead() {
    for (int i = 0; i < 5; i++) {
      service.recordFailure(board, "HTTP 404");
    }
    BoardPool reloaded = boards.findById(board.getId()).orElseThrow();
    assertThat(reloaded.getStatus()).isEqualTo(BoardStatus.DEAD);
    assertThat(reloaded.getConsecutiveFailures()).isEqualTo(5);
  }

  private Instant closedAt(String externalId) {
    return jdbc.queryForObject(
        "SELECT closed_at FROM jobs WHERE external_id = ?",
        (rs, i) -> rs.getTimestamp(1) == null ? null : rs.getTimestamp(1).toInstant(),
        externalId);
  }
}
