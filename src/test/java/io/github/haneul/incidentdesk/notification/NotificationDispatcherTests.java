package io.github.haneul.incidentdesk.notification;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import io.github.haneul.incidentdesk.event.EventIngestionService;
import io.github.haneul.incidentdesk.incident.IncidentStatusService;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.NONE,
    properties = {
      "spring.datasource.url=jdbc:mysql://127.0.0.1:${INCIDENT_TEST_DB_PORT:3306}/incident_desk_test",
      "spring.datasource.username=incident_app",
      "spring.datasource.password=${DB_PASSWORD}",
      "spring.jpa.hibernate.ddl-auto=validate",
      "incident.notification.scheduling-enabled=false"
    })
class NotificationDispatcherTests {

  @Autowired private JdbcTemplate jdbc;
  @Autowired private EventIngestionService ingestionService;
  @Autowired private IncidentStatusService statusService;
  @Autowired private NotificationDispatcher dispatcher;

  @MockitoBean private NotificationSender sender;

  @Test
  void rejectsInvalidNotificationType() {
    String serviceKey = "check-" + UUID.randomUUID();
    try {
      long id =
          ingestionService.receive(serviceKey, "Check", "evt-1", "check").receipt().incidentId();
      statusService.assign(id, "oncall-01");
      var failure =
          org.junit.jupiter.api.Assertions.assertThrows(
              org.springframework.dao.DataAccessException.class,
              () ->
                  jdbc.update(
                      "UPDATE incident_notifications SET notification_type='invalid' WHERE"
                          + " incident_id=?",
                      id));
      var cause =
          org.junit.jupiter.api.Assertions.assertInstanceOf(
              java.sql.SQLException.class, failure.getMostSpecificCause());
      assertEquals(3819, cause.getErrorCode());
      assertTrue(cause.getMessage().contains("chk_notification_type"));
    } finally {
      jdbc.update("DELETE FROM events WHERE service_key = ?", serviceKey);
      jdbc.update("DELETE FROM incidents WHERE service_key = ?", serviceKey);
    }
  }

  @Test
  void processesOnlyTheConfiguredBatch() {
    String serviceKey = "batch-" + UUID.randomUUID();
    try {
      for (int i = 0; i < 3; i++) {
        long id =
            ingestionService
                .receive(serviceKey, "Batch", "evt-" + i, "key-" + i)
                .receipt()
                .incidentId();
        statusService.assign(id, "oncall-01");
      }
      new NotificationScheduler(dispatcher, 2).dispatchNextNotification();
      assertEquals(
          2,
          jdbc.queryForObject(
              """
              SELECT COUNT(*) FROM incident_notifications n
              JOIN incidents i ON i.id = n.incident_id
              WHERE i.service_key = ? AND n.status = 'SENT'
              """,
              Integer.class,
              serviceKey));
    } finally {
      jdbc.update("DELETE FROM events WHERE service_key = ?", serviceKey);
      jdbc.update("DELETE FROM incidents WHERE service_key = ?", serviceKey);
    }
  }

  @Test
  void retriesSameNotificationWhenDueAndMarksItSent() {
    assertEquals("incident_desk_test", jdbc.queryForObject("SELECT DATABASE()", String.class));

    assertEquals(
        0L,
        jdbc.queryForObject(
            """
            SELECT COUNT(*) FROM incident_notifications
            WHERE status IN ('PENDING', 'PROCESSING')
            """,
            Long.class),
        "테스트 DB에 이전 PENDING/PROCESSING 알림이 남아 있습니다.");

    String serviceKey = "dispatch-test-" + UUID.randomUUID();

    try {
      long incidentId =
          ingestionService
              .receive(serviceKey, "Dispatch retry test", "evt-001", "dispatch-check")
              .receipt()
              .incidentId();

      statusService.assign(incidentId, "oncall-01");

      long notificationId =
          jdbc.queryForObject(
              """
              SELECT id FROM incident_notifications
              WHERE incident_id = ?
              """,
              Long.class,
              incidentId);

      doThrow(new IllegalStateException("TEST_RECEIVER_UNAVAILABLE"))
          .doNothing()
          .when(sender)
          .send(notificationId, incidentId, "oncall-01", NotificationType.ASSIGNED);

      assertTrue(dispatcher.dispatchOne());
      assertState(notificationId, "PENDING", 1);

      assertEquals(
          1L,
          jdbc.queryForObject(
              """
              SELECT COUNT(*) FROM incident_notifications
              WHERE id = ?
                AND next_attempt_at > UTC_TIMESTAMP(6)
              """,
              Long.class,
              notificationId));

      assertFalse(dispatcher.dispatchOne());

      verify(sender).send(notificationId, incidentId, "oncall-01", NotificationType.ASSIGNED);

      jdbc.update(
          """
          UPDATE incident_notifications
          SET next_attempt_at = UTC_TIMESTAMP(6)
          WHERE id = ?
          """,
          notificationId);

      assertTrue(dispatcher.dispatchOne());
      assertState(notificationId, "SENT", 2);

      assertFalse(dispatcher.dispatchOne());

      verify(sender, times(2))
          .send(notificationId, incidentId, "oncall-01", NotificationType.ASSIGNED);
    } finally {
      jdbc.update("DELETE FROM events WHERE service_key = ?", serviceKey);
      jdbc.update("DELETE FROM incidents WHERE service_key = ?", serviceKey);
    }
  }

  @Test
  void stopsAfterThreeFailedAttempts() {
    assertEquals("incident_desk_test", jdbc.queryForObject("SELECT DATABASE()", String.class));

    assertEquals(
        0L,
        jdbc.queryForObject(
            """
            SELECT COUNT(*) FROM incident_notifications
            WHERE status IN ('PENDING', 'PROCESSING')
            """,
            Long.class),
        "테스트 DB에 이전 PENDING/PROCESSING 알림이 남아 있습니다.");

    String serviceKey = "dispatch-limit-" + UUID.randomUUID();

    try {
      long incidentId =
          ingestionService
              .receive(serviceKey, "Retry limit check", "evt-001", "retry-limit")
              .receipt()
              .incidentId();

      statusService.assign(incidentId, "oncall-01");

      long notificationId =
          jdbc.queryForObject(
              """
              SELECT id FROM incident_notifications
              WHERE incident_id = ?
              """,
              Long.class,
              incidentId);

      doThrow(new IllegalStateException("TEST_RECEIVER_UNAVAILABLE"))
          .when(sender)
          .send(notificationId, incidentId, "oncall-01", NotificationType.ASSIGNED);

      for (int attempt = 1; attempt <= 3; attempt++) {
        assertTrue(dispatcher.dispatchOne());

        assertState(notificationId, attempt < 3 ? "PENDING" : "FAILED", attempt);

        jdbc.update(
            """
            UPDATE incident_notifications
            SET next_attempt_at = UTC_TIMESTAMP(6)
            WHERE id = ?
            """,
            notificationId);
      }

      assertFalse(dispatcher.dispatchOne());

      verify(sender, times(3))
          .send(notificationId, incidentId, "oncall-01", NotificationType.ASSIGNED);
    } finally {
      jdbc.update("DELETE FROM events WHERE service_key = ?", serviceKey);
      jdbc.update("DELETE FROM incidents WHERE service_key = ?", serviceKey);
    }
  }

  private void assertState(long notificationId, String status, int attempts) {
    var row =
        jdbc.queryForMap(
            """
            SELECT status, attempt_count
            FROM incident_notifications
            WHERE id = ?
            """,
            notificationId);

    assertEquals(status, row.get("status"));
    assertEquals(attempts, row.get("attempt_count"));
  }
}
