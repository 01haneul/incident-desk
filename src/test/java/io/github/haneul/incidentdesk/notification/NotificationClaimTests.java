package io.github.haneul.incidentdesk.notification;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import io.github.haneul.incidentdesk.event.EventIngestionService;
import io.github.haneul.incidentdesk.incident.IncidentStatusService;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.NONE,
    properties = {
      "spring.datasource.url=jdbc:mysql://127.0.0.1:${INCIDENT_TEST_DB_PORT:3306}/incident_desk_test",
      "spring.datasource.password=${DB_PASSWORD}",
      "spring.jpa.hibernate.ddl-auto=validate",
      "incident.notification.scheduling-enabled=false"
    })
class NotificationClaimTests {

  @Autowired JdbcTemplate jdbc;
  @Autowired EventIngestionService ingestion;
  @Autowired IncidentStatusService statuses;
  @Autowired NotificationDispatcher dispatcher;
  @Autowired PlatformTransactionManager transactions;

  @MockitoSpyBean NotificationStore store;
  @MockitoBean NotificationSender sender;

  private String key;
  private long incidentId;
  private long notificationId;

  @BeforeEach
  void prepare() {
    assertEquals("incident_desk_test", jdbc.queryForObject("SELECT DATABASE()", String.class));

    assertEquals(
        0L,
        jdbc.queryForObject(
            """
            SELECT COUNT(*) FROM incident_notifications
            WHERE status IN ('PENDING','PROCESSING')
            """,
            Long.class));

    key = "claim-" + UUID.randomUUID();

    incidentId =
        ingestion.receive(key, "Notification claim test", "evt-1", "claim").receipt().incidentId();

    statuses.assign(incidentId, "oncall-01");

    notificationId =
        jdbc.queryForObject(
            """
        SELECT id FROM incident_notifications
        WHERE incident_id=?
        """,
            Long.class,
            incidentId);
  }

  @AfterEach
  void cleanup() {
    jdbc.update("DELETE FROM events WHERE service_key=?", key);
    jdbc.update("DELETE FROM incidents WHERE service_key=?", key);
  }

  @Test
  void commitsClaimAndReleasesRowLockBeforeHttp() {
    // 별도 트랜잭션에서 NOWAIT 잠금 획득을 확인한다.
    doAnswer(
            invocation -> {
              assertFalse(TransactionSynchronizationManager.isActualTransactionActive());

              assertEquals(
                  "PROCESSING",
                  jdbc.queryForObject(
                      "SELECT status FROM incident_notifications WHERE id=?",
                      String.class,
                      notificationId));

              assertEquals(1, attempts());

              // 別のトランザクションでロック取得を確認する。
              Long lockedId =
                  new TransactionTemplate(transactions)
                      .execute(
                          status ->
                              jdbc.queryForObject(
                                  """
              SELECT id FROM incident_notifications
              WHERE id=? FOR UPDATE NOWAIT
              """,
                                  Long.class,
                                  notificationId));

              assertEquals(notificationId, lockedId);
              return null;
            })
        .when(sender)
        .send(notificationId, incidentId, "oncall-01", NotificationType.ASSIGNED);

    assertTrue(dispatcher.dispatchOne());
    assertState("SENT", 1);
  }

  @Test
  void catchesUnexpectedRuntimeFailureAndStopsAtThreeClaimAttempts() {
    doThrow(new UnsupportedOperationException("private receiver detail"))
        .when(sender)
        .send(notificationId, incidentId, "oncall-01", NotificationType.ASSIGNED);

    for (int attempt = 1; attempt <= 3; attempt++) {
      assertTrue(dispatcher.dispatchOne());

      assertState(attempt < 3 ? "PENDING" : "FAILED", attempt);

      assertFalse(dispatcher.dispatchOne());

      assertEquals(
          "UnsupportedOperationException",
          jdbc.queryForObject(
              """
              SELECT last_error_code
              FROM incident_notifications WHERE id=?
              """,
              String.class,
              notificationId));

      makeDue();
    }

    assertFalse(dispatcher.dispatchOne());

    verify(sender, times(3))
        .send(notificationId, incidentId, "oncall-01", NotificationType.ASSIGNED);
  }

  @Test
  void recoversAbandonedClaimAndRejectsOldWorkerResults() {
    var old = store.claimDue().orElseThrow();

    assertState("PROCESSING", 1);
    assertTrue(store.claimDue().isEmpty());

    expireLease();
    assertFalse(store.markSent(old));

    var current = store.claimDue().orElseThrow();

    assertNotEquals(old.token(), current.token());
    assertState("PROCESSING", 2);

    assertFalse(store.markSent(old));
    assertFalse(store.markFailedAttempt(old, "STALE_FAILURE"));

    assertTrue(store.markSent(current));
    assertState("SENT", 2);

    verifyNoInteractions(sender);
  }

  @Test
  void crashOnLastAttemptBecomesTerminalAfterLeaseExpiry() {
    for (int attempt = 1; attempt <= 3; attempt++) {
      assertEquals(attempt, store.claimDue().orElseThrow().attempt());

      expireLease();
    }

    assertTrue(store.claimDue().isEmpty());
    assertState("FAILED", 3);
    verifyNoInteractions(sender);
  }

