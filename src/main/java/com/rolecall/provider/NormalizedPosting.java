package com.rolecall.provider;

import java.time.Instant;

public record NormalizedPosting(
    String externalId,
    String title,
    String location,
    String url,
    Instant postedAt,
    String description,
    String department,
    String team) {

  public boolean isValid() {
    return externalId != null && !externalId.isBlank()
        && title != null && !title.isBlank()
        && url != null && !url.isBlank();
  }
}
