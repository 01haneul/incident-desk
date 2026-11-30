package io.github.haneul.incidentdesk.incident;

public class UnknownOperatorException extends RuntimeException {

  public UnknownOperatorException() {
    super("등록되지 않은 운영자입니다.");
  }
}
