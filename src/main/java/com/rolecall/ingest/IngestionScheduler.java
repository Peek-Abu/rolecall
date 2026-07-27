package com.rolecall.ingest;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class IngestionScheduler {
  private final IngestionService ingestion;

  public IngestionScheduler(IngestionService ingestion) {
    this.ingestion = ingestion;
  }

  @Scheduled(cron = "${rolecall.ingest.cron}")
  public void scheduledSweep() {
    ingestion.sweep();
  }
}
