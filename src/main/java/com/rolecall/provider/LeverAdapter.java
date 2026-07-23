package com.rolecall.provider;

import static com.rolecall.provider.GreenhouseAdapter.read;
import static com.rolecall.provider.GreenhouseAdapter.textOrNull;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rolecall.pool.Provider;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

@Component
public class LeverAdapter implements ProviderAdapter {
  private final ObjectMapper mapper = new ObjectMapper();

  @Override
  public Provider provider() {
    return Provider.LEVER;
  }

  @Override
  public String apiUrl(String token) {
    return "https://api.lever.co/v0/postings/"
        + URLEncoder.encode(token, StandardCharsets.UTF_8)
        + "?mode=json";
  }

  @Override
  public List<NormalizedPosting> parse(String json) {
    JsonNode root = read(mapper, json);
    if (!root.isArray()) throw new IllegalArgumentException("Unrecognized Lever response");
    List<NormalizedPosting> out = new ArrayList<>();
    for (JsonNode job : root) {
      JsonNode cats = job.path("categories");
      String description = joinNonNull(
          textOrNull(job, "descriptionPlain"), textOrNull(job, "additionalPlain"));
      NormalizedPosting p = new NormalizedPosting(
          textOrNull(job, "id"),
          textOrNull(job, "text"),
          textOrNull(cats, "location"),
          textOrNull(job, "hostedUrl"),
          job.path("createdAt").isNumber() ? Instant.ofEpochMilli(job.path("createdAt").asLong()) : null,
          description,
          textOrNull(cats, "department"),
          textOrNull(cats, "team"));
      if (p.isValid()) out.add(p);
    }
    return out;
  }

  private static String joinNonNull(String a, String b) {
    if (a == null) return b;
    if (b == null) return a;
    String joined = a + " " + b;
    return joined.length() > HtmlText.MAX_DESCRIPTION_CHARS
        ? joined.substring(0, HtmlText.MAX_DESCRIPTION_CHARS)
        : joined;
  }
}
