package com.rolecall.pool;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

@Entity
@Table(name = "board_pool")
public class BoardPool {
  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false)
  private Provider provider;

  @Column(nullable = false)
  private String token;

  @Column(name = "company_name", nullable = false)
  private String companyName;

  @Column(nullable = false)
  private boolean active = true;

  private String etag;

  @Column(name = "last_modified")
  private String lastModified;

  @Column(name = "content_hash")
  private String contentHash;

  @Column(name = "last_fetched_at")
  private Instant lastFetchedAt;

  @Column(name = "last_parsed_at")
  private Instant lastParsedAt;

  @Column(name = "last_success_at")
  private Instant lastSuccessAt;

  @Column(name = "consecutive_failures", nullable = false)
  private int consecutiveFailures = 0;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false)
  private BoardStatus status = BoardStatus.OK;

  protected BoardPool() {}

  public BoardPool(Provider provider, String token, String companyName) {
    this.provider = provider;
    this.token = token;
    this.companyName = companyName;
  }

  public Long getId() { return id; }
  public Provider getProvider() { return provider; }
  public String getToken() { return token; }
  public String getCompanyName() { return companyName; }
  public boolean isActive() { return active; }
  public void setActive(boolean active) { this.active = active; }
  public String getEtag() { return etag; }
  public void setEtag(String etag) { this.etag = etag; }
  public String getLastModified() { return lastModified; }
  public void setLastModified(String lastModified) { this.lastModified = lastModified; }
  public String getContentHash() { return contentHash; }
  public void setContentHash(String contentHash) { this.contentHash = contentHash; }
  public Instant getLastFetchedAt() { return lastFetchedAt; }
  public void setLastFetchedAt(Instant t) { this.lastFetchedAt = t; }
  public Instant getLastParsedAt() { return lastParsedAt; }
  public void setLastParsedAt(Instant t) { this.lastParsedAt = t; }
  public Instant getLastSuccessAt() { return lastSuccessAt; }
  public void setLastSuccessAt(Instant t) { this.lastSuccessAt = t; }
  public int getConsecutiveFailures() { return consecutiveFailures; }
  public void setConsecutiveFailures(int n) { this.consecutiveFailures = n; }
  public BoardStatus getStatus() { return status; }
  public void setStatus(BoardStatus status) { this.status = status; }
}
