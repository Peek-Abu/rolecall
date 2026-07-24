package com.rolecall.api;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.rolecall.AbstractPostgresTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = "rolecall.api-key=test-key")
class JobSearchApiTest extends AbstractPostgresTest {

  @Autowired MockMvc mvc;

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
}
