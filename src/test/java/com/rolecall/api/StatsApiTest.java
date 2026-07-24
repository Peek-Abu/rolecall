package com.rolecall.api;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.rolecall.AbstractPostgresTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = "rolecall.api-key=test-key")
class StatsApiTest extends AbstractPostgresTest {

  @Autowired MockMvc mvc;
  @Autowired JdbcTemplate jdbc;

  @BeforeEach
  void seed() {
    jdbc.update("DELETE FROM jobs");
    jdbc.update("DELETE FROM board_pool");
    jdbc.update(
        """
        INSERT INTO board_pool (provider, token, company_name, status) VALUES
          ('GREENHOUSE','a','A','OK'),
          ('GREENHOUSE','b','B','DEAD'),
          ('LEVER','c','C','OK')
        """);
    jdbc.update(
        """
        INSERT INTO jobs (provider, company_token, external_id, company_name, title, url, closed_at) VALUES
          ('GREENHOUSE','a','1','A','Open role','https://x/1', NULL),
          ('GREENHOUSE','a','2','A','Closed role','https://x/2', now())
        """);
  }

  @Test
  void statsRequiresApiKey() throws Exception {
    mvc.perform(get("/v1/admin/stats")).andExpect(status().isUnauthorized());
  }

  @Test
  void statsReportsBoardAndJobBreakdown() throws Exception {
    mvc.perform(get("/v1/admin/stats").header("X-Api-Key", "test-key"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.boards.total").value(3))
        .andExpect(jsonPath("$.boards.active").value(3))
        .andExpect(jsonPath("$.boards.byStatus.OK").value(2))
        .andExpect(jsonPath("$.boards.byStatus.DEAD").value(1))
        .andExpect(jsonPath("$.boards.byProvider.GREENHOUSE").value(2))
        .andExpect(jsonPath("$.boards.byProvider.LEVER").value(1))
        .andExpect(jsonPath("$.jobs.total").value(2))
        .andExpect(jsonPath("$.jobs.open").value(1))
        .andExpect(jsonPath("$.jobs.closed").value(1));
  }
}
