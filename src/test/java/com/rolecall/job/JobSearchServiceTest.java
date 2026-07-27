package com.rolecall.job;

import static org.assertj.core.api.Assertions.assertThat;

import com.rolecall.AbstractPostgresTest;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

@SpringBootTest
class JobSearchServiceTest extends AbstractPostgresTest {

  @Autowired JobSearchService search;
  @Autowired JdbcTemplate jdbc;

  void insertJob(String externalId, String title, String location, String description,
      Instant postedAt, boolean closed) {
    jdbc.update(
        """
        INSERT INTO jobs (provider, company_token, external_id, company_name, title,
                          location, url, description, posted_at, closed_at)
        VALUES ('GREENHOUSE','acme',?,'Acme',?,?,?,?,?, CASE WHEN ? THEN now() END)
        """,
        externalId, title, location, "https://x/" + externalId, description,
        postedAt == null ? null : java.sql.Timestamp.from(postedAt), closed);
  }

  @BeforeEach
  void seed() {
    jdbc.update("DELETE FROM jobs");
    Instant now = Instant.now();
    insertJob("1", "Frontend Engineer", "Remote - US",
        "React and TypeScript interfaces.", now.minus(1, ChronoUnit.DAYS), false);
    insertJob("2", "Backend Engineer", "New York, NY",
        "Python services. Some React dashboards.", now.minus(2, ChronoUnit.DAYS), false);
    insertJob("3", "Senior React Engineer", "Remote",
        "React everywhere.", now.minus(3, ChronoUnit.DAYS), false);
    insertJob("4", "Accountant", "Arlington, VA",
        "Ledgers and audits.", now.minus(40, ChronoUnit.DAYS), false);
    insertJob("5", "React Engineer (closed)", "Remote",
        "React.", now.minus(1, ChronoUnit.DAYS), true);
  }

  @Test
  void ranksTitleMatchesAboveDescriptionMatches() {
    SearchResponse r = search.search(List.of("react"), List.of(), List.of(), null, SortOrder.RELEVANCE, true, 1, 25);
    List<String> ids = r.jobs().stream().map(j -> String.valueOf(j.id())).toList();
    // jobs 1,2,3 match "react" (5 is closed); title-weighted job 3 outranks description-only job 2
    assertThat(r.jobs()).hasSize(3);
    assertThat(r.jobs().get(0).title()).isEqualTo("Senior React Engineer");
    assertThat(r.jobs().get(0).score()).isGreaterThan(r.jobs().get(2).score());
    assertThat(r.jobs()).allSatisfy(j -> assertThat(j.matched()).contains("react"));
  }

  @Test
  void stemmingUnifiesWordForms() {
    // "engineering" should match titles containing "Engineer" via the english stemmer
    SearchResponse r =
        search.search(List.of("engineering"), List.of(), List.of(), null, SortOrder.RELEVANCE, true, 1, 25);
    assertThat(r.jobs()).isNotEmpty();
    assertThat(r.jobs().get(0).title()).contains("Engineer");
  }

  @Test
  void excludeIsTitleOnly() {
    SearchResponse r =
        search.search(List.of("react"), List.of("senior"), List.of(), null, SortOrder.RELEVANCE, true, 1, 25);
    assertThat(r.jobs()).extracting(JobDto::title).doesNotContain("Senior React Engineer");
    // job 2 mentions React only in description and has no "senior" in title -> stays
    assertThat(r.jobs()).extracting(JobDto::title).contains("Backend Engineer");
  }

  @Test
  void locationFilterMatchesSubstring() {
    SearchResponse r =
        search.search(List.of("react"), List.of(), List.of("remote"), null, SortOrder.RELEVANCE, true, 1, 25);
    assertThat(r.jobs()).allSatisfy(j -> assertThat(j.location().toLowerCase()).contains("remote"));
  }

  @Test
  void sinceAndOpenOnlyFilters() {
    Instant weekAgo = Instant.now().minus(7, ChronoUnit.DAYS);
    SearchResponse r = search.search(List.of(), List.of(), List.of(), weekAgo, SortOrder.RELEVANCE, true, 1, 25);
    // job 4 is 40 days old, job 5 is closed -> 3 remain
    assertThat(r.total()).isEqualTo(3);

    SearchResponse withClosed = search.search(List.of(), List.of(), List.of(), weekAgo, SortOrder.RELEVANCE, false, 1, 25);
    assertThat(withClosed.total()).isEqualTo(4);
  }

  @Test
  void paginates() {
    SearchResponse page1 = search.search(List.of(), List.of(), List.of(), null, SortOrder.RELEVANCE, true, 1, 2);
    SearchResponse page2 = search.search(List.of(), List.of(), List.of(), null, SortOrder.RELEVANCE, true, 2, 2);
    assertThat(page1.jobs()).hasSize(2);
    assertThat(page1.hasMore()).isTrue();
    assertThat(page2.jobs()).hasSize(2);
    assertThat(page1.jobs().get(0).id()).isNotEqualTo(page2.jobs().get(0).id());
  }

  @Test
  void newestSortOrdersByDateNotRelevance() {
    // Relevance puts the title-weighted "Senior React Engineer" (3 days old) first.
    SearchResponse byRelevance =
        search.search(List.of("react"), List.of(), List.of(), null, SortOrder.RELEVANCE, true, 1, 25);
    assertThat(byRelevance.jobs().get(0).title()).isEqualTo("Senior React Engineer");

    // Newest puts the 1-day-old "Frontend Engineer" first despite a weaker match.
    SearchResponse byNewest =
        search.search(List.of("react"), List.of(), List.of(), null, SortOrder.NEWEST, true, 1, 25);
    assertThat(byNewest.jobs().get(0).title()).isEqualTo("Frontend Engineer");
    assertThat(byNewest.jobs()).hasSameSizeAs(byRelevance.jobs());
    assertThat(byNewest.jobs())
        .extracting(JobDto::postedAt)
        .isSortedAccordingTo(java.util.Comparator.reverseOrder());
  }

  @Test
  void newestSortRanksMissingPostedAtByFirstSeen() {
    // Rows with no posted_at must not sink to the bottom: the ORDER BY coalesces
    // to first_seen_at, which defaults to insertion time (i.e. right now).
    insertJob("6", "React Engineer (undated)", "Remote", "React.", null, false);
    SearchResponse r =
        search.search(List.of("react"), List.of(), List.of(), null, SortOrder.NEWEST, true, 1, 25);
    assertThat(r.jobs().get(0).title()).isEqualTo("React Engineer (undated)");
    assertThat(r.jobs().get(0).postedAt()).isNull();
  }
}
