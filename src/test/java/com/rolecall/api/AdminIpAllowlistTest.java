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
@TestPropertySource(
    properties = {
      "rolecall.api-key=test-key",
      "rolecall.admin-allowed-cidrs=203.0.113.0/24, 198.51.100.7"
    })
class AdminIpAllowlistTest extends AbstractPostgresTest {

  @Autowired MockMvc mvc;

  @Test
  void allowsAddressInsideConfiguredBlock() throws Exception {
    mvc.perform(get("/v1/admin/stats").header("X-Api-Key", "test-key").with(remoteAddr("203.0.113.9")))
        .andExpect(status().isOk());
  }

  @Test
  void allowsBareListedAddress() throws Exception {
    mvc.perform(get("/v1/admin/stats").header("X-Api-Key", "test-key").with(remoteAddr("198.51.100.7")))
        .andExpect(status().isOk());
  }

  @Test
  void rejectsAddressOutsideAllowlistEvenWithValidKey() throws Exception {
    mvc.perform(get("/v1/admin/stats").header("X-Api-Key", "test-key").with(remoteAddr("192.0.2.5")))
        .andExpect(status().isForbidden());
  }

  @Test
  void usesForwardedForBehindProxy() throws Exception {
    // Caddy pins the header to the peer address, so the normal case is a single
    // entry and the socket address is the proxy's.
    mvc.perform(
            get("/v1/admin/stats")
                .header("X-Api-Key", "test-key")
                .header("X-Forwarded-For", "203.0.113.9")
                .with(remoteAddr("172.18.0.1")))
        .andExpect(status().isOk());
  }

  @Test
  void forgedForwardedForEntryCannotBypassAllowlist() throws Exception {
    // A proxy APPENDS the address it saw, so a caller who prepends an allowed
    // address produces "<forged>, <real>". Trusting the leftmost entry would
    // hand the allowlist to anyone who guessed an allowed IP; only the last
    // entry was written by our proxy.
    mvc.perform(
            get("/v1/admin/stats")
                .header("X-Api-Key", "test-key")
                .header("X-Forwarded-For", "203.0.113.9, 192.0.2.5")
                .with(remoteAddr("172.18.0.1")))
        .andExpect(status().isForbidden());
  }

  @Test
  void forgedForwardedForCannotBypassOnDirectConnection() throws Exception {
    // No proxy in front: the header is entirely caller-supplied. It must not
    // promote a disallowed caller, whatever it claims.
    mvc.perform(
            get("/v1/admin/stats")
                .header("X-Api-Key", "test-key")
                .header("X-Forwarded-For", "203.0.113.9, 198.51.100.7, 192.0.2.5")
                .with(remoteAddr("192.0.2.5")))
        .andExpect(status().isForbidden());
  }

  @Test
  void missingKeyStillFailsClosedBeforeAllowlistRuns() throws Exception {
    mvc.perform(get("/v1/admin/stats").with(remoteAddr("203.0.113.9")))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void searchEndpointIsNotIpRestricted() throws Exception {
    // /v1/jobs is called by Convex actions from unpredictable addresses; the
    // allowlist must never apply to it.
    mvc.perform(get("/v1/jobs").header("X-Api-Key", "test-key").with(remoteAddr("192.0.2.5")))
        .andExpect(status().isOk());
  }

  private static org.springframework.test.web.servlet.request.RequestPostProcessor remoteAddr(
      String address) {
    return request -> {
      request.setRemoteAddr(address);
      return request;
    };
  }
}
