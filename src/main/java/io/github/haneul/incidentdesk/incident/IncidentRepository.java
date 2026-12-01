package io.github.haneul.incidentdesk.incident;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface IncidentRepository extends JpaRepository<Incident, Long> {

  @Query(
      value =
          """
          SELECT COUNT(*) FROM (
            SELECT action_type, actor_key, previous_assignee_key, new_assignee_key
            FROM incident_history WHERE incident_id = :id ORDER BY id DESC LIMIT 1
          ) last_action
          WHERE action_type = 'TRANSFERRED' AND actor_key = :actor
            AND previous_assignee_key = :actor AND new_assignee_key = :target
          """,
      nativeQuery = true)
  int matchesLatestTransfer(
      @Param("id") Long id, @Param("actor") String actor, @Param("target") String target);

  @Query(
      value =
          """
          SELECT i.*
          FROM incidents i
          WHERE i.service_key = :serviceKey
            AND i.active_incident_key = :incidentKey
          """,
      nativeQuery = true)
  Optional<Incident> findUnresolvedByServiceKeyAndIncidentKey(
      @Param("serviceKey") String serviceKey, @Param("incidentKey") String incidentKey);

  @Modifying(clearAutomatically = true)
  @Query(
      """
      UPDATE Incident i
      SET i.status = :target
      WHERE i.id = :incidentId
        AND i.status = :expected
        AND i.assigneeKey = :actorKey
      """)
  int updateStatusIfCurrent(
      @Param("incidentId") Long incidentId,
      @Param("expected") IncidentStatus expected,
      @Param("target") IncidentStatus target,
      @Param("actorKey") String actorKey);

  @Modifying(clearAutomatically = true)
  @Query(
      """
      UPDATE Incident i
      SET i.assigneeKey = :actorKey
      WHERE i.id = :incidentId
        AND i.status = :open
        AND i.assigneeKey IS NULL
      """)
  int assignIfUnassigned(
      @Param("incidentId") Long incidentId,
      @Param("actorKey") String actorKey,
      @Param("open") IncidentStatus open);

  @Modifying(clearAutomatically = true)
  @Query(
      """
      UPDATE Incident i
      SET i.assigneeKey = :nextAssignee
      WHERE i.id = :incidentId
        AND i.status = :open
        AND i.assigneeKey = :actorKey
        AND i.assigneeKey <> :nextAssignee
      """)
  int transferIfOpenAndAssignedTo(
      @Param("incidentId") Long incidentId,
      @Param("actorKey") String actorKey,
      @Param("nextAssignee") String nextAssignee,
      @Param("open") IncidentStatus open);

  @Modifying
  @Query(
      value =
          """
          INSERT INTO incident_notifications
              (incident_id, recipient_key, notification_type,
               status, attempt_count, next_attempt_at, created_at)
          VALUES
              (:incidentId, :recipientKey, :notificationType,
               'PENDING', 0, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
          """,
      nativeQuery = true)
  int insertPendingNotification(
      @Param("incidentId") Long incidentId,
      @Param("recipientKey") String recipientKey,
      @Param("notificationType") String notificationType);

  @Modifying
  @Query(
      value =
          """
          INSERT INTO incident_history
              (incident_id, action_type, previous_assignee_key,
               new_assignee_key, actor_key, occurred_at)
          VALUES
              (:incidentId, :actionType, :previousAssignee,
               :newAssignee, :actorKey, UTC_TIMESTAMP(6))
          """,
      nativeQuery = true)
  int insertHistory(
      @Param("incidentId") Long incidentId,
      @Param("actionType") String actionType,
      @Param("previousAssignee") String previousAssignee,
      @Param("newAssignee") String newAssignee,
      @Param("actorKey") String actorKey);
}
