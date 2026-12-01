package io.github.haneul.incidentdesk.security;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;

// 운영자별 토큰을 검증하고 서버가 정한 운영자 신원을 반환한다.
public final class OperatorTokenAuthenticator {

  private final Map<String, SecretVerifier> verifiers = new HashMap<>();

  public OperatorTokenAuthenticator(Map<String, String> tokens) {
    if (tokens.isEmpty()) {
      throw new IllegalArgumentException("운영자 토큰 설정이 필요합니다.");
    }
    var distinct = new HashSet<String>();
    tokens.forEach(
        (key, token) -> {
          if (!key.matches("[a-z0-9-]{1,100}")) {
            throw new IllegalArgumentException("운영자 키 형식이 잘못되었습니다.");
          }
          validate(token);
          if (!distinct.add(token)) {
            throw new IllegalArgumentException("운영자 토큰은 서로 달라야 합니다.");
          }
          verifiers.put(key, new SecretVerifier(token));
        });
  }

  public Optional<String> authenticate(String token) {
    if (token == null || token.length() > 256) {
      return Optional.empty();
    }
    String matched = null;
    for (var entry : verifiers.entrySet()) {
      if (entry.getValue().isValid(token)) {
        matched = entry.getKey();
      }
    }
    return Optional.ofNullable(matched);
  }

  private static void validate(String token) {
    if (token == null
        || token.length() > 256
        || !token.matches("[A-Za-z0-9._~+/-]{32,255}={0,2}")) {
      throw new IllegalArgumentException("32자 이상의 유효한 운영자 토큰 설정이 필요합니다.");
    }
  }
}
