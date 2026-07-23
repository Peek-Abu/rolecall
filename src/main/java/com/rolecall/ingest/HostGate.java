package com.rolecall.ingest;

import java.util.concurrent.Callable;
import java.util.concurrent.Semaphore;

/** Per-host politeness: bounded concurrency + rate limit. */
public final class HostGate {
  private final Semaphore semaphore;
  private final TokenBucket bucket;

  public HostGate(int maxConcurrent, double requestsPerSecond) {
    this.semaphore = new Semaphore(maxConcurrent);
    this.bucket = new TokenBucket(Math.max(1, requestsPerSecond), requestsPerSecond);
  }

  public <T> T call(Callable<T> task) throws Exception {
    semaphore.acquire();
    try {
      bucket.acquire();
      return task.call();
    } finally {
      semaphore.release();
    }
  }
}
