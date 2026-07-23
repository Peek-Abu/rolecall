package com.rolecall.provider;

import static com.rolecall.provider.GreenhouseAdapter.parseOffsetDate;
import static com.rolecall.provider.GreenhouseAdapter.read;
import static com.rolecall.provider.GreenhouseAdapter.textOrNull;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rolecall.pool.Provider;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

@Component
public class AshbyAdapter implements ProviderAdapter {
  private final ObjectMapper mapper = new ObjectMapper();

  @Override
  public Provider provider() {
    return Provider.ASHBY;
  }

  @Override
  public String apiUrl(String token) {
    return "https://api.ashbyhq.com/posting-api/job-board/"
        + URLEncoder.encode(token, StandardCharsets.UTF_8);
  }

  @Override
  public List<NormalizedPosting> parse(String json) {
    JsonNode root = read(mapper, json);
    JsonNode jobs = root.path("jobs");
    if (!jobs.isArray()) throw new IllegalArgumentException("Unrecognized Ashby response");
    List<NormalizedPosting> out = new ArrayList<>();
    for (JsonNode job : jobs) {
      NormalizedPosting p = new NormalizedPosting(
          textOrNull(job, "id"),
          textOrNull(job, "title"),
          textOrNull(job, "location"),
          textOrNull(job, "jobUrl"),
          parseOffsetDate(textOrNull(job, "publishedAt")),
          HtmlText.toPlainText(textOrNull(job, "descriptionPlain")),
          textOrNull(job, "department"),
          textOrNull(job, "team"));
      if (p.isValid()) out.add(p);
    }
    return out;
  }
}
