package com.rolecall.job;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

class SortOrderTest {

  @Test
  void defaultsToRelevanceWhenAbsent() {
    assertThat(SortOrder.parse(null)).isEqualTo(SortOrder.RELEVANCE);
    assertThat(SortOrder.parse("")).isEqualTo(SortOrder.RELEVANCE);
    assertThat(SortOrder.parse("  ")).isEqualTo(SortOrder.RELEVANCE);
  }

  @Test
  void parsesKnownValuesCaseInsensitively() {
    assertThat(SortOrder.parse("newest")).isEqualTo(SortOrder.NEWEST);
    assertThat(SortOrder.parse("NEWEST")).isEqualTo(SortOrder.NEWEST);
    assertThat(SortOrder.parse(" Relevance ")).isEqualTo(SortOrder.RELEVANCE);
  }

  @Test
  void rejectsUnknownValue() {
    assertThatThrownBy(() -> SortOrder.parse("cheapest"))
        .isInstanceOf(ResponseStatusException.class)
        .hasMessageContaining("invalid 'sort' value");
  }

  @Test
  void clauseNeverCarriesCallerInput() {
    // The whole point of the enum: no parse result can inject SQL.
    assertThatThrownBy(() -> SortOrder.parse("id; DROP TABLE jobs"))
        .isInstanceOf(ResponseStatusException.class);
    for (SortOrder order : SortOrder.values()) {
      assertThat(order.sqlClause()).doesNotContain(";").doesNotContain("--");
    }
  }
}
