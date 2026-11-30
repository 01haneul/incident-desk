package io.github.haneul.incidentdesk.notification;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(propagation = Propagation.NEVER)
public class NotificationDispatcher {

  private static final Logger log = LoggerFactory.getLogger(NotificationDispatcher.class);

  private final NotificationStore store;
  private final NotificationSender sender;

  public NotificationDispatcher(NotificationStore store, NotificationSender sender) {
    this.store = store;
    this.sender = sender;
  }

  public boolean dispatchOne() {
    var selected = store.claimDue();

    if (selected.isEmpty()) {
      return false;
    }

    var claim = selected.get();

    try {
      // 선점 트랜잭션이 커밋된 뒤 전송한다.
      sender.send(claim.id(), claim.incidentId(), claim.recipientKey(), claim.notificationType());
    } catch (RuntimeException exception) {
      // 민감한 예외 메시지 대신 예외 종류만 기록한다.
      String errorCode = exception.getClass().getSimpleName();

      if (errorCode.isBlank() || errorCode.length() > 64) {
        errorCode = "SEND_FAILURE";
      }

      boolean recorded = store.markFailedAttempt(claim, errorCode);

      log.warn(
          "알림 실패 id={} attempt={} recorded={} errorType={}",
          claim.id(),
          claim.attempt(),
          recorded,
          errorCode);

      return true;
    }

    // 결과 저장 실패 시 PROCESSING 상태로 남아 만료 후 복구된다.
    boolean recorded = store.markSent(claim);

    if (!recorded) {
      log.warn("만료되거나 교체된 선점의 결과 무시 id={}", claim.id());
    }

    return true;
  }
}
