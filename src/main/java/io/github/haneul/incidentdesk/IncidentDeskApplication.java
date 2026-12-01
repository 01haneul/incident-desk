package io.github.haneul.incidentdesk;

import io.github.haneul.incidentdesk.security.OperatorDirectory;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration;

@EnableConfigurationProperties(OperatorDirectory.class)
@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
public class IncidentDeskApplication {

  public static void main(String[] args) {
    SpringApplication.run(IncidentDeskApplication.class, args);
  }
}
