package com.rolecall.pool;

import com.rolecall.ingest.IngestionService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/v1/admin")
public class AdminController {

  private static final Logger log = LoggerFactory.getLogger(AdminController.class);

  public record AddBoardRequest(
      @NotNull Provider provider, @NotBlank String token, @NotBlank String companyName) {}

  private final BoardPoolRepository boards;
  private final IngestionService ingestion;
  private final StatsService stats;

  public AdminController(
      BoardPoolRepository boards, IngestionService ingestion, StatsService stats) {
    this.boards = boards;
    this.ingestion = ingestion;
    this.stats = stats;
  }

  @GetMapping("/stats")
  public StatsService.Stats stats() {
    return stats.getStats();
  }

  @PostMapping("/boards")
  public ResponseEntity<Map<String, Object>> addBoard(@Valid @RequestBody AddBoardRequest request) {
    Optional<BoardPool> existing =
        boards.findByProviderAndToken(request.provider(), request.token());
    if (existing.isPresent()) {
      BoardPool board = existing.get();
      board.setActive(true);
      if (board.getStatus() == BoardStatus.DEAD) {
        board.setStatus(BoardStatus.OK);
        board.setConsecutiveFailures(0);
      }
      boards.save(board);
      return ResponseEntity.ok(Map.of("id", board.getId(), "existing", true));
    }
    try {
      BoardPool saved =
          boards.save(new BoardPool(request.provider(), request.token(), request.companyName()));
      return ResponseEntity.status(HttpStatus.CREATED)
          .body(Map.of("id", saved.getId(), "existing", false));
    } catch (DataIntegrityViolationException e) {
      BoardPool existingNow =
          boards.findByProviderAndToken(request.provider(), request.token()).orElseThrow();
      return ResponseEntity.ok(Map.of("id", existingNow.getId(), "existing", true));
    }
  }

  @DeleteMapping("/boards/{id}")
  public ResponseEntity<Void> deactivateBoard(@PathVariable long id) {
    return boards.findById(id)
        .map(board -> {
          board.setActive(false);
          boards.save(board);
          return ResponseEntity.noContent().<Void>build();
        })
        .orElse(ResponseEntity.notFound().build());
  }

  @PostMapping("/ingest")
  public ResponseEntity<Map<String, String>> triggerIngest() {
    CompletableFuture.runAsync(ingestion::sweep)
        .exceptionally(ex -> {
          log.error("triggered ingest failed", ex);
          return null;
        });
    return ResponseEntity.accepted().body(Map.of("status", "started"));
  }
}
