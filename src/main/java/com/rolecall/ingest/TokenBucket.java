package com.rolecall.ingest;

/** Simple blocking token bucket: capacity burst, steady refill per second. */
public final class TokenBucket {
  private final double capacity;
  private final double refillPerSecond;
  private double tokens;
  private long lastRefillNanos;

  public TokenBucket(double capacity, double refillPerSecond) {
    this.capacity = capacity;
    this.refillPerSecond = refillPerSecond;
    this.tokens = capacity;
    this.lastRefillNanos = System.nanoTime();
  }

  public synchronized void acquire() throws InterruptedException {
    while (true) {
      refill();
      if (tokens >= 1.0) {
        tokens -= 1.0;
        return;
      }
      double deficit = 1.0 - tokens;
      long sleepMs = (long) Math.ceil(deficit / refillPerSecond * 1000.0);
      wait(Math.max(sleepMs, 5));
    }
  }

  private void refill() {
    long now = System.nanoTime();
    double elapsedSeconds = (now - lastRefillNanos) / 1_000_000_000.0;
    tokens = Math.min(capacity, tokens + elapsedSeconds * refillPerSecond);
    lastRefillNanos = now;
  }
}
