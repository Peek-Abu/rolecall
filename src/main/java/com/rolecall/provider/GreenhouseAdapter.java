package com.rolecall.provider;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rolecall.pool.Provider;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

@Component
public class GreenhouseAdapter implements ProviderAdapter {
  private final ObjectMapper mapper = new ObjectMapper();

  @Override
  public Provider provider() {
    return Provider.GREENHOUSE;
  }

  @Override
  public String apiUrl(String token) {
    return "https://boards-api.greenhouse.io/v1/boards/"
        + URLEncoder.encode(token, StandardCharsets.UTF_8)
        + "/jobs?content=true";
  }

  @Override
  public List<NormalizedPosting> parse(String json) {
    JsonNode root = read(mapper, json);
    JsonNode jobs = root.path("jobs");
    if (!jobs.isArray()) throw new IllegalArgumentException("Unrecognized Greenhouse response");
    List<NormalizedPosting> out = new ArrayList<>();
    for (JsonNode job : jobs) {
      String departments = joinNames(job.path("departments"));
      NormalizedPosting p = new NormalizedPosting(
          job.path("id").isMissingNode() || job.path("id").isNull() ? null : job.path("id").asText(),
          textOrNull(job, "title"),
          job.path("location").path("name").isTextual() ? job.path("location").path("name").asText() : null,
          textOrNull(job, "absolute_url"),
          parseOffsetDate(textOrNull(job, "updated_at")),
          HtmlText.toPlainText(textOrNull(job, "content")),
          departments.isBlank() ? null : departments,
          null);
      if (p.isValid()) out.add(p);
    }
    return out;
  }

  static JsonNode read(ObjectMapper mapper, String json) {
    try {
      return mapper.readTree(json);
    } catch (Exception e) {
      throw new IllegalArgumentException("Invalid JSON", e);
    }
  }

  static String textOrNull(JsonNode node, String field) {
    JsonNode v = node.path(field);
    return v.isTextual() ? v.asText() : null;
  }

  static Instant parseOffsetDate(String value) {
    if (value == null) return null;
    try {
      return OffsetDateTime.parse(value).toInstant();
    } catch (Exception e) {
      return null;
    }
  }

  private static String joinNames(JsonNode array) {
    if (!array.isArray()) return "";
    StringBuilder sb = new StringBuilder();
    for (JsonNode n : array) {
      String name = textOrNull(n, "name");
      if (name != null) {
        if (!sb.isEmpty()) sb.append(' ');
        sb.append(name);
      }
    }
    return sb.toString();
  }
}
