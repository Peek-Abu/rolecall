package com.rolecall.config;

import static java.nio.charset.StandardCharsets.UTF_8;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.security.MessageDigest;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

@Component
public class ApiKeyInterceptor implements HandlerInterceptor {

  private final byte[] expectedKey;

  public ApiKeyInterceptor(RolecallProperties properties) {
    if (properties.apiKey() == null || properties.apiKey().isBlank()) {
      throw new IllegalStateException("rolecall.api-key must be configured");
    }
    this.expectedKey = properties.apiKey().getBytes(UTF_8);
  }

  @Override
  public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
      throws Exception {
    String provided = request.getHeader("X-Api-Key");
    boolean authorized =
        provided != null && MessageDigest.isEqual(expectedKey, provided.getBytes(UTF_8));
    if (!authorized) {
      response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
      response.setContentType("application/json");
      response.getWriter().write("{\"error\":\"unauthorized\"}");
      return false;
    }
    return true;
  }
}
