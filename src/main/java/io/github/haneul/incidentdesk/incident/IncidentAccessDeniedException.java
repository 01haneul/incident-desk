package io.github.haneul.incidentdesk.incident;

public class IncidentAccessDeniedException extends RuntimeException {

  public IncidentAccessDeniedException() {
    super("요청한 작업을 수행할 권한이 없습니다.");
  }
}
