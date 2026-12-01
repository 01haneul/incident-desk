package io.github.haneul.incidentdesk.notification;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@EnableScheduling
@ConditionalOnProperty(name = "incident.notification.scheduling-enabled", havingValue = "true")
public class NotificationScheduler {

  private final NotificationDispatcher dispatcher;

  private final int batchSize;

  public NotificationScheduler(
      NotificationDispatcher dispatcher,
      @Value("${incident.notification.batch-size:10}") int batchSize) {
    if (batchSize < 1) {
      throw new IllegalArgumentException("알림 배치 크기는 양수여야 합니다.");
    }
    this.batchSize = batchSize;
    this.dispatcher = dispatcher;
  }

  @Scheduled(fixedDelayString = "${incident.notification.poll-delay-ms:1000}")
  public void dispatchNextNotification() {
    for (int count = 0; count < batchSize; count++) {
      if (!dispatcher.dispatchOne()) {
        return;
      }
    }
  }
}
