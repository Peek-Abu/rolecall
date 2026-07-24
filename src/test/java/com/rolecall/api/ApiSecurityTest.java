package com.rolecall.api;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.rolecall.AbstractPostgresTest;
import java.net.URI;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = "rolecall.api-key=test-key")
class ApiSecurityTest extends AbstractPostgresTest {

  @Autowired MockMvc mvc;
  @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;

  @org.junit.jupiter.api.BeforeEach
  void cleanPool() {
    // The ingest-trigger test kicks a REAL background sweep; an empty pool
    // makes it a no-op instead of firing live HTTP fetches mid-suite.
    jdbc.update("DELETE FROM board_pool");
  }

  @Test
  void jobsRequiresApiKey() throws Exception {
    mvc.perform(get("/v1/jobs")).andExpect(status().isUnauthorized());
    mvc.perform(get("/v1/jobs").header("X-Api-Key", "wrong"))
        .andExpect(status().isUnauthorized());
    mvc.perform(get("/v1/jobs").header("X-Api-Key", "test-key"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.jobs").isArray());
  }

  @Test
  void actuatorHealthIsOpen() throws Exception {
    mvc.perform(get("/actuator/health")).andExpect(status().isOk());
  }

  @Test
  void adminBoardLifecycle() throws Exception {
    mvc.perform(post("/v1/admin/boards")
            .header("X-Api-Key", "test-key")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"provider\":\"GREENHOUSE\",\"token\":\"sec-acme\",\"companyName\":\"Acme\"}"))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.id").isNumber());

    // idempotent re-add -> 200
    mvc.perform(post("/v1/admin/boards")
            .header("X-Api-Key", "test-key")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"provider\":\"GREENHOUSE\",\"token\":\"sec-acme\",\"companyName\":\"Acme\"}"))
        .andExpect(status().isOk());
  }

  @Test
  void adminIngestStartsInBackground() throws Exception {
    mvc.perform(post("/v1/admin/ingest").header("X-Api-Key", "test-key"))
        .andExpect(status().isAccepted())
        .andExpect(jsonPath("$.status").value("started"));
  }

  @Test
  void percentEncodedV1PathStillRequiresApiKey() throws Exception {
    // "%76%31" decodes to "v1"; must NOT bypass auth.
    // Use a pre-built URI (not the uriTemplate overload) so MockMvc doesn't
    // re-encode the literal "%" characters we intend to send on the wire.
    mvc.perform(post(URI.create("/%76%31/admin/ingest")))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void matrixParamV1PathStillRequiresApiKey() throws Exception {
    mvc.perform(post(URI.create("/v1;x=1/admin/ingest")))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void deactivateBoardReturns204() throws Exception {
    String body = "{\"provider\":\"LEVER\",\"token\":\"sec-lever\",\"companyName\":\"L\"}";
    String response = mvc.perform(post("/v1/admin/boards")
            .header("X-Api-Key", "test-key")
            .contentType(MediaType.APPLICATION_JSON)
            .content(body))
        .andReturn().getResponse().getContentAsString();
    long id = com.jayway.jsonpath.JsonPath.parse(response).read("$.id", Long.class);
    mvc.perform(delete("/v1/admin/boards/" + id).header("X-Api-Key", "test-key"))
        .andExpect(status().isNoContent());
  }
}
