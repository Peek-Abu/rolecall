package com.rolecall.ingest;

/** Seam between ingestion orchestration and real HTTP; stubbed in tests. */
public interface BoardFetcher {
  FetchResult fetch(String url, String etag, String lastModified);
}