  @Test
  void concurrentWorkersCannotClaimTheSameDueNotification() throws Exception {
    var start = new CountDownLatch(1);

    try (var workers = Executors.newFixedThreadPool(2)) {
      var first =
          workers.submit(
              () -> {
                assertTrue(start.await(5, TimeUnit.SECONDS));
                return store.claimDue();
              });

      var second =
          workers.submit(
              () -> {
                assertTrue(start.await(5, TimeUnit.SECONDS));
                return store.claimDue();
              });

      start.countDown();

      int claims =
          (first.get(10, TimeUnit.SECONDS).isPresent() ? 1 : 0)
              + (second.get(10, TimeUnit.SECONDS).isPresent() ? 1 : 0);

      assertEquals(1, claims);
    }

    assertState("PROCESSING", 1);
  }

  @Test
  void delayedResultWriteCanRedeliverButUsesTheSameReceiverKey() {
    // 수신자의 중복 제거 계약을 모델링하는 테스트 대역이다.
    Set<Long> receiverInbox = ConcurrentHashMap.newKeySet();
    var deliveries = new AtomicInteger();

    doAnswer(
            invocation -> {
              assertEquals(notificationId, invocation.<Long>getArgument(0));

              if (receiverInbox.add(invocation.getArgument(0))) {
                deliveries.incrementAndGet();
              }

              return null;
            })
        .when(sender)
        .send(notificationId, incidentId, "oncall-01", NotificationType.ASSIGNED);

    doThrow(new DataAccessResourceFailureException("simulated DB outage"))
        .doCallRealMethod()
        .when(store)
        .markSent(any());

    assertThrows(DataAccessResourceFailureException.class, () -> dispatcher.dispatchOne());

    assertState("PROCESSING", 1);

    expireLease();

    assertTrue(dispatcher.dispatchOne());
    assertState("SENT", 2);

    verify(sender, times(2))
        .send(notificationId, incidentId, "oncall-01", NotificationType.ASSIGNED);

    assertEquals(1, deliveries.get());
  }

  @Test
  void refusesCallerTransactionSoHttpCannotJoinAnOuterLockScope() {
    assertThrows(
        org.springframework.transaction.IllegalTransactionStateException.class,
        () ->
            new TransactionTemplate(transactions)
                .executeWithoutResult(status -> dispatcher.dispatchOne()));

    assertState("PENDING", 0);
    verifyNoInteractions(sender);
  }

  @Test
  void skipsLockedNotificationAndClaimsAnotherDueRow() throws Exception {
    jdbc.update(
        """
        INSERT INTO incident_notifications
            (incident_id,recipient_key,notification_type,
             status,attempt_count,next_attempt_at,created_at)
        VALUES
            (?,'oncall-02','TRANSFERRED','PENDING',0,
             UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))
        """,
        incidentId);

    long secondId =
        jdbc.queryForObject(
            """
        SELECT MAX(id) FROM incident_notifications
        WHERE incident_id=?
        """,
            Long.class,
            incidentId);

    var locked = new CountDownLatch(1);
    var release = new CountDownLatch(1);

    try (var workers = Executors.newFixedThreadPool(2)) {
      var holder =
          workers.submit(
              () ->
                  new TransactionTemplate(transactions)
                      .executeWithoutResult(
                          status -> {
                            jdbc.queryForObject(
                                """
                    SELECT id FROM incident_notifications
                    WHERE id=? FOR UPDATE
                    """,
                                Long.class,
                                notificationId);

                            locked.countDown();

                            try {
                              assertTrue(release.await(10, TimeUnit.SECONDS));
                            } catch (InterruptedException exception) {
                              Thread.currentThread().interrupt();
                              throw new IllegalStateException(exception);
                            }
                          }));

      try {
        assertTrue(locked.await(5, TimeUnit.SECONDS));

        var claiming = workers.submit(() -> store.claimDue());

        assertEquals(secondId, claiming.get(3, TimeUnit.SECONDS).orElseThrow().id());
      } finally {
        release.countDown();
      }

      holder.get(5, TimeUnit.SECONDS);
    }

    assertEquals(0, attempts());
  }

  private void makeDue() {
    jdbc.update(
        """
        UPDATE incident_notifications
        SET next_attempt_at=UTC_TIMESTAMP(6)
        WHERE id=?
        """,
        notificationId);
  }

  private void expireLease() {
    jdbc.update(
        """
        UPDATE incident_notifications
        SET lease_until=TIMESTAMPADD(
            SECOND,-1,UTC_TIMESTAMP(6))
        WHERE id=?
        """,
        notificationId);
  }

  private int attempts() {
    return jdbc.queryForObject(
        """
        SELECT attempt_count FROM incident_notifications
        WHERE id=?
        """,
        Integer.class,
        notificationId);
  }

  private void assertState(String expected, int attempts) {
    var row =
        jdbc.queryForMap(
            """
        SELECT status,attempt_count,claim_token,lease_until
        FROM incident_notifications WHERE id=?
        """,
            notificationId);

    assertEquals(expected, row.get("status"));
    assertEquals(attempts, row.get("attempt_count"));

    if (!expected.equals("PROCESSING")) {
      assertNull(row.get("claim_token"));
      assertNull(row.get("lease_until"));
    }
  }
}
