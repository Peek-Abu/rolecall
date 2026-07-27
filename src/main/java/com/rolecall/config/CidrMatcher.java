package com.rolecall.config;

import java.net.InetAddress;
import java.net.UnknownHostException;

/**
 * Matches an IP address against a single IPv4/IPv6 address or CIDR block.
 *
 * <p>Hand-rolled rather than pulled from spring-security-web: the allowlist is
 * the only thing in this service that needs it, and the starter would add an
 * auto-configured security filter chain we do not want.
 */
public final class CidrMatcher {

  private final byte[] network;
  private final int prefixBits;

  /** @param spec either a bare address ("203.0.113.7") or a CIDR ("203.0.113.0/24") */
  public CidrMatcher(String spec) {
    String trimmed = spec.trim();
    int slash = trimmed.indexOf('/');
    String addressPart = slash < 0 ? trimmed : trimmed.substring(0, slash);
    this.network = parse(addressPart, trimmed);

    if (slash < 0) {
      this.prefixBits = network.length * 8;
      return;
    }
    int bits;
    try {
      bits = Integer.parseInt(trimmed.substring(slash + 1));
    } catch (NumberFormatException e) {
      throw new IllegalArgumentException("invalid CIDR prefix: " + trimmed, e);
    }
    if (bits < 0 || bits > network.length * 8) {
      throw new IllegalArgumentException("CIDR prefix out of range for address family: " + trimmed);
    }
    this.prefixBits = bits;
  }

  private static byte[] parse(String address, String spec) {
    // Reject hostnames outright: resolving them would make the allowlist depend
    // on DNS at startup and silently widen with a changed record.
    if (!address.matches("[0-9.]+|[0-9a-fA-F:.]+")) {
      throw new IllegalArgumentException("allowlist entries must be IP literals, got: " + spec);
    }
    try {
      return InetAddress.getByName(address).getAddress();
    } catch (UnknownHostException e) {
      throw new IllegalArgumentException("invalid IP in allowlist: " + spec, e);
    }
  }

  public boolean matches(String candidate) {
    byte[] address;
    try {
      address = InetAddress.getByName(candidate).getAddress();
    } catch (UnknownHostException | SecurityException e) {
      return false;
    }
    // An IPv4 rule never matches an IPv6 caller (or vice versa); no mapping games.
    if (address.length != network.length) return false;

    int fullBytes = prefixBits / 8;
    for (int i = 0; i < fullBytes; i++) {
      if (address[i] != network[i]) return false;
    }
    int remainingBits = prefixBits % 8;
    if (remainingBits == 0) return true;
    int mask = 0xFF << (8 - remainingBits);
    return (address[fullBytes] & mask) == (network[fullBytes] & mask);
  }
}
