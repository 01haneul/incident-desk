package io.github.haneul.incidentdesk.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

public final class OperatorTokenFilter extends OncePerRequestFilter {

  private final OperatorTokenAuthenticator authenticator;
  private final SecurityErrorHandler errors;

  public OperatorTokenFilter(
      OperatorTokenAuthenticator authenticator, SecurityErrorHandler errors) {
    this.authenticator = authenticator;
    this.errors = errors;
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    var values = request.getHeaders("Authorization");

    if (!values.hasMoreElements()) {
      errors.unauthorized(response);
      return;
    }

    String value = values.nextElement();

    // 중복 헤더와 Bearer 방식이 아닌 인증은 거절한다.
    if (values.hasMoreElements() || !value.regionMatches(true, 0, "Bearer ", 0, 7)) {
      errors.unauthorized(response);
      return;
    }

    var operator = authenticator.authenticate(value.substring(7));

    if (operator.isEmpty()) {
      errors.unauthorized(response);
      return;
    }

    var context = SecurityContextHolder.createEmptyContext();

    context.setAuthentication(
        UsernamePasswordAuthenticationToken.authenticated(
            operator.get(), null, List.of(new SimpleGrantedAuthority("ROLE_OPERATOR"))));

    SecurityContextHolder.setContext(context);

    chain.doFilter(request, response);
  }
}
