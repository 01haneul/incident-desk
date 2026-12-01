package io.github.haneul.incidentdesk.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.haneul.incidentdesk.event.EventIngestionService;
import io.github.haneul.incidentdesk.incident.IncidentAccessDeniedException;
import io.github.haneul.incidentdesk.incident.IncidentStatusConflictException;
import io.github.haneul.incidentdesk.incident.IncidentStatusService;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@SpringBootTest(
    properties = {
      "spring.datasource.url=jdbc:mysql://127.0.0.1:${INCIDENT_TEST_DB_PORT:3306}/incident_desk_test",
      "spring.datasource.password=${DB_PASSWORD}",
      "spring.jpa.hibernate.ddl-auto=validate",
      "incident.ingestion.api-key=Test-Only-Ingestion-Key",
      "incident.operator.tokens.oncall-01=Test-Only-Operator-One-Token-00001",
      "incident.operator.tokens.oncall-02=Test-Only-Operator-Two-Token-00002",
      "incident.operator.tokens.oncall-03=Test-Only-Operator-Three-Token-00003"
    })
@AutoConfigureMockMvc
class OperatorAuthorizationTests {

  private static final String FIRST = "Test-Only-Operator-One-Token-00001";

  private static final String SECOND = "Test-Only-Operator-Two-Token-00002";

  @Autowired MockMvc mvc;
  @Autowired JdbcTemplate jdbc;
  @Autowired EventIngestionService ingestion;
  @Autowired IncidentStatusService statuses;

  private String serviceKey;
  private long id;

  @BeforeEach
  void createIncident() {
    serviceKey = "auth-" + UUID.randomUUID();

    id =
        ingestion.receive(serviceKey, "Authorization test", "evt-1", "test").receipt().incidentId();
  }

