package com.rolecall.pool;

import static org.assertj.core.api.Assertions.assertThat;

import com.rolecall.AbstractPostgresTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

@SpringBootTest
class BoardSeederTest extends AbstractPostgresTest {

  @Autowired BoardSeeder seeder;
  @Autowired BoardPoolRepository boards;
  @Autowired JdbcTemplate jdbc;

  @Test
  void seedsOnceAndIsIdempotent() {
    jdbc.update("DELETE FROM board_pool");
    int first = seeder.seedFromClasspath();
    assertThat(first).isGreaterThan(30);
    long total = boards.count();

    int second = seeder.seedFromClasspath();
    assertThat(second).isZero();
    assertThat(boards.count()).isEqualTo(total);

    assertThat(boards.findByProviderAndToken(Provider.GREENHOUSE, "stripe")).isPresent();
    assertThat(boards.findByProviderAndToken(Provider.ASHBY, "linear")).isPresent();
  }
}
