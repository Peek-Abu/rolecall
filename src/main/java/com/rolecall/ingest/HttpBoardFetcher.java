package com.rolecall.ingest;

import com.rolecall.config.RolecallProperties;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

@Component
public class HttpBoardFetcher implements BoardFetcher {
  private static final int MAX_ATTEMPTS = 3;

  private final HttpClient client;
  private final Duration timeout;

  @Autowired
  public HttpBoardFetcher(RolecallProperties properties) {
    this(properties.ingest().httpTimeoutSeconds());
  }

  HttpBoardFetcher(int timeoutSeconds) {
    this.timeout = Duration.ofSeconds(timeoutSeconds);
    this.client = HttpClient.newBuilder()
        .connectTimeout(this.timeout)
        .followRedirects(HttpClient.Redirect.NORMAL)
        .build();
  }

  @Override
  public FetchResult fetch(String url, String etag, String lastModified) {
    for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
      try {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url))
            .timeout(timeout)
            .header("User-Agent", "rolecall/0.1 (job aggregator; polite fetcher)")
            .GET();
        if (etag != null) builder.header("If-None-Match", etag);
        if (lastModified != null) builder.header("If-Modified-Since", lastModified);

        HttpResponse<String> response =
            client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        int status = response.statusCode();

        if (status == 200) {
          return new FetchResult.Ok(
              response.body(),
              response.headers().firstValue("ETag").orElse(null),
              response.headers().firstValue("Last-Modified").orElse(null));
        }
        if (status == 304) return new FetchResult.NotModified();
        if (status == 429 || status >= 500) {
          if (attempt == MAX_ATTEMPTS) return new FetchResult.Failure(status, "HTTP " + status);
          sleepBackoff(attempt, response.headers().firstValue("Retry-After").orElse(null));
          continue;
        }
        return new FetchResult.Failure(status, "HTTP " + status);
      } catch (IOException e) {
        if (attempt == MAX_ATTEMPTS) return new FetchResult.Failure(0, e.getMessage());
        sleepBackoff(attempt, null);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        return new FetchResult.Failure(0, "interrupted");
      }
    }
    return new FetchResult.Failure(0, "unreachable");
  }

  private void sleepBackoff(int attempt, String retryAfterSeconds) {
    long baseMs = 300L * (1L << (attempt - 1)); // 300, 600
    if (retryAfterSeconds != null) {
      try {
        baseMs = Math.max(baseMs, Long.parseLong(retryAfterSeconds.trim()) * 1000L);
      } catch (NumberFormatException ignored) {
        // non-numeric Retry-After (HTTP date) — keep exponential backoff
      }
    }
    long jitter = ThreadLocalRandom.current().nextLong(100);
    try {
      Thread.sleep(baseMs + jitter);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }
}
