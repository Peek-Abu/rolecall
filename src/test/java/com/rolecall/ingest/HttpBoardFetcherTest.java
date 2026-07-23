package com.rolecall.ingest;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class HttpBoardFetcherTest {

  HttpServer server;
  String base;
  final HttpBoardFetcher fetcher = new HttpBoardFetcher(5);

  @BeforeEach
  void start() throws Exception {
    server = HttpServer.create(new InetSocketAddress(0), 0);
    server.start();
    base = "http://localhost:" + server.getAddress().getPort();
  }

  @AfterEach
  void stop() {
    server.stop(0);
  }

  private void respond(com.sun.net.httpserver.HttpExchange ex, int status, String body)
      throws java.io.IOException {
    byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
    ex.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
    if (bytes.length > 0) {
      try (OutputStream os = ex.getResponseBody()) {
        os.write(bytes);
      }
    }
  }

  @Test
  void okCapturesBodyAndCachingHeaders() {
    server.createContext("/jobs", ex -> {
      ex.getResponseHeaders().add("ETag", "\"v1\"");
      ex.getResponseHeaders().add("Last-Modified", "Wed, 22 Jul 2026 10:00:00 GMT");
      respond(ex, 200, "{\"jobs\":[]}");
    });
    FetchResult result = fetcher.fetch(base + "/jobs", null, null);
    assertThat(result).isInstanceOf(FetchResult.Ok.class);
    FetchResult.Ok ok = (FetchResult.Ok) result;
    assertThat(ok.body()).isEqualTo("{\"jobs\":[]}");
    assertThat(ok.etag()).isEqualTo("\"v1\"");
    assertThat(ok.lastModified()).isEqualTo("Wed, 22 Jul 2026 10:00:00 GMT");
  }

  @Test
  void sendsConditionalHeadersAndHandles304() {
    server.createContext("/jobs", ex -> {
      String inm = ex.getRequestHeaders().getFirst("If-None-Match");
      if ("\"v1\"".equals(inm)) {
        respond(ex, 304, "");
      } else {
        respond(ex, 200, "{}");
      }
    });
    FetchResult result = fetcher.fetch(base + "/jobs", "\"v1\"", null);
    assertThat(result).isInstanceOf(FetchResult.NotModified.class);
  }

  @Test
  void retriesOn500ThenSucceeds() {
    AtomicInteger calls = new AtomicInteger();
    server.createContext("/flaky", ex -> {
      if (calls.incrementAndGet() < 3) {
        respond(ex, 500, "boom");
      } else {
        respond(ex, 200, "ok");
      }
    });
    FetchResult result = fetcher.fetch(base + "/flaky", null, null);
    assertThat(result).isInstanceOf(FetchResult.Ok.class);
    assertThat(calls.get()).isEqualTo(3);
  }

  @Test
  void immediateFailureOn404() {
    AtomicInteger calls = new AtomicInteger();
    server.createContext("/gone", ex -> {
      calls.incrementAndGet();
      respond(ex, 404, "nope");
    });
    FetchResult result = fetcher.fetch(base + "/gone", null, null);
    assertThat(result).isInstanceOf(FetchResult.Failure.class);
    assertThat(((FetchResult.Failure) result).status()).isEqualTo(404);
    assertThat(calls.get()).isEqualTo(1); // no retry on plain 4xx
  }
}
