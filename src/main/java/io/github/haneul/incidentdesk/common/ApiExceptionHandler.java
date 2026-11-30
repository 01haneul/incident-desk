package io.github.haneul.incidentdesk.common;

import io.github.haneul.incidentdesk.event.EventIdConflictException;
import io.github.haneul.incidentdesk.incident.IncidentAccessDeniedException;
import io.github.haneul.incidentdesk.incident.IncidentNotFoundException;
import io.github.haneul.incidentdesk.incident.IncidentStatusConflictException;
import io.github.haneul.incidentdesk.incident.UnknownOperatorException;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

@RestControllerAdvice
public class ApiExceptionHandler extends ResponseEntityExceptionHandler {

  @ExceptionHandler(IncidentNotFoundException.class)
  public ResponseEntity<ApiErrorResponse> handleIncidentNotFound(
      IncidentNotFoundException exception) {
    return ResponseEntity.status(HttpStatus.NOT_FOUND)
        .body(new ApiErrorResponse("INCIDENT_NOT_FOUND", "장애 사건을 찾을 수 없습니다.", List.of()));
  }

  @ExceptionHandler(EventIdConflictException.class)
  public ResponseEntity<ApiErrorResponse> handleEventIdConflict(
      EventIdConflictException exception) {
    return ResponseEntity.status(HttpStatus.CONFLICT)
        .body(
            new ApiErrorResponse("EVENT_ID_CONFLICT", "동일한 외부 이벤트 번호에 다른 내용이 전달됐습니다.", List.of()));
  }

  @ExceptionHandler(IncidentStatusConflictException.class)
  public ResponseEntity<ApiErrorResponse> handleIncidentStatusConflict(
      IncidentStatusConflictException exception) {
    return ResponseEntity.status(HttpStatus.CONFLICT)
        .body(
            new ApiErrorResponse(
                "INCIDENT_STATUS_CONFLICT", "현재 사건 상태에서는 요청한 작업을 수행할 수 없습니다.", List.of()));
  }

  @ExceptionHandler(IncidentAccessDeniedException.class)
  public ResponseEntity<ApiErrorResponse> handleForbidden(IncidentAccessDeniedException exception) {
    return ResponseEntity.status(HttpStatus.FORBIDDEN)
        .body(new ApiErrorResponse("FORBIDDEN", "요청한 작업을 수행할 권한이 없습니다.", List.of()));
  }

  @ExceptionHandler(UnknownOperatorException.class)
  public ResponseEntity<ApiErrorResponse> handleUnknownOperator(
      UnknownOperatorException exception) {
    return ResponseEntity.badRequest()
        .body(new ApiErrorResponse("INVALID_REQUEST", "등록되지 않은 운영자입니다.", List.of()));
  }

  @Override
  protected @Nullable ResponseEntity<Object> handleExceptionInternal(
      Exception exception,
      @Nullable Object body,
      HttpHeaders headers,
      HttpStatusCode status,
      WebRequest request) {
    List<ApiErrorResponse.FieldErrorDetail> fieldErrors = List.of();

    if (exception instanceof MethodArgumentNotValidException validation) {
      fieldErrors =
          validation.getBindingResult().getFieldErrors().stream()
              .map(
                  error ->
                      new ApiErrorResponse.FieldErrorDetail(
                          error.getField(),
                          error.getDefaultMessage() != null
                              ? error.getDefaultMessage()
                              : "입력값을 확인해주세요."))
              .toList();
    }

    boolean serverError = status.is5xxServerError();

    if (serverError) {
      logger.error("Spring MVC 요청 처리 중 서버 오류", exception);
    }

    ApiErrorResponse errorBody =
        new ApiErrorResponse(
            serverError ? "INTERNAL_ERROR" : "INVALID_REQUEST",
            serverError ? "요청 처리 중 오류가 발생했습니다." : "입력값을 확인해주세요.",
            fieldErrors);

    return super.handleExceptionInternal(exception, errorBody, headers, status, request);
  }

  @ExceptionHandler(Exception.class)
  public ResponseEntity<ApiErrorResponse> handleUnexpected(Exception exception) {
    logger.error("예상하지 못한 API 오류", exception);

    return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
        .body(new ApiErrorResponse("INTERNAL_ERROR", "요청 처리 중 오류가 발생했습니다.", List.of()));
  }
}
