package io.github.haneul.incidentdesk.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;

public final class SecurityErrorHandler implements AuthenticationEntryPoint, AccessDeniedHandler {

  @Override
  public void commence(
      HttpServletRequest request, HttpServletResponse response, AuthenticationException exception)
      throws IOException {
    unauthorized(response);
  }

  @Override
  public void handle(
      HttpServletRequest request, HttpServletResponse response, AccessDeniedException exception)
      throws IOException {
    write(response, 403, "FORBIDDEN", "요청한 작업을 수행할 권한이 없습니다.");
  }

  public void unauthorized(HttpServletResponse response) throws IOException {
    response.setHeader("WWW-Authenticate", "Bearer realm=\"incident-desk\"");

    write(response, 401, "UNAUTHORIZED", "인증 정보가 없거나 올바르지 않습니다.");
  }

  private void write(HttpServletResponse response, int status, String code, String message)
      throws IOException {
    response.setStatus(status);
    response.setCharacterEncoding(StandardCharsets.UTF_8.name());
    response.setContentType("application/json");
    response.setHeader("Cache-Control", "no-store");

    // 응답에는 서버가 정한 고정 메시지만 포함한다.
    response
        .getWriter()
        .write(
            """
        {"code":"%s","message":"%s","fieldErrors":[]}
        """
                .formatted(code, message));
  }
}
