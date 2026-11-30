package io.github.haneul.incidentdesk.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

// 서버에 설정한 비밀값과 요청으로 받은 값을 비교한다.
// 비밀값을 출력하거나 자동으로 변경하지 않는다.
public final class SecretVerifier {

  private final byte[] expectedDigest;

  public SecretVerifier(String configuredKey) {
    if (configuredKey == null || configuredKey.isBlank()) {
      throw new IllegalArgumentException("인증 비밀값 설정이 필요합니다.");
    }

    this.expectedDigest = digest(configuredKey);
  }

  public boolean isValid(String providedKey) {
    if (providedKey == null || providedKey.isBlank()) {
      return false;
    }

    byte[] providedDigest = digest(providedKey);

    return MessageDigest.isEqual(expectedDigest, providedDigest);
  }

  private static byte[] digest(String value) {
    try {
      MessageDigest messageDigest = MessageDigest.getInstance("SHA-256");

      return messageDigest.digest(value.getBytes(StandardCharsets.UTF_8));
    } catch (NoSuchAlgorithmException exception) {
      throw new IllegalStateException("인증 검증 기능을 초기화할 수 없습니다.", exception);
    }
  }
}
