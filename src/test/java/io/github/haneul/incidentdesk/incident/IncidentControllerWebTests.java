package io.github.haneul.incidentdesk.incident;

import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.haneul.incidentdesk.common.ApiExceptionHandler;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;

// 조회 API의 입력 검증, 응답 JSON, 예외 응답을 검사한다.
// 조회 서비스는 대역이므로 실제 MySQL에는 접근하지 않는다.
@AutoConfigureMockMvc(addFilters = false)
@WebMvcTest(IncidentController.class)
@Import(ApiExceptionHandler.class)
class IncidentControllerWebTests {

  @Autowired private MockMvc mockMvc;

  @MockitoBean private IncidentQueryService incidentQueryService;

  @MockitoBean private IncidentStatusService statusService;

  @Test
  void returnsIncidentWhenFound() throws Exception {
    Instant createdAt = Instant.parse("2026-11-24T07:39:07.814095Z");

    IncidentDetailResponse detail =
        new IncidentDetailResponse(
            1L, "payment-api", "Payment approval failed", "OPEN", "oncall-02", createdAt);

    given(incidentQueryService.getDetail(1L)).willReturn(detail);

    mockMvc
        .perform(get("/api/incidents/1"))
        .andExpect(status().isOk())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.incidentId").value(1))
        .andExpect(jsonPath("$.serviceKey").value("payment-api"))
        .andExpect(jsonPath("$.title").value("Payment approval failed"))
        .andExpect(jsonPath("$.status").value("OPEN"))
        .andExpect(jsonPath("$.assigneeKey").value("oncall-02"))
        .andExpect(jsonPath("$.createdAt").value(createdAt.toString()));
  }

  @Test
  void returns404WhenIncidentIsMissing() throws Exception {
    given(incidentQueryService.getDetail(999999L)).willThrow(new IncidentNotFoundException());

    mockMvc
        .perform(get("/api/incidents/999999"))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("INCIDENT_NOT_FOUND"))
        .andExpect(jsonPath("$.message").value("장애 사건을 찾을 수 없습니다."))
        .andExpect(jsonPath("$.fieldErrors").isArray())
        .andExpect(jsonPath("$.fieldErrors").isEmpty());
  }

  @ParameterizedTest(name = "incidentId={0} -> 400")
  @ValueSource(strings = {"0", "-1", "abc", "9223372036854775808"})
  void rejectsInvalidIncidentId(String incidentId) throws Exception {
    mockMvc
        .perform(get("/api/incidents/{incidentId}", incidentId))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("INVALID_REQUEST"))
        .andExpect(jsonPath("$.message").value("입력값을 확인해주세요."))
        .andExpect(jsonPath("$.fieldErrors").isArray())
        .andExpect(jsonPath("$.fieldErrors").isEmpty());

    verifyNoInteractions(incidentQueryService);
  }

  @Test
  void hidesInternalDetailsWhenUnexpectedErrorOccurs() throws Exception {
    given(incidentQueryService.getDetail(1L))
        .willThrow(new IllegalStateException("TEST_ONLY_INTERNAL_DETAIL"));

    // 내부 예외 메시지나 스택 트레이스가 응답에 포함되면 실패한다.
    mockMvc
        .perform(get("/api/incidents/1"))
        .andExpect(status().isInternalServerError())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
        .andExpect(
            content()
                .json(
                    """
                    {
                      "code": "INTERNAL_ERROR",
                      "message": "요청 처리 중 오류가 발생했습니다.",
                      "fieldErrors": []
                    }
                    """,
                    JsonCompareMode.STRICT));
  }
}
