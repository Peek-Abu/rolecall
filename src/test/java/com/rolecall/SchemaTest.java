package com.rolecall;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

@SpringBootTest
class SchemaTest extends AbstractPostgresTest {

  @Autowired JdbcTemplate jdbc;

  @Test
  void migrationCreatesTablesAndGeneratedSearchVector() {
    // Postgres container is shared across test classes (AbstractPostgresTest); clear any
    // leftover rows from other DB tests so this assertion is independent of run order.
    jdbc.update("DELETE FROM jobs");
    jdbc.update("DELETE FROM board_pool");
    jdbc.update(
        """
        INSERT INTO jobs (provider, company_token, external_id, company_name, title,
                          location, url, description, department, team)
        VALUES ('GREENHOUSE','acme','1','Acme','Frontend Engineer',
                'Remote','https://x.example/1','We use React and TypeScript.','Engineering','Web')
        """);
    Boolean matches =
        jdbc.queryForObject(
            "SELECT search_vector @@ websearch_to_tsquery('english','react') FROM jobs WHERE external_id='1'",
            Boolean.class);
    assertThat(matches).isTrue();

    Integer boards = jdbc.queryForObject("SELECT count(*) FROM board_pool", Integer.class);
    assertThat(boards).isZero();
  }
}
