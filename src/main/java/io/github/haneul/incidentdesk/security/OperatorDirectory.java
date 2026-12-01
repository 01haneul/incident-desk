package io.github.haneul.incidentdesk.security;

import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("incident.operator")
public class OperatorDirectory {

  private final Map<String, String> tokens;

  public OperatorDirectory(Map<String, String> tokens) {
    this.tokens = Map.copyOf(tokens);
  }

  public boolean contains(String key) {
    return key != null && tokens.containsKey(key);
  }

  Map<String, String> tokens() {
    return tokens;
  }
}
