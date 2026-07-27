package com.rolecall.config;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * Restricts /v1/admin/** to a configured set of IPs/CIDRs, on top of the API key.
 *
 * <p>Deliberately not applied to /v1/jobs: that endpoint is called by Convex
 * actions, whose egress addresses are not stable or published, so an allowlist
 * there would break the client without warning. Admin endpoints are called from
 * an operator's own machine, where a fixed address is realistic.
 *
 * <p>An empty allowlist disables the check, so existing deployments keep working
 * until an operator opts in.
 */
@Component
public class AdminIpAllowlistInterceptor implements HandlerInterceptor {

  private static final Logger log = LoggerFactory.getLogger(AdminIpAllowlistInterceptor.class);

  private final List<CidrMatcher> matchers;

  public AdminIpAllowlistInterceptor(RolecallProperties properties) {
    this.matchers = parse(properties.adminAllowedCidrs());
    if (matchers.isEmpty()) {
      log.info("admin IP allowlist disabled; /v1/admin/** is guarded by API key only");
    } else {
      log.info("admin IP allowlist active with {} entries", matchers.size());
    }
  }

  private static List<CidrMatcher> parse(String csv) {
    if (csv == null || csv.isBlank()) return List.of();
    return java.util.Arrays.stream(csv.split(","))
        .map(String::trim)
        .filter(s -> !s.isEmpty())
        .map(CidrMatcher::new)
        .toList();
  }

  @Override
  public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
      throws Exception {
    if (matchers.isEmpty()) return true;

    String client = clientIp(request);
    boolean allowed = client != null && matchers.stream().anyMatch(m -> m.matches(client));
    if (!allowed) {
      log.warn("admin request from {} rejected by IP allowlist", client);
      response.setStatus(HttpServletResponse.SC_FORBIDDEN);
      response.setContentType("application/json");
      response.getWriter().write("{\"error\":\"forbidden\"}");
      return false;
    }
    return true;
  }

  /**
   * Behind the Caddy reverse proxy the socket address is always the container's,
   * so the real caller comes from X-Forwarded-For.
   *
   * <p>We read the <strong>rightmost</strong> entry, not the leftmost. A proxy
   * appends the address it received the connection from, so with exactly one
   * trusted hop the last entry is the only one that proxy wrote — everything to
   * its left was supplied by the caller and is forgeable. Reading the leftmost
   * entry would let anyone bypass this allowlist by sending
   * {@code X-Forwarded-For: <an-allowed-ip>}, since the proxy would simply
   * append the real address after it.
   *
   * <p>The Caddyfile additionally pins the header to {@code {remote_host}}, so
   * in the supported deployment the list holds exactly one entry either way.
   * This parsing keeps the check sound if that config is ever changed back.
   *
   * <p>This is only correct for a single trusted proxy. Adding another hop
   * (a CDN, a load balancer) shifts which entry is trustworthy and this method
   * must be revisited alongside it.
   */
  private static String clientIp(HttpServletRequest request) {
    String forwarded = request.getHeader("X-Forwarded-For");
    if (forwarded != null && !forwarded.isBlank()) {
      String[] hops = forwarded.split(",");
      String last = hops[hops.length - 1].trim();
      if (!last.isEmpty()) return last;
    }
    return request.getRemoteAddr();
  }
}
