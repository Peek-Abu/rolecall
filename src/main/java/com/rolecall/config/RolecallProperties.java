package com.rolecall.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "rolecall")
public record RolecallProperties(
    String apiKey, String adminAllowedCidrs, Seed seed, Ingest ingest) {

  public record Seed(boolean enabled) {}

  public record Ingest(
      String cron,
      int perHostConcurrency,
      double requestsPerSecond,
      int failureThreshold,
      int httpTimeoutSeconds) {}
}
