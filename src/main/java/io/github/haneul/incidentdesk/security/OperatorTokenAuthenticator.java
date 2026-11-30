package io.github.haneul.incidentdesk.security;

import java.util.Optional;

// 운영자별 토큰을 검증하고 서버가 정한 운영자 신원을 반환한다.
public final class OperatorTokenAuthenticator {

  private final SecretVerifier first;
  private final SecretVerifier second;

  public OperatorTokenAuthenticator(String firstToken, String secondToken) {
    validate(firstToken);
    validate(secondToken);

    first = new SecretVerifier(firstToken);
    second = new SecretVerifier(secondToken);

    if (first.isValid(secondToken)) {
      throw new IllegalArgumentException("운영자 토큰은 서로 달라야 합니다.");
    }
  }

  public Optional<String> authenticate(String token) {
    if (token == null || token.length() > 256) {
      return Optional.empty();
    }

    boolean firstMatches = first.isValid(token);
    boolean secondMatches = second.isValid(token);

    if (firstMatches) {
      return Optional.of(OperatorDirectory.FIRST);
    }

    if (secondMatches) {
      return Optional.of(OperatorDirectory.SECOND);
    }

    return Optional.empty();
  }

  private static void validate(String token) {
    if (token == null
        || token.length() > 256
        || !token.matches("[A-Za-z0-9._~+/-]{32,255}={0,2}")) {
      throw new IllegalArgumentException("32자 이상의 유효한 운영자 토큰 설정이 필요합니다.");
    }
  }
}
