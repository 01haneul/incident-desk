package io.github.haneul.incidentdesk.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class OperatorTokenAuthenticatorTests {

  private static final String FIRST = "Test-Only-Operator-One-Token-00001";

  private static final String SECOND = "Test-Only-Operator-Two-Token-00002";

  @Test
  void mapsDistinctTokensToServerOwnedIdentities() {
    var authenticator = new OperatorTokenAuthenticator(FIRST, SECOND);

    assertEquals("oncall-01", authenticator.authenticate(FIRST).orElseThrow());

    assertEquals("oncall-02", authenticator.authenticate(SECOND).orElseThrow());

    assertTrue(authenticator.authenticate("oncall-01").isEmpty());
    assertTrue(authenticator.authenticate(null).isEmpty());
  }

  @Test
  void failsStartupForMissingWeakOrSharedTokens() {
    for (String invalid : new String[] {null, "", "short", "token with spaces", "a".repeat(257)}) {
      assertThrows(
          IllegalArgumentException.class, () -> new OperatorTokenAuthenticator(invalid, SECOND));
    }

    assertThrows(
        IllegalArgumentException.class, () -> new OperatorTokenAuthenticator(FIRST, FIRST));
  }
}
