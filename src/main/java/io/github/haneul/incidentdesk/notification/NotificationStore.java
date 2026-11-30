package io.github.haneul.incidentdesk.notification;

import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class NotificationStore {

  public static final int MAX_ATTEMPTS = 3;

  private final JdbcTemplate jdbc;
  private final int leaseSeconds;
  private final int retryDelaySeconds;

  public NotificationStore(
      JdbcTemplate jdbc,
      @Value("${incident.notification.lease-seconds:30}") int leaseSeconds,
      @Value("${incident.notification.retry-delay-seconds:30}") int retryDelaySeconds) {
    if (leaseSeconds < 1 || retryDelaySeconds < 1) {
      throw new IllegalArgumentException("알림 선점 및 재시도 시간은 양수여야 합니다.");
    }

    this.jdbc = jdbc;
    this.leaseSeconds = leaseSeconds;
    this.retryDelaySeconds = retryDelaySeconds;
  }

  @Transactional
  public Optional<NotificationClaim> claimDue() {
    var due =
        jdbc.query(
            """
        SELECT id, incident_id, recipient_key,
               notification_type, attempt_count
        FROM incident_notifications
        WHERE (
            (status = 'PENDING'
             AND next_attempt_at <= UTC_TIMESTAMP(6))
            OR
            (status = 'PROCESSING'
             AND lease_until <= UTC_TIMESTAMP(6))
        )
        ORDER BY next_attempt_at, id
        LIMIT 1 FOR UPDATE SKIP LOCKED
        """,
            (rs, rowNum) ->
                new NotificationClaim(
                    rs.getLong("id"),
                    rs.getLong("incident_id"),
                    rs.getString("recipient_key"),
                    NotificationType.valueOf(rs.getString("notification_type")),
                    rs.getInt("attempt_count") + 1,
                    UUID.randomUUID().toString()));

    if (due.isEmpty()) {
      return Optional.empty();
    }

    var claim = due.getFirst();

    if (claim.attempt() > MAX_ATTEMPTS) {
      jdbc.update(
          """
          UPDATE incident_notifications
          SET status = 'FAILED',
              claim_token = NULL,
              lease_until = NULL,
              last_error_code = 'ATTEMPT_LIMIT_REACHED'
          WHERE id = ?
          """,
          claim.id());

      return Optional.empty();
    }

    jdbc.update(
        """
        UPDATE incident_notifications
        SET status = 'PROCESSING',
            attempt_count = ?,
            claim_token = ?,
            lease_until =
                TIMESTAMPADD(SECOND, ?, UTC_TIMESTAMP(6)),
            last_error_code = NULL
        WHERE id = ?
        """,
        claim.attempt(),
        claim.token(),
        leaseSeconds,
        claim.id());

    return Optional.of(claim);
  }

  @Transactional
  public boolean markSent(NotificationClaim claim) {
    return jdbc.update(
            """
        UPDATE incident_notifications
        SET status = 'SENT',
            claim_token = NULL,
            lease_until = NULL,
            last_error_code = NULL
        WHERE id = ?
          AND status = 'PROCESSING'
          AND claim_token = ?
          AND lease_until > UTC_TIMESTAMP(6)
        """,
            claim.id(),
            claim.token())
        == 1;
  }

  @Transactional
  public boolean markFailedAttempt(NotificationClaim claim, String errorCode) {
    NotificationStatus next =
        claim.attempt() >= MAX_ATTEMPTS ? NotificationStatus.FAILED : NotificationStatus.PENDING;

    return jdbc.update(
            """
        UPDATE incident_notifications
        SET status = ?,
            claim_token = NULL,
            lease_until = NULL,
            last_error_code = ?,
            next_attempt_at =
                TIMESTAMPADD(SECOND, ?, UTC_TIMESTAMP(6))
        WHERE id = ?
          AND status = 'PROCESSING'
          AND claim_token = ?
          AND lease_until > UTC_TIMESTAMP(6)
        """,
            next.name(),
            errorCode,
            retryDelaySeconds,
            claim.id(),
            claim.token())
        == 1;
  }
}
