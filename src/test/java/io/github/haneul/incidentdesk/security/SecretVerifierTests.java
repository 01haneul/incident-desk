package io.github.haneul.incidentdesk.security;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

// 공개 가능한 테스트 전용 키를 사용한다.
// 실제 서버나 DB에 접근하지 않는다.
class SecretVerifierTests {

  private static final String TEST_KEY = "Test-Only-Ingestion-Key-A9f3";

  private final SecretVerifier verifier = new SecretVerifier(TEST_KEY);

  @Test
  void acceptsOnlyExactlyMatchingKey() {
    assertAll(
        () -> assertTrue(verifier.isValid(TEST_KEY)),
        () -> assertFalse(verifier.isValid("wrong-key")),
        () -> assertFalse(verifier.isValid("test-only-ingestion-key-a9f3")),
        () -> assertFalse(verifier.isValid(TEST_KEY + "-extra")));
  }

  @Test
  void rejectsMissingAndBlankRequestKeys() {
    assertAll(
        () -> assertFalse(verifier.isValid(null)),
        () -> assertFalse(verifier.isValid("")),
        () -> assertFalse(verifier.isValid("   ")));
  }

  @Test
  void rejectsMissingAndBlankConfiguredKeys() {
    assertAll(
        () -> assertThrows(IllegalArgumentException.class, () -> new SecretVerifier(null)),
        () -> assertThrows(IllegalArgumentException.class, () -> new SecretVerifier("")),
        () -> assertThrows(IllegalArgumentException.class, () -> new SecretVerifier("   ")));
  }
}
