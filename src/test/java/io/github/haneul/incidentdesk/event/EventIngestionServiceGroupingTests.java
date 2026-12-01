package io.github.haneul.incidentdesk.event;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.haneul.incidentdesk.incident.IncidentAccessDeniedException;
import io.github.haneul.incidentdesk.incident.IncidentStatusConflictException;
import io.github.haneul.incidentdesk.incident.IncidentStatusService;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.NONE,
    properties = {
      "spring.datasource.url=jdbc:mysql://127.0.0.1:${INCIDENT_TEST_DB_PORT:3306}/incident_desk_test",
      "spring.datasource.username=incident_app",
      "spring.datasource.password=${DB_PASSWORD}",
      "spring.jpa.hibernate.ddl-auto=validate"
    })
class EventIngestionServiceGroupingTests {

  private static final String INCIDENT_KEY = "payment-approval-failure";

  private static final String FIRST_TITLE = "Payment approval failed";

  private static final String SECOND_TITLE = "Payment approval is still failing";

  @Autowired private EventIngestionService eventIngestionService;

  @Autowired private JdbcTemplate jdbcTemplate;

  @Autowired private IncidentStatusService incidentStatusService;

  private String serviceKey;

  @BeforeEach
  void prepareTest() {
    assertEquals(
        "incident_desk_test", jdbcTemplate.queryForObject("SELECT DATABASE()", String.class));

    assertFalse(TransactionSynchronizationManager.isActualTransactionActive());

    serviceKey = "group-test-" + UUID.randomUUID();
    assertCounts(0, 0);
  }

  @AfterEach
  void cleanUp() {
    if (serviceKey == null) {
      return;
    }

    jdbcTemplate.update("DELETE FROM events WHERE service_key = ?", serviceKey);

    jdbcTemplate.update("DELETE FROM incidents WHERE service_key = ?", serviceKey);
  }

  @Test
  void connectsDifferentEventsToSameOpenIncident() {
    var first = receive(FIRST_TITLE, "evt-001");
    var second = receive(SECOND_TITLE, "evt-002");

    assertTrue(first.created());
    assertTrue(first.incidentCreated());
    assertTrue(second.created());
    assertFalse(second.incidentCreated());

    assertEquals(first.receipt().incidentId(), second.receipt().incidentId());

    assertNotEquals(first.receipt().eventId(), second.receipt().eventId());

    assertEquals(
        FIRST_TITLE,
        jdbcTemplate.queryForObject(
            "SELECT title FROM incidents WHERE id = ?",
            String.class,
            first.receipt().incidentId()));

    assertEquals(
        SECOND_TITLE,
        jdbcTemplate.queryForObject(
            "SELECT title FROM events WHERE id = ?", String.class, second.receipt().eventId()));

    assertEquals(
        INCIDENT_KEY,
        jdbcTemplate.queryForObject(
            "SELECT incident_key FROM events WHERE id = ?",
            String.class,
            second.receipt().eventId()));

    assertCounts(1, 2);
  }

