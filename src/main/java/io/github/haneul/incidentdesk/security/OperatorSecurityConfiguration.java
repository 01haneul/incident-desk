package io.github.haneul.incidentdesk.security;

import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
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
@EnableConfigurationProperties(OperatorDirectory.class)
@EnableWebSecurity
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class OperatorSecurityConfiguration {

  static final String DEMO_CSP =
      "default-src 'self'; img-src 'self' data:; object-src 'none'; base-uri 'none'; "
          + "frame-ancestors 'none'; form-action 'none'";

  @Bean
  public OperatorTokenAuthenticator operatorTokenAuthenticator(OperatorDirectory directory) {
    return new OperatorTokenAuthenticator(directory.tokens());
  }

  @Bean
  @Order(1)
  public SecurityFilterChain incidentSecurity(
      HttpSecurity http, OperatorTokenAuthenticator authenticator) throws Exception {
    var errors = new SecurityErrorHandler();

    return http.securityMatcher("/api/incidents", "/api/incidents/**")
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
        // 시연 화면은 같은 서버의 파일만 불러온다.
        // 외부 스크립트와 다른 사이트의 프레임 삽입을 막는다.
        .headers(headers -> headers.contentSecurityPolicy(csp -> csp.policyDirectives(DEMO_CSP)))
        .exceptionHandling(
            exceptions -> exceptions.authenticationEntryPoint(errors).accessDeniedHandler(errors))
        .authorizeHttpRequests(
            requests ->
                requests
                    .requestMatchers(HttpMethod.GET, "/api/health")
                    .permitAll()
                    // 시연 화면의 정적 파일만 허용한다.
                    // 화면이 호출하는 API는 기존 인증을 그대로 거친다.
                    .requestMatchers(HttpMethod.GET, "/", "/index.html", "/app.js", "/app.css")
                    .permitAll()
                    // 이벤트 접수는 기존 API 키 필터가 인증한다.
                    .requestMatchers(HttpMethod.POST, "/api/events")
                    .permitAll()
                    .anyRequest()
                    .denyAll())
        .build();
  }
}
