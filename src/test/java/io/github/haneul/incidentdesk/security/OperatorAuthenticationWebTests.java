package io.github.haneul.incidentdesk.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.haneul.incidentdesk.HealthController;
import io.github.haneul.incidentdesk.common.ApiExceptionHandler;
import io.github.haneul.incidentdesk.incident.IncidentController;
import io.github.haneul.incidentdesk.incident.IncidentDetailResponse;
import io.github.haneul.incidentdesk.incident.IncidentQueryService;
import io.github.haneul.incidentdesk.incident.IncidentStatusService;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@WebMvcTest({IncidentController.class, HealthController.class})
@Import({OperatorSecurityConfiguration.class, ApiExceptionHandler.class})
@TestPropertySource(
    properties = {
      "incident.operator.tokens.oncall-01=Test-Only-Operator-One-Token-00001",
      "incident.operator.tokens.oncall-02=Test-Only-Operator-Two-Token-00002"
    })
class OperatorAuthenticationWebTests {

  @Autowired private MockMvc mvc;

  @MockitoBean private IncidentQueryService queries;

  @MockitoBean private IncidentStatusService statuses;

  @ParameterizedTest
  @ValueSource(strings = {"", "/history", "/assign", "/transfer", "/acknowledge", "/resolve"})
  void requiresTokenForEveryIncidentEndpoint(String suffix) throws Exception {
    String path = "/api/incidents/1" + suffix;

    var request = suffix.isEmpty() || suffix.equals("/history") ? get(path) : post(path);

    // 요청자 이름만 적어서는 인증되지 않아야 한다.
    expectUnauthorized(request.header("X-Actor-Key", "oncall-01"));
  }

  @ParameterizedTest
  @ValueSource(strings = {"Bearer wrong", "Bearer ", "Basic wrong", "Bearer wrong,Bearer wrong"})
  void rejectsInvalidAuthorization(String authorization) throws Exception {
    expectUnauthorized(get("/api/incidents/1").header("Authorization", authorization));
  }

  @Test
  void rejectsDuplicateAuthorizationHeaders() throws Exception {
    expectUnauthorized(
        get("/api/incidents/1")
            .header(
                "Authorization",
                "Bearer Test-Only-Operator-One-Token-00001",
                "Bearer Test-Only-Operator-Two-Token-00002"));
  }

  @ParameterizedTest
  @CsvSource({
    "Test-Only-Operator-One-Token-00001,oncall-01",
    "Test-Only-Operator-Two-Token-00002,oncall-02"
  })
  void usesVerifiedTokenIdentity(String token, String operator) throws Exception {
    given(queries.getDetail(1L))
        .willAnswer(
            invocation -> {
              // 컨트롤러 실행 중 인증된 요청자 신원을 확인한다.
              assertEquals(
                  operator, SecurityContextHolder.getContext().getAuthentication().getName());

              return new IncidentDetailResponse(
                  1L,
                  "payment-api",
                  "Simulated failure",
                  "OPEN",
                  null,
                  Instant.parse("2026-11-30T00:00:00Z"));
            });

    mvc.perform(
            get("/api/incidents/1")
                .header("Authorization", "Bearer " + token)
                .header("X-Actor-Key", "forged-operator"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.incidentId").value(1));

    verifyNoInteractions(statuses);
  }

  @Test
  void permitsPublicHealthWithoutToken() throws Exception {
    mvc.perform(get("/api/health"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("UP"));

    verifyNoInteractions(queries, statuses);
  }

  private void expectUnauthorized(MockHttpServletRequestBuilder request) throws Exception {
    mvc.perform(request)
        .andExpect(status().isUnauthorized())
        .andExpect(header().string("WWW-Authenticate", "Bearer realm=\"incident-desk\""))
        .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));

    verifyNoInteractions(queries, statuses);
  }
}
