package com.rolecall.ingest;

import com.rolecall.config.RolecallProperties;
import com.rolecall.job.JobUpsertService;
import com.rolecall.pool.BoardPool;
import com.rolecall.pool.BoardPoolRepository;
import com.rolecall.pool.BoardStatus;
import com.rolecall.pool.Provider;
import com.rolecall.provider.NormalizedPosting;
import com.rolecall.provider.ProviderAdapter;
import com.rolecall.provider.ProviderAdapters;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.EnumMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class IngestionService {
  private static final Logger log = LoggerFactory.getLogger(IngestionService.class);

  public record SweepSummary(int boards, int parsed, int skipped, int failed, int newJobs) {}

  private final BoardFetcher fetcher;
  private final ProviderAdapters adapters;
  private final JobUpsertService upserts;
  private final BoardPoolRepository boards;
  private final Map<Provider, HostGate> gates = new EnumMap<>(Provider.class);
  private final AtomicBoolean sweeping = new AtomicBoolean(false);

  public IngestionService(
      BoardFetcher fetcher,
      ProviderAdapters adapters,
      JobUpsertService upserts,
      BoardPoolRepository boards,
      RolecallProperties properties) {
    this.fetcher = fetcher;
    this.adapters = adapters;
    this.upserts = upserts;
    this.boards = boards;
    for (Provider provider : Provider.values()) {
      gates.put(provider, new HostGate(
          properties.ingest().perHostConcurrency(),
          properties.ingest().requestsPerSecond()));
    }
  }

  public SweepSummary sweep() {
    if (!sweeping.compareAndSet(false, true)) {
      log.warn("sweep already in progress, skipping");
      return new SweepSummary(0, 0, 0, 0, 0);
    }
    try {
      List<BoardPool> active = boards.findByActiveTrueAndStatusNot(BoardStatus.DEAD);
      AtomicInteger parsed = new AtomicInteger();
      AtomicInteger skipped = new AtomicInteger();
      AtomicInteger failed = new AtomicInteger();
      AtomicInteger newJobs = new AtomicInteger();

      try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
        List<CompletableFuture<Void>> futures = active.stream()
            .map(board -> CompletableFuture.runAsync(
                () -> processBoard(board, parsed, skipped, failed, newJobs), executor))
            .toList();
        CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new)).join();
      }
      SweepSummary summary = new SweepSummary(
          active.size(), parsed.get(), skipped.get(), failed.get(), newJobs.get());
      log.info("sweep complete: {}", summary);
      return summary;
    } finally {
      sweeping.set(false);
    }
  }

  private void processBoard(
      BoardPool board,
      AtomicInteger parsed,
      AtomicInteger skipped,
      AtomicInteger failed,
      AtomicInteger newJobs) {
    try {
      ProviderAdapter adapter = adapters.forProvider(board.getProvider());
      String url = adapter.apiUrl(board.getToken());

      gates.get(board.getProvider()).call(() -> {
        FetchResult result = fetcher.fetch(url, board.getEtag(), board.getLastModified());
        switch (result) {
          case FetchResult.NotModified ignored -> {
            upserts.recordSkip(board);
            skipped.incrementAndGet();
          }
          case FetchResult.Ok ok -> {
            String hash = sha256(ok.body());
            if (hash.equals(board.getContentHash())) {
              upserts.recordSkip(board);
              skipped.incrementAndGet();
              break;
            }
            List<NormalizedPosting> postings = adapter.parse(ok.body());
            int inserted =
                upserts.applyParsedBoard(board, postings, ok.etag(), ok.lastModified(), hash);
            newJobs.addAndGet(inserted);
            parsed.incrementAndGet();
          }
          case FetchResult.Failure failure -> {
            upserts.recordFailure(board, failure.message());
            failed.incrementAndGet();
          }
        }
        return null;
      });
    } catch (Exception e) {
      log.warn("board {}/{} failed: {}", board.getProvider(), board.getToken(), e.getMessage());
      try {
        upserts.recordFailure(board, e.getMessage());
      } catch (Exception inner) {
        log.error("could not record failure for board {}", board.getId(), inner);
      }
      failed.incrementAndGet();
    }
  }

  static String sha256(String body) {
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      return HexFormat.of().formatHex(digest.digest(body.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }
}
