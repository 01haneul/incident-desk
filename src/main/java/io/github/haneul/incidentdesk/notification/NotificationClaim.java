package io.github.haneul.incidentdesk.notification;

// 커밋된 선점 정보.
// 알림 번호는 재전송에도 유지하고 선점 토큰은 새로 발급한다.
public record NotificationClaim(
    long id,
    long incidentId,
    String recipientKey,
    NotificationType notificationType,
    int attempt,
    String token) {}
