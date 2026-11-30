package io.github.haneul.incidentdesk.security;

import java.util.Set;
import org.springframework.stereotype.Component;

// 서버에서 관리하는 운영자 식별자 목록.
@Component
public class OperatorDirectory {

  public static final String FIRST = "oncall-01";
  public static final String SECOND = "oncall-02";

  private static final Set<String> KEYS = Set.of(FIRST, SECOND);

  public boolean contains(String key) {
    return key != null && KEYS.contains(key);
  }
}