  @Test
  void groupsAlertsUntilTheIncidentIsResolved() {
    var first = receive(FIRST_TITLE, "evt-001");
    Long id = first.receipt().incidentId();
    incidentStatusService.assign(id, "oncall-01");
    incidentStatusService.acknowledge(id, "oncall-01");

    var repeated = receive(SECOND_TITLE, "evt-002");

    assertTrue(repeated.created());
    assertFalse(repeated.incidentCreated());
    assertEquals(id, repeated.receipt().incidentId());
    assertEquals("ACKNOWLEDGED", repeated.receipt().status());
    assertCounts(1, 2);

    var owner =
        jdbcTemplate.queryForObject(
            "SELECT assignee_key FROM incidents WHERE id = ?", String.class, id);
    assertEquals("oncall-01", owner);
    assertEquals(
        2,
        jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM incident_history WHERE incident_id = ?", Integer.class, id));

    incidentStatusService.resolve(id, "oncall-01");
    var recurrence = receive(SECOND_TITLE, "evt-003");

    assertTrue(recurrence.created());
    assertTrue(recurrence.incidentCreated());
    assertNotEquals(id, recurrence.receipt().incidentId());
    assertEquals("OPEN", recurrence.receipt().status());
    assertCounts(2, 3);
  }

  @Test
  void reusesSameEventWithinGroup() {
    var first = receive(FIRST_TITLE, "evt-001");
    var replay = receive(FIRST_TITLE, "evt-001");

    assertFalse(replay.created());
    assertFalse(replay.incidentCreated());
    assertEquals(first.receipt(), replay.receipt());

    assertCounts(1, 1);
  }

  @Test
  void rejectsChangedIncidentKeyForSameExternalEvent() {
    receive(FIRST_TITLE, "evt-001");

    assertThrows(
        EventIdConflictException.class,
        () ->
            eventIngestionService.receive(
                serviceKey, FIRST_TITLE, "evt-001", "database-connection-failure"));

    assertCounts(1, 1);
  }

  @Test
  void groupsNewEventsWithoutExternalEventId() {
    var first = receive(FIRST_TITLE, null);
    var second = receive(SECOND_TITLE, null);

    assertTrue(first.created());
    assertTrue(first.incidentCreated());
    assertTrue(second.created());
    assertFalse(second.incidentCreated());

    assertEquals(first.receipt().incidentId(), second.receipt().incidentId());

    assertNotEquals(first.receipt().eventId(), second.receipt().eventId());

    assertCounts(1, 2);
  }

  @Test
  void preservesFirstAssigneeAfterRetryConflictAndAnotherAlert() {
    var first = receive(FIRST_TITLE, "evt-001");
    Long incidentId = first.receipt().incidentId();

    incidentStatusService.assign(incidentId, "oncall-01");
    incidentStatusService.assign(incidentId, "oncall-01");

    assertThrows(
        IncidentAccessDeniedException.class,
        () -> incidentStatusService.assign(incidentId, "oncall-02"));

    var second = receive(SECOND_TITLE, "evt-002");

    assertEquals(incidentId, second.receipt().incidentId());

    assertFalse(second.incidentCreated());

    var incident =
        jdbcTemplate.queryForMap(
            "SELECT status, assignee_key FROM incidents WHERE id = ?", incidentId);

    assertEquals("OPEN", incident.get("status"));
    assertEquals("oncall-01", incident.get("assignee_key"));
    assertCounts(1, 2);

    var notification =
        jdbcTemplate.queryForMap(
            """
            SELECT notification_type, recipient_key, status, attempt_count
            FROM incident_notifications
            WHERE incident_id = ?
            """,
            incidentId);

    assertEquals("ASSIGNED", notification.get("notification_type"));
    assertEquals("oncall-01", notification.get("recipient_key"));
    assertEquals("PENDING", notification.get("status"));
    assertEquals(0, notification.get("attempt_count"));
  }

  @Test
  void transfersOpenIncidentAndPreservesAssigneeAfterConflicts() {
    Long incidentId = receive(FIRST_TITLE, "evt-001").receipt().incidentId();

    incidentStatusService.assign(incidentId, "oncall-01");
    incidentStatusService.transfer(incidentId, "oncall-01", "oncall-02");

    incidentStatusService.transfer(incidentId, "oncall-01", "oncall-02");

    assertEquals("ACKNOWLEDGED", incidentStatusService.acknowledge(incidentId, "oncall-02"));

    assertThrows(
        IncidentStatusConflictException.class,
        () -> incidentStatusService.transfer(incidentId, "oncall-02", "oncall-01"));

    var incident =
        jdbcTemplate.queryForMap(
            "SELECT status, assignee_key FROM incidents WHERE id = ?", incidentId);

    assertEquals("ACKNOWLEDGED", incident.get("status"));
    assertEquals("oncall-02", incident.get("assignee_key"));

    var notifications =
        jdbcTemplate.queryForList(
            """
            SELECT notification_type, recipient_key, status, attempt_count
            FROM incident_notifications
            WHERE incident_id = ?
            ORDER BY id
            """,
            incidentId);

    assertEquals(2, notifications.size());

    var assigned = notifications.get(0);
    assertEquals("ASSIGNED", assigned.get("notification_type"));
    assertEquals("oncall-01", assigned.get("recipient_key"));
    assertEquals("PENDING", assigned.get("status"));
    assertEquals(0, assigned.get("attempt_count"));

    var transferred = notifications.get(1);
    assertEquals("TRANSFERRED", transferred.get("notification_type"));
    assertEquals("oncall-02", transferred.get("recipient_key"));
    assertEquals("PENDING", transferred.get("status"));
    assertEquals(0, transferred.get("attempt_count"));
  }

  @Test
  void recordsOnlySuccessfulChangesInIncidentHistory() {
    Long incidentId = receive(FIRST_TITLE, "evt-001").receipt().incidentId();

    incidentStatusService.assign(incidentId, "oncall-01");
    incidentStatusService.assign(incidentId, "oncall-01");

    incidentStatusService.transfer(incidentId, "oncall-01", "oncall-02");

    incidentStatusService.transfer(incidentId, "oncall-01", "oncall-02");

    incidentStatusService.acknowledge(incidentId, "oncall-02");
    incidentStatusService.acknowledge(incidentId, "oncall-02");

    incidentStatusService.resolve(incidentId, "oncall-02");
    incidentStatusService.resolve(incidentId, "oncall-02");

    var history =
        jdbcTemplate.queryForList(
            """
            SELECT action_type, previous_assignee_key, new_assignee_key
            FROM incident_history
            WHERE incident_id = ?
            ORDER BY id
            """,
            incidentId);

    assertEquals(4, history.size());

    var assigned = history.get(0);
    assertEquals("ASSIGNED", assigned.get("action_type"));
    assertEquals(null, assigned.get("previous_assignee_key"));
    assertEquals("oncall-01", assigned.get("new_assignee_key"));

    var transferred = history.get(1);
    assertEquals("TRANSFERRED", transferred.get("action_type"));
    assertEquals("oncall-01", transferred.get("previous_assignee_key"));
    assertEquals("oncall-02", transferred.get("new_assignee_key"));

    var acknowledged = history.get(2);
    assertEquals("ACKNOWLEDGED", acknowledged.get("action_type"));
    assertEquals(null, acknowledged.get("previous_assignee_key"));
    assertEquals(null, acknowledged.get("new_assignee_key"));

    var resolved = history.get(3);
    assertEquals("RESOLVED", resolved.get("action_type"));
    assertEquals(null, resolved.get("previous_assignee_key"));
    assertEquals(null, resolved.get("new_assignee_key"));
  }

  private EventIngestionService.Result receive(String title, String externalEventId) {
    return eventIngestionService.receive(serviceKey, title, externalEventId, INCIDENT_KEY);
  }

  private void assertCounts(long expectedIncidents, long expectedEvents) {
    assertEquals(
        expectedIncidents,
        jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM incidents WHERE service_key = ?", Long.class, serviceKey));

    assertEquals(
        expectedEvents,
        jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM events WHERE service_key = ?", Long.class, serviceKey));
  }
}
