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
class JobSearchApiTest extends AbstractPostgresTest {

  @Autowired MockMvc mvc;
  @Autowired JdbcTemplate jdbc;

  @BeforeEach
  void seed() {
    jdbc.update("DELETE FROM jobs");
    jdbc.update(
        """
        INSERT INTO jobs (provider, company_token, external_id, company_name, title, url) VALUES
          ('GREENHOUSE','acme','1','Acme','Frontend Engineer','https://x/1')
        """);
  }

  @Test
  void badSinceValueReturns400() throws Exception {
    mvc.perform(get("/v1/jobs?since=banana").header("X-Api-Key", "test-key"))
        .andExpect(status().isBadRequest());
  }

  @Test
  void validSinceValueReturns200() throws Exception {
    mvc.perform(get("/v1/jobs?since=7d").header("X-Api-Key", "test-key"))
        .andExpect(status().isOk());
  }

  @Test
  void jobsResponseIncludesCompanyToken() throws Exception {
    mvc.perform(get("/v1/jobs").header("X-Api-Key", "test-key"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.jobs[0].companyToken").value("acme"));
  }

  @Test
  void acceptsSortParameter() throws Exception {
    mvc.perform(get("/v1/jobs").param("sort", "newest").header("X-Api-Key", "test-key"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.jobs").isArray());
  }

  @Test
  void rejectsUnknownSortParameter() throws Exception {
    mvc.perform(get("/v1/jobs").param("sort", "sideways").header("X-Api-Key", "test-key"))
        .andExpect(status().isBadRequest());
  }
}
