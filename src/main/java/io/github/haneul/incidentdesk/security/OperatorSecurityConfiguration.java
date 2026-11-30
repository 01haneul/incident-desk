package io.github.haneul.incidentdesk.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;

@Configuration(proxyBeanMethods = false)
@EnableWebSecurity
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class OperatorSecurityConfiguration {

  @Bean
  public OperatorTokenAuthenticator operatorTokenAuthenticator(
      @Value("${incident.operator.oncall-01-token:}") String first,
      @Value("${incident.operator.oncall-02-token:}") String second) {
    return new OperatorTokenAuthenticator(first, second);
  }

  @Bean
  @Order(1)
  public SecurityFilterChain incidentSecurity(
      HttpSecurity http, OperatorTokenAuthenticator authenticator) throws Exception {
    var errors = new SecurityErrorHandler();

    return http.securityMatcher("/api/incidents/**")
        .sessionManagement(
            session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .securityContext(context -> context.requireExplicitSave(true))
        // 인증은 명시적인 Bearer 헤더만 사용한다.
        // 세션·쿠키 인증과 Basic 로그인을 제공하지 않는다.
        .csrf(csrf -> csrf.disable())
        .requestCache(cache -> cache.disable())
        .formLogin(form -> form.disable())
        .httpBasic(basic -> basic.disable())
        .logout(logout -> logout.disable())
        .exceptionHandling(
            exceptions -> exceptions.authenticationEntryPoint(errors).accessDeniedHandler(errors))
        .authorizeHttpRequests(requests -> requests.anyRequest().hasRole("OPERATOR"))
        .addFilterBefore(
            new OperatorTokenFilter(authenticator, errors), AnonymousAuthenticationFilter.class)
        .build();
  }

  @Bean
  @Order(2)
  public SecurityFilterChain remainingEndpoints(HttpSecurity http) throws Exception {
    var errors = new SecurityErrorHandler();

    return http.sessionManagement(
            session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .csrf(csrf -> csrf.disable())
        .requestCache(cache -> cache.disable())
        .formLogin(form -> form.disable())
        .httpBasic(basic -> basic.disable())
        .logout(logout -> logout.disable())
        .exceptionHandling(
            exceptions -> exceptions.authenticationEntryPoint(errors).accessDeniedHandler(errors))
        .authorizeHttpRequests(
            requests ->
                requests
                    .requestMatchers(HttpMethod.GET, "/api/health")
                    .permitAll()
                    // 이벤트 접수는 기존 API 키 필터가 인증한다.
                    .requestMatchers(HttpMethod.POST, "/api/events")
                    .permitAll()
                    .anyRequest()
                    .denyAll())
        .build();
  }
}
