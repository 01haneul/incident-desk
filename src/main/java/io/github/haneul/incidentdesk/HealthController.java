package io.github.haneul.incidentdesk;

import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

// 애플리케이션의 HTTP 응답 여부를 확인한다. DB 연결은 검사하지 않는다.
@RestController
public class HealthController {

  @GetMapping("/api/health")
  public Map<String, String> health() {
    return Map.of("status", "UP", "service", "incident-desk");
  }
}
