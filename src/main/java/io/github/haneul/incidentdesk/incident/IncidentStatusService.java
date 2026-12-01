package io.github.haneul.incidentdesk.incident;

import io.github.haneul.incidentdesk.notification.NotificationType;
import io.github.haneul.incidentdesk.security.OperatorDirectory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class IncidentStatusService {

  private final IncidentRepository incidents;
  private final OperatorDirectory operators;

  public IncidentStatusService(IncidentRepository incidents, OperatorDirectory operators) {
    this.incidents = incidents;
    this.operators = operators;
  }

  public String acknowledge(Long incidentId, String actorKey) {
    // 같은 상태로의 재요청도 현재 담당자인지 확인한다.
    return transition(incidentId, actorKey, IncidentStatus.OPEN, IncidentStatus.ACKNOWLEDGED)
        .name();
  }

  public String resolve(Long incidentId, String actorKey) {
    return transition(incidentId, actorKey, IncidentStatus.ACKNOWLEDGED, IncidentStatus.RESOLVED)
        .name();
  }

  public void assign(Long incidentId, String actorKey) {
    requireKnown(actorKey);

    int updated = incidents.assignIfUnassigned(incidentId, actorKey, IncidentStatus.OPEN);

    if (updated == 1) {
      incidents.insertPendingNotification(incidentId, actorKey, NotificationType.ASSIGNED.name());

      incidents.insertHistory(incidentId, IncidentAction.ASSIGNED.name(), null, actorKey, actorKey);
      return;
    }

    Incident incident = find(incidentId);

    if (incident.getStatus() == IncidentStatus.OPEN && actorKey.equals(incident.getAssigneeKey())) {
      return;
    }

    requireOwner(incident, actorKey);
    throw new IncidentStatusConflictException();
  }

  public void transfer(Long incidentId, String actorKey, String nextAssignee) {
    requireKnown(actorKey);
    requireKnown(nextAssignee);

    int updated =
        incidents.transferIfOpenAndAssignedTo(
            incidentId, actorKey, nextAssignee, IncidentStatus.OPEN);

    if (updated == 1) {
      incidents.insertPendingNotification(
          incidentId, nextAssignee, NotificationType.TRANSFERRED.name());

      incidents.insertHistory(
          incidentId, IncidentAction.TRANSFERRED.name(), actorKey, nextAssignee, actorKey);
      return;
    }

    Incident incident = find(incidentId);
    if (nextAssignee.equals(incident.getAssigneeKey())
        && incidents.matchesLatestTransfer(incidentId, actorKey, nextAssignee) == 1) {
      return;
    }

    requireOwner(incident, actorKey);
    throw new IncidentStatusConflictException();
  }

  private IncidentStatus transition(
      Long incidentId, String actorKey, IncidentStatus expected, IncidentStatus target) {
    requireKnown(actorKey);

    int updated = incidents.updateStatusIfCurrent(incidentId, expected, target, actorKey);

    if (updated == 1) {
      incidents.insertHistory(incidentId, target.name(), null, null, actorKey);
      return target;
    }

    Incident incident = find(incidentId);

    // 목표 상태의 재요청도 현재 담당자만 허용한다.
    requireOwner(incident, actorKey);

    if (incident.getStatus() == target) {
      return target;
    }

    throw new IncidentStatusConflictException();
  }

  private Incident find(Long incidentId) {
    return incidents.findById(incidentId).orElseThrow(IncidentNotFoundException::new);
  }

  private void requireKnown(String actorKey) {
    if (!operators.contains(actorKey)) {
      throw new UnknownOperatorException();
    }
  }

  private void requireOwner(Incident incident, String actorKey) {
    if (!actorKey.equals(incident.getAssigneeKey())) {
      throw new IncidentAccessDeniedException();
    }
  }
}
