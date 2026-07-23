package com.rolecall.ingest;

public sealed interface FetchResult {
  record Ok(String body, String etag, String lastModified) implements FetchResult {}

  record NotModified() implements FetchResult {}

  record Failure(int status, String message) implements FetchResult {}
}
