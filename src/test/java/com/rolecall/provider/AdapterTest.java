package com.rolecall.provider;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.rolecall.pool.Provider;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class AdapterTest {

  static final String GREENHOUSE_JSON =
      """
      {"jobs":[
        {"id":4011822008,"title":"Software Engineer, Product",
         "updated_at":"2026-07-18T11:30:00-04:00",
         "location":{"name":"Remote - US"},
         "absolute_url":"https://boards.greenhouse.io/acme/jobs/4011822008",
         "departments":[{"name":"Engineering"}],
         "content":"&lt;p&gt;Build our &lt;strong&gt;frontend&lt;/strong&gt; in React.&lt;/p&gt;"},
        {"id":4011899001,"title":null,
         "absolute_url":"https://boards.greenhouse.io/acme/jobs/4011899001"}
      ],"meta":{"total":2}}
      """;

  static final String LEVER_JSON =
      """
      [{"id":"a1b2","text":"Frontend Engineer",
        "hostedUrl":"https://jobs.lever.co/acme/a1b2",
        "createdAt":1752710400000,
        "categories":{"location":"Remote","team":"Web","department":"Engineering"},
        "descriptionPlain":"Build delightful web interfaces with TypeScript."}]
      """;

  static final String ASHBY_JSON =
      """
      {"apiVersion":"1","jobs":[
        {"id":"f0e1","title":"Full Stack Engineer","location":"San Francisco",
         "jobUrl":"https://jobs.ashbyhq.com/acme/f0e1",
         "publishedAt":"2026-07-15T00:00:00+00:00",
         "department":"Product","team":"Engineering",
         "descriptionPlain":"Own features end to end."}]}
      """;

  final GreenhouseAdapter greenhouse = new GreenhouseAdapter();
  final LeverAdapter lever = new LeverAdapter();
  final AshbyAdapter ashby = new AshbyAdapter();

  @Test
  void apiUrls() {
    assertThat(greenhouse.apiUrl("acme"))
        .isEqualTo("https://boards-api.greenhouse.io/v1/boards/acme/jobs?content=true");
    assertThat(lever.apiUrl("acme"))
        .isEqualTo("https://api.lever.co/v0/postings/acme?mode=json");
    assertThat(ashby.apiUrl("acme"))
        .isEqualTo("https://api.ashbyhq.com/posting-api/job-board/acme");
  }

  @Test
  void greenhouseParsesAndDropsInvalid() {
    List<NormalizedPosting> postings = greenhouse.parse(GREENHOUSE_JSON);
    assertThat(postings).hasSize(1); // second job has null title -> dropped
    NormalizedPosting p = postings.get(0);
    assertThat(p.externalId()).isEqualTo("4011822008");
    assertThat(p.title()).isEqualTo("Software Engineer, Product");
    assertThat(p.location()).isEqualTo("Remote - US");
    assertThat(p.postedAt()).isEqualTo(Instant.parse("2026-07-18T15:30:00Z"));
    assertThat(p.department()).isEqualTo("Engineering");
    assertThat(p.description()).contains("frontend").doesNotContain("&lt;").doesNotContain("<strong>");
  }

  @Test
  void leverParses() {
    NormalizedPosting p = lever.parse(LEVER_JSON).get(0);
    assertThat(p.externalId()).isEqualTo("a1b2");
    assertThat(p.title()).isEqualTo("Frontend Engineer");
    assertThat(p.location()).isEqualTo("Remote");
    assertThat(p.postedAt()).isEqualTo(Instant.ofEpochMilli(1752710400000L));
    assertThat(p.team()).isEqualTo("Web");
    assertThat(p.department()).isEqualTo("Engineering");
    assertThat(p.description()).contains("TypeScript");
  }

  @Test
  void ashbyParses() {
    NormalizedPosting p = ashby.parse(ASHBY_JSON).get(0);
    assertThat(p.externalId()).isEqualTo("f0e1");
    assertThat(p.title()).isEqualTo("Full Stack Engineer");
    assertThat(p.postedAt()).isEqualTo(Instant.parse("2026-07-15T00:00:00Z"));
    assertThat(p.description()).contains("end to end");
  }

  @Test
  void unrecognizedShapesThrow() {
    assertThatThrownBy(() -> greenhouse.parse("{\"nope\":true}"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> lever.parse("{\"nope\":true}"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> ashby.parse("{\"nope\":true}"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void descriptionIsCappedAt20k() {
    String longContent = "x".repeat(30000);
    String json =
        """
        {"jobs":[{"id":1,"title":"T","absolute_url":"https://u","content":"%s"}]}
        """.formatted(longContent);
    NormalizedPosting p = greenhouse.parse(json).get(0);
    assertThat(p.description()).hasSizeLessThanOrEqualTo(20000);
  }

  @Test
  void leverSingleFieldDescriptionIsCapped() {
    String longText = "y".repeat(30000);
    String json =
        """
        [{"id":"L1","text":"T","hostedUrl":"https://u",
          "descriptionPlain":"%s"}]
        """.formatted(longText);
    NormalizedPosting p = lever.parse(json).get(0);
    assertThat(p.description()).hasSizeLessThanOrEqualTo(20000);
  }

  @Test
  void leverDescriptionIsHtmlStripped() {
    String json =
        """
        [{"id":"L1","text":"T","hostedUrl":"https://u",
          "descriptionPlain":"Great &lt;b&gt;perks&lt;/b&gt; here"}]
        """;
    NormalizedPosting p = lever.parse(json).get(0);
    assertThat(p.description()).contains("perks").doesNotContain("&lt;").doesNotContain("<b>");
  }

  @Test
  void providerLookup() {
    ProviderAdapters adapters =
        new ProviderAdapters(List.of(greenhouse, lever, ashby));
    assertThat(adapters.forProvider(Provider.LEVER)).isSameAs(lever);
  }
}
