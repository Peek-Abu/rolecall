package com.rolecall.provider;

import com.rolecall.pool.Provider;
import java.util.List;

public interface ProviderAdapter {
  Provider provider();

  String apiUrl(String token);

  /**
   * Parse a board API response into normalized postings. Throws
   * IllegalArgumentException when the top-level shape is unrecognized;
   * silently drops individual entries missing externalId/title/url.
   */
  List<NormalizedPosting> parse(String json);
}
