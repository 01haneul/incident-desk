package io.github.haneul.incidentdesk.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import org.junit.jupiter.api.Test;

class OperatorTokenAuthenticatorTests {

  private static final String FIRST = "Test-Only-Operator-One-Token-00001";

  private static final String SECOND = "Test-Only-Operator-Two-Token-00002";

  @Test
  void mapsDistinctTokensToServerOwnedIdentities() {
    var authenticator =
        new OperatorTokenAuthenticator(
            Map.of("oncall-01", FIRST, "oncall-02", SECOND, "oncall-03", "3".repeat(32)));

    assertEquals("oncall-01", authenticator.authenticate(FIRST).orElseThrow());

    assertEquals("oncall-02", authenticator.authenticate(SECOND).orElseThrow());

    assertTrue(authenticator.authenticate("oncall-01").isEmpty());
    assertEquals("oncall-03", authenticator.authenticate("3".repeat(32)).orElseThrow());
    assertTrue(authenticator.authenticate(null).isEmpty());
  }

  @Test
  void failsStartupForMissingWeakOrSharedTokens() {
    for (String invalid : new String[] {"", "short", "token with spaces", "a".repeat(257)}) {
      assertThrows(
          IllegalArgumentException.class,
          () -> new OperatorTokenAuthenticator(Map.of("oncall-01", invalid)));
    }

    assertThrows(
        IllegalArgumentException.class,
        () -> new OperatorTokenAuthenticator(Map.of("a", FIRST, "b", FIRST)));
  }
}