  @AfterEach
  void cleanup() {
    jdbc.update("DELETE FROM events WHERE service_key = ?", serviceKey);
    jdbc.update("DELETE FROM incidents WHERE service_key = ?", serviceKey);
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "/history", "/assign", "/transfer", "/acknowledge", "/resolve"})
  void requiresAuthenticationForEveryIncidentEndpoint(String suffix) throws Exception {
    var request =
        suffix.isEmpty() || suffix.equals("/history") ? get(path(suffix)) : post(path(suffix));

    mvc.perform(request.header("X-Actor-Key", "oncall-01"))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));

    assertUnchanged("OPEN", null, 0, 0);
  }

  @Test
  void rejectsInvalidAndDuplicateCredentials() throws Exception {
    for (var request :
        new MockHttpServletRequestBuilder[] {
          get(path("")).header("Authorization", "Bearer wrong"),
          get(path("")).header("Authorization", "Bearer " + FIRST, "Bearer " + SECOND),
          get(path("")).header("Authorization", "Basic " + FIRST)
        }) {
      mvc.perform(request).andExpect(status().isUnauthorized());
    }

    assertUnchanged("OPEN", null, 0, 0);
  }

  @Test
  void permitsAuthenticatedReadAndSelfAssignmentOnly() throws Exception {
    mvc.perform(auth(get(path("")), SECOND))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.incidentId").value(id));

    mvc.perform(
            auth(post(path("/assign")), SECOND)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"assigneeKey\":\"oncall-01\"}"))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("FORBIDDEN"));

    assertUnchanged("OPEN", null, 0, 0);

    mvc.perform(
            auth(post(path("/assign")), FIRST)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"assigneeKey\":\"oncall-01\"}"))
        .andExpect(status().isOk());

    assertUnchanged("OPEN", "oncall-01", 1, 1);
  }

  @ParameterizedTest
  @ValueSource(strings = {"/assign", "/transfer", "/acknowledge", "/resolve"})
  void anotherOperatorCannotMutateOrImpersonateOwner(String suffix) throws Exception {
    statuses.assign(id, "oncall-01");

    mvc.perform(
            auth(post(path(suffix)), SECOND)
                .header("X-Actor-Key", "oncall-01")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {
                      "assigneeKey":"oncall-02",
                      "currentAssignee":"oncall-01",
                      "nextAssignee":"oncall-02"
                    }
                    """))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("FORBIDDEN"));

    assertUnchanged("OPEN", "oncall-01", 1, 1);
  }

  @Test
  void recordsVerifiedActorAndChecksOwnerOnIdempotentReplay() throws Exception {
    statuses.assign(id, "oncall-01");

    mvc.perform(
            auth(post(path("/transfer")), FIRST)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {
                      "currentAssignee":"forged",
                      "nextAssignee":"oncall-02"
                    }
                    """))
        .andExpect(status().isOk());

    mvc.perform(auth(post(path("/acknowledge")), SECOND)).andExpect(status().isOk());

    mvc.perform(auth(post(path("/acknowledge")), FIRST)).andExpect(status().isForbidden());

    mvc.perform(auth(post(path("/resolve")), SECOND)).andExpect(status().isOk());

    mvc.perform(auth(post(path("/resolve")), SECOND)).andExpect(status().isOk());

    mvc.perform(auth(post(path("/resolve")), FIRST)).andExpect(status().isForbidden());

    assertUnchanged("RESOLVED", "oncall-02", 4, 2);

    assertEquals(
        List.of("oncall-01", "oncall-01", "oncall-02", "oncall-02"),
        jdbc.queryForList(
            """
            SELECT actor_key FROM incident_history
            WHERE incident_id=? ORDER BY id
            """,
            String.class,
            id));

    mvc.perform(auth(get(path("/history")), FIRST))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[1].actorKey").value("oncall-01"));
  }

  @Test
  void rejectsUnknownTransferTargetAndInvalidStateWithoutSideEffects() throws Exception {
    statuses.assign(id, "oncall-01");

    mvc.perform(
            auth(post(path("/transfer")), FIRST)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"nextAssignee\":\"oncall-99\"}"))
        .andExpect(status().isBadRequest());

    mvc.perform(auth(post(path("/resolve")), FIRST))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("INCIDENT_STATUS_CONFLICT"));

    assertUnchanged("OPEN", "oncall-01", 1, 1);
  }

  @Test
  void transferAndAcknowledgeCannotBothSucceedWithThePreviousOwner() throws Exception {
    statuses.assign(id, "oncall-01");

    var start = new CountDownLatch(1);

    try (var workers = Executors.newFixedThreadPool(2)) {
      var transfer =
          workers.submit(
              () -> attempt(start, () -> statuses.transfer(id, "oncall-01", "oncall-02")));

      var acknowledge =
          workers.submit(() -> attempt(start, () -> statuses.acknowledge(id, "oncall-01")));

      start.countDown();

      assertEquals(
          1,
          (transfer.get(10, TimeUnit.SECONDS) ? 1 : 0)
              + (acknowledge.get(10, TimeUnit.SECONDS) ? 1 : 0));
    }

    var row = jdbc.queryForMap("SELECT status,assignee_key FROM incidents WHERE id=?", id);

    if (row.get("status").equals("OPEN")) {
      assertUnchanged("OPEN", "oncall-02", 2, 2);
    } else {
      assertUnchanged("ACKNOWLEDGED", "oncall-01", 2, 1);
    }
  }

  @Test
  void listsOnlyOldestFiftyMatchingIncidents() throws Exception {
    for (int i = 0; i < 51; i++) {
      jdbc.update(
          """
          INSERT INTO incidents(service_key, title, status, created_at)
          VALUES (?, ?, 'OPEN', '2000-01-01')
          """,
          serviceKey,
          "list-" + i);
    }
    statuses.assign(id, "oncall-01");
    statuses.acknowledge(id, "oncall-01");
    mvc.perform(get("/api/incidents")).andExpect(status().isUnauthorized());
    mvc.perform(auth(get("/api/incidents?status=OPEN&unassigned=true"), FIRST))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.length()").value(50))
        .andExpect(jsonPath("$[0].title").value("list-0"))
        .andExpect(jsonPath("$[49].title").value("list-49"));
    Long cursor =
        jdbc.queryForObject(
            "SELECT id FROM incidents WHERE service_key = ? AND title = 'list-49'",
            Long.class,
            serviceKey);
    mvc.perform(auth(get("/api/incidents?status=OPEN&unassigned=true&afterId=" + cursor), FIRST))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.length()").value(1))
        .andExpect(jsonPath("$[0].title").value("list-50"));
    mvc.perform(auth(get("/api/incidents?afterId=" + cursor), FIRST))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].title").value("list-50"))
        .andExpect(jsonPath("$[1].incidentId").value(id));
    mvc.perform(auth(get("/api/incidents?afterId=-1"), FIRST)).andExpect(status().isBadRequest());
    mvc.perform(auth(get("/api/incidents?status=ACKNOWLEDGED&unassigned=false"), FIRST))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[*].incidentId", org.hamcrest.Matchers.hasItem((int) id)));
    mvc.perform(auth(get("/api/incidents?status=ACKNOWLEDGED&unassigned=true"), FIRST))
        .andExpect(status().isOk())
        .andExpect(
            jsonPath(
                "$[*].incidentId",
                org.hamcrest.Matchers.not(org.hamcrest.Matchers.hasItem((int) id))));
  }

  private void transferToSecond() {
    statuses.assign(id, "oncall-01");
    statuses.transfer(id, "oncall-01", "oncall-02");
  }

  private org.springframework.test.web.servlet.ResultActions replayTransfer() throws Exception {
    return mvc.perform(
        auth(post(path("/transfer")), FIRST)
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"nextAssignee\":\"oncall-02\"}"));
  }

  @Test
  void repeatsTransferWithoutAddingHistory() throws Exception {
    transferToSecond();
    replayTransfer()
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.assigneeKey").value("oncall-02"));
    assertUnchanged("OPEN", "oncall-02", 2, 2);
  }

  @Test
  void rejectsOldTransferAfterNextHandoff() throws Exception {
    transferToSecond();
    statuses.transfer(id, "oncall-02", "oncall-03");
    replayTransfer().andExpect(status().isForbidden());
    assertUnchanged("OPEN", "oncall-03", 3, 3);
  }

  @Test
  void repeatedTransfersKeepOneTransferNotification() throws Exception {
    transferToSecond();
    replayTransfer().andExpect(status().isOk());
    replayTransfer().andExpect(status().isOk());
    assertUnchanged("OPEN", "oncall-02", 2, 2);
  }

  private boolean attempt(CountDownLatch start, Runnable action) throws Exception {
    assertTrue(start.await(5, TimeUnit.SECONDS));

    try {
      action.run();
      return true;
    } catch (IncidentAccessDeniedException | IncidentStatusConflictException expected) {
      return false;
    }
  }

  private String path(String suffix) {
    return "/api/incidents/" + id + suffix;
  }

  private MockHttpServletRequestBuilder auth(MockHttpServletRequestBuilder request, String token) {
    return request.header("Authorization", "Bearer " + token);
  }

  private void assertUnchanged(String status, String owner, int history, int notifications) {
    var row = jdbc.queryForMap("SELECT status,assignee_key FROM incidents WHERE id=?", id);

    assertEquals(status, row.get("status"));
    assertEquals(owner, row.get("assignee_key"));

    assertEquals(
        history,
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM incident_history WHERE incident_id=?", Integer.class, id));

    assertEquals(
        notifications,
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM incident_notifications WHERE incident_id=?", Integer.class, id));
  }
}
