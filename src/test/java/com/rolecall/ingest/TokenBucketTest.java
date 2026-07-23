package com.rolecall.ingest;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class TokenBucketTest {

  @Test
  void immediateAcquiresUpToCapacity() throws Exception {
    TokenBucket bucket = new TokenBucket(3, 1000);
    long start = System.nanoTime();
    bucket.acquire();
    bucket.acquire();
    bucket.acquire();
    long elapsedMs = (System.nanoTime() - start) / 1_000_000;
    assertThat(elapsedMs).isLessThan(200);
  }

  @Test
  void throttlesWhenEmpty() throws Exception {
    TokenBucket bucket = new TokenBucket(1, 10); // 1 capacity, 10 tokens/sec
    bucket.acquire(); // drains it
    long start = System.nanoTime();
    bucket.acquire(); // must wait ~100ms for a refill
    long elapsedMs = (System.nanoTime() - start) / 1_000_000;
    assertThat(elapsedMs).isGreaterThanOrEqualTo(50);
  }
}
