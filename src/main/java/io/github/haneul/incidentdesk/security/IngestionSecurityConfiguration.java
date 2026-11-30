package io.github.haneul.incidentdesk.security;

import jakarta.servlet.DispatcherType;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;

// HTTP 서버 환경에서 이벤트 접수 인증 필터를 등록한다.
@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class IngestionSecurityConfiguration {

  @Bean
  public FilterRegistrationBean<IngestionApiKeyFilter> ingestionApiKeyFilter(
      @Value("${incident.ingestion.api-key:}") String configuredKey) {

    SecretVerifier verifier = new SecretVerifier(configuredKey);
    IngestionApiKeyFilter filter = new IngestionApiKeyFilter(verifier);

    FilterRegistrationBean<IngestionApiKeyFilter> registration =
        new FilterRegistrationBean<>(filter);

    registration.setName("ingestionApiKeyFilter");
    registration.addUrlPatterns("/*");
    registration.setDispatcherTypes(DispatcherType.REQUEST);
    registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 20);

    return registration;
  }
}
