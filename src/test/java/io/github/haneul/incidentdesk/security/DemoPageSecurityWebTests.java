package io.github.haneul.incidentdesk.security;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.haneul.incidentdesk.HealthController;
import io.github.haneul.incidentdesk.common.ApiExceptionHandler;
import io.github.haneul.incidentdesk.incident.IncidentController;
import io.github.haneul.incidentdesk.incident.IncidentQueryService;
import io.github.haneul.incidentdesk.incident.IncidentStatusService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

// 시연 화면을 열면서 API 인증이 느슨해지지 않았는지 확인한다.
@WebMvcTest({IncidentController.class, HealthController.class})
@Import({OperatorSecurityConfiguration.class, ApiExceptionHandler.class})
@TestPropertySource(
    properties = {
      "incident.operator.tokens.oncall-01=Test-Only-Operator-One-Token-00001",
      "incident.operator.tokens.oncall-02=Test-Only-Operator-Two-Token-00002"
    })
class DemoPageSecurityWebTests {

  @Autowired private MockMvc mvc;

  @MockitoBean private IncidentQueryService queries;

  @MockitoBean private IncidentStatusService statuses;

  @ParameterizedTest
  @ValueSource(strings = {"/index.html", "/app.js", "/app.css"})
  void servesDemoFilesWithContentSecurityPolicy(String path) throws Exception {
    mvc.perform(get(path))
        .andExpect(status().isOk())
        .andExpect(
            header().string("Content-Security-Policy", OperatorSecurityConfiguration.DEMO_CSP));
  }

  @Test
  void demoPageLoadsOnlyLocalScript() throws Exception {
    mvc.perform(get("/index.html"))
        .andExpect(status().isOk())
        .andExpect(content().string(containsString("src=\"/app.js\"")));
  }

  @Test
  void demoFilesDoNotOpenIncidentApi() throws Exception {
    mvc.perform(get("/api/incidents")).andExpect(status().isUnauthorized());

    verifyNoInteractions(queries, statuses);
  }

  @ParameterizedTest
  @ValueSource(strings = {"/index.html", "/app.js"})
  void rejectsNonGetRequestsToDemoFiles(String path) throws Exception {
    // 익명 요청이 거부되면 Spring Security는 인증 진입점(401)으로 응답한다.
    mvc.perform(post(path)).andExpect(status().isUnauthorized());
  }

  @Test
  void keepsUnknownPathsDenied() throws Exception {
    mvc.perform(get("/application.properties")).andExpect(status().isUnauthorized());
  }
}
