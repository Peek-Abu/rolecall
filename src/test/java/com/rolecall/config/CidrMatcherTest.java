package com.rolecall.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class CidrMatcherTest {

  @Test
  void bareAddressMatchesOnlyItself() {
    CidrMatcher m = new CidrMatcher("203.0.113.7");
    assertThat(m.matches("203.0.113.7")).isTrue();
    assertThat(m.matches("203.0.113.8")).isFalse();
  }

  @Test
  void cidrMatchesBlockAndRejectsOutside() {
    CidrMatcher m = new CidrMatcher("203.0.113.0/24");
    assertThat(m.matches("203.0.113.0")).isTrue();
    assertThat(m.matches("203.0.113.255")).isTrue();
    assertThat(m.matches("203.0.114.1")).isFalse();
  }

  @Test
  void handlesPrefixesNotOnAByteBoundary() {
    CidrMatcher m = new CidrMatcher("10.1.2.0/28"); // 10.1.2.0 - 10.1.2.15
    assertThat(m.matches("10.1.2.15")).isTrue();
    assertThat(m.matches("10.1.2.16")).isFalse();
  }

  @Test
  void zeroPrefixMatchesEverythingInFamily() {
    CidrMatcher m = new CidrMatcher("0.0.0.0/0");
    assertThat(m.matches("8.8.8.8")).isTrue();
    // ...but still not a different address family.
    assertThat(m.matches("2001:db8::1")).isFalse();
  }

  @Test
  void supportsIpv6() {
    CidrMatcher m = new CidrMatcher("2001:db8::/32");
    assertThat(m.matches("2001:db8:1234::1")).isTrue();
    assertThat(m.matches("2001:db9::1")).isFalse();
  }

  @Test
  void rejectsGarbageInput() {
    assertThat(new CidrMatcher("203.0.113.7").matches("not-an-ip")).isFalse();
    assertThatThrownBy(() -> new CidrMatcher("example.com"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new CidrMatcher("203.0.113.0/99"))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
