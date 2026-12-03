package io.github.haneul.incidentdesk.incident;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class IncidentQueryService {

  private final IncidentRepository incidentRepository;
  private final JdbcTemplate jdbc;

  public IncidentQueryService(IncidentRepository incidentRepository, JdbcTemplate jdbc) {
    this.incidentRepository = incidentRepository;
    this.jdbc = jdbc;
  }

  public IncidentDetailResponse getDetail(Long incidentId) {
    Incident incident =
        incidentRepository.findById(incidentId).orElseThrow(IncidentNotFoundException::new);

    return new IncidentDetailResponse(
        incident.getId(),
        incident.getServiceKey(),
        incident.getTitle(),
        incident.getStatus().name(),
        incident.getAssigneeKey(),
        incident.getCreatedAt().toInstant(ZoneOffset.UTC));
  }

  public record Summary(
      long incidentId,
      String serviceKey,
      String title,
      String status,
      String assigneeKey,
      Instant createdAt) {}

  public List<Summary> list(IncidentStatus status, Boolean unassigned, long afterId) {
    return jdbc.query(
        """
        SELECT id, service_key, title, status, assignee_key, created_at FROM incidents
        WHERE (? IS NULL OR status = ?)
          AND (? IS NULL OR (assignee_key IS NULL) = ?)
          AND (? = 0 OR (created_at, id) > (
            SELECT c.created_at, c.id FROM incidents c WHERE c.id = ?
          ))
        ORDER BY created_at, id LIMIT 50
        """,
        (rs, row) ->
            new Summary(
                rs.getLong("id"),
                rs.getString("service_key"),
                rs.getString("title"),
                rs.getString("status"),
                rs.getString("assignee_key"),
                rs.getObject("created_at", LocalDateTime.class).toInstant(ZoneOffset.UTC)),
        status == null ? null : status.name(),
        status == null ? null : status.name(),
        unassigned,
        unassigned,
        afterId,
        afterId);
  }

  public List<HistoryEntry> getHistory(Long incidentId, long afterId) {
    if (!incidentRepository.existsById(incidentId)) {
      throw new IncidentNotFoundException();
    }

    return jdbc.query(
        """
        SELECT id, action_type, previous_assignee_key,
               new_assignee_key, actor_key, occurred_at
        FROM incident_history
        WHERE incident_id = ? AND id > ?
        ORDER BY id
        LIMIT 50
        """,
        (rs, rowNum) ->
            new HistoryEntry(
                rs.getLong("id"),
                rs.getString("action_type"),
                rs.getString("previous_assignee_key"),
                rs.getString("new_assignee_key"),
                rs.getString("actor_key"),
                rs.getObject("occurred_at", LocalDateTime.class).toInstant(ZoneOffset.UTC)),
        incidentId,
        afterId);
  }

  public record HistoryEntry(
      long historyId,
      String actionType,
      String previousAssigneeKey,
      String newAssigneeKey,
      String actorKey,
      Instant occurredAt) {}
}
