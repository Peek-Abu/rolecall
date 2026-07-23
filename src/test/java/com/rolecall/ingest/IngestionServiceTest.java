package com.rolecall.ingest;

import static org.assertj.core.api.Assertions.assertThat;

import com.rolecall.AbstractPostgresTest;
import com.rolecall.config.RolecallProperties;
import com.rolecall.job.JobUpsertService;
import com.rolecall.pool.BoardPool;
import com.rolecall.pool.BoardPoolRepository;
import com.rolecall.pool.BoardStatus;
import com.rolecall.pool.Provider;
import com.rolecall.provider.ProviderAdapters;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

@SpringBootTest
class IngestionServiceTest extends AbstractPostgresTest {

  @Autowired ProviderAdapters adapters;
  @Autowired JobUpsertService upserts;
  @Autowired BoardPoolRepository boards;
  @Autowired RolecallProperties properties;
  @Autowired JdbcTemplate jdbc;

  static final String GH_BODY =
      """
      {"jobs":[{"id":1,"title":"Engineer","absolute_url":"https://x/1",
                "location":{"name":"Remote"},"content":"React"}]}
      """;

  /** Scripted fetcher: url -> result. */
  static BoardFetcher fetcherReturning(Map<String, FetchResult> byUrl) {
    return (url, etag, lastModified) ->
        byUrl.getOrDefault(url, new FetchResult.Failure(404, "unscripted " + url));
  }

  @BeforeEach
  void clean() {
    jdbc.update("DELETE FROM jobs");
    jdbc.update("DELETE FROM board_pool");
  }

  private IngestionService service(BoardFetcher fetcher) {
    return new IngestionService(fetcher, adapters, upserts, boards, properties);
  }

  @Test
  void sweepParsesOkSkipsNotModifiedAndIsolatesFailures() {
    BoardPool okBoard = boards.save(new BoardPool(Provider.GREENHOUSE, "good", "Good"));
    BoardPool skippedBoard = boards.save(new BoardPool(Provider.GREENHOUSE, "same", "Same"));
    BoardPool deadBoard = boards.save(new BoardPool(Provider.GREENHOUSE, "gone", "Gone"));

    String goodUrl = adapters.forProvider(Provider.GREENHOUSE).apiUrl("good");
    String sameUrl = adapters.forProvider(Provider.GREENHOUSE).apiUrl("same");
    String goneUrl = adapters.forProvider(Provider.GREENHOUSE).apiUrl("gone");

    IngestionService service = service(fetcherReturning(Map.of(
        goodUrl, new FetchResult.Ok(GH_BODY, "\"e1\"", null),
        sameUrl, new FetchResult.NotModified(),
        goneUrl, new FetchResult.Failure(404, "HTTP 404"))));

    IngestionService.SweepSummary summary = service.sweep();

    assertThat(summary.boards()).isEqualTo(3);
    assertThat(summary.parsed()).isEqualTo(1);
    assertThat(summary.skipped()).isEqualTo(1);
    assertThat(summary.failed()).isEqualTo(1);
    assertThat(summary.newJobs()).isEqualTo(1);

    assertThat(boards.findById(okBoard.getId()).orElseThrow().getEtag()).isEqualTo("\"e1\"");
    assertThat(boards.findById(skippedBoard.getId()).orElseThrow().getLastParsedAt()).isNull();
    assertThat(boards.findById(deadBoard.getId()).orElseThrow().getStatus())
        .isEqualTo(BoardStatus.ERROR);
  }

  @Test
  void unchangedBodyHashIsSkippedWithoutParsing() {
    BoardPool board = boards.save(new BoardPool(Provider.GREENHOUSE, "acme", "Acme"));
    String url = adapters.forProvider(Provider.GREENHOUSE).apiUrl("acme");
    BoardFetcher fetcher = fetcherReturning(Map.of(url, new FetchResult.Ok(GH_BODY, null, null)));

    IngestionService service = service(fetcher);
    service.sweep(); // first: parsed, stores hash
    Integer afterFirst = jdbc.queryForObject("SELECT count(*) FROM jobs", Integer.class);

    IngestionService.SweepSummary second = service.sweep(); // same body -> hash skip
    assertThat(second.skipped()).isEqualTo(1);
    assertThat(second.parsed()).isZero();
    Integer afterSecond = jdbc.queryForObject("SELECT count(*) FROM jobs", Integer.class);
    assertThat(afterSecond).isEqualTo(afterFirst);
    // and, per the spec's edge: nothing got expired by the skip
    Integer closed = jdbc.queryForObject(
        "SELECT count(*) FROM jobs WHERE closed_at IS NOT NULL", Integer.class);
    assertThat(closed).isZero();
  }

  @Test
  void deadBoardsAreExcludedFromSweep() {
    BoardPool dead = boards.save(new BoardPool(Provider.GREENHOUSE, "dead", "Dead"));
    dead.setStatus(BoardStatus.DEAD);
    boards.save(dead);
    IngestionService service = service(fetcherReturning(Map.of()));
    assertThat(service.sweep().boards()).isZero();
  }
}
