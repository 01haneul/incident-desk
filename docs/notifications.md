# 알림 선점·전송·결과 저장

## 문제

기존 Dispatcher는 DB 트랜잭션과 행 잠금을 유지한 채 HTTP를 호출했다.
외부 서버가 느리면 잠금도 길어지고, 처리하지 않은 예외가 발생하면
시도 횟수까지 롤백될 수 있었다.

## 처리 순서

1. 사건 변경과 함께 PENDING 알림을 저장한다.
2. NotificationStore가 처리할 알림을 잠그고 선점한다.
3. PROCESSING, 시도 횟수, 선점 토큰과 만료 시각을 저장하고 커밋한다.
4. Dispatcher가 트랜잭션 없이 HTTP를 전송한다.
5. 별도 트랜잭션에서 현재 선점 토큰과 만료 여부를 확인하고 결과를 저장한다.

Dispatcher는 Propagation.NEVER로 외부 트랜잭션 안의 호출도 거절한다.

```mermaid
stateDiagram-v2
    [*] --> PENDING: 사건 변경과 함께 저장
    PENDING --> PROCESSING: 선점과 횟수 증가
    PROCESSING --> SENT: 수신 성공과 결과 커밋
    PROCESSING --> PENDING: 실패, 시도 3회 미만
    PROCESSING --> FAILED: 실패, 시도 3회
    PROCESSING --> PROCESSING: 만료 후 재선점
    PROCESSING --> FAILED: 마지막 선점 만료
```

## 재시도와 복구

- 선점 유효 기간은 기본 30초다.
- 실패 후 재시도 지연은 기본 30초다.
- 최대 세 번 선점한다.
- 선점 후 HTTP 전송 전에 중단돼도 시도 횟수를 사용한다.
- 전송 중 RuntimeException은 실패로 기록한다.
- 만료된 선점은 다시 처리할 수 있다.
- 이전 작업자의 늦은 결과는 새 선점의 상태를 덮어쓰지 못한다.
- FAILED는 자동 재시도를 중지하고 조사 대상으로 남긴다.
- 오류 메시지 대신 예외 종류만 last_error_code에 기록한다.

SENT는 수신 서버가 2xx로 응답하고 결과 저장까지 완료됐다는 뜻이다.
실제 메일이나 SMS의 최종 도착을 의미하지 않는다.

## 중복 전달의 한계

HTTP 수신 성공과 DB 결과 커밋은 하나의 원자적 작업이 아니다.
수신 성공 직후 서버가 종료되거나 결과 저장에 실패하면 재전송될 수 있다.
선점 유효 기간을 넘긴 HTTP 요청이 새 작업자의 전송과 겹칠 수도 있다.

모든 재전송은 같은 알림 ID를 Idempotency-Key로 사용한다.
실제 부작용을 한 번만 실행하려면 수신자가 키와 처리 결과를
영속적으로 보관해 중복 요청을 제거해야 한다.
여러 발신 설치본을 공유하면 발신자 식별 범위도 구분해야 한다.

현재 프로젝트는 실제 메일/SMS 제공자와 영속 중복 제거 수신자를 포함하지 않는다.
제한된 재시도이므로 최종 전달과 exactly-once를 보장하지 않는다.

FAILED 알림을 수동 재처리할 때는 수신 여부와 실패 원인을 먼저 확인하고,
관리자가 확인한 알림 ID 한 건만 초기화한다.

## 검증

- NotificationDispatcherTests: 실패 후 지연 재시도와 세 번 실패 후 종료.
- NotificationSenderTests: 실제 로컬 HTTP 서버로 JSON, 키, 503 응답 검사.
- NotificationClaimTests: 커밋과 잠금 해제, 예상 밖 예외, 만료 복구,
  동시 선점, 잠긴 행 건너뛰기, 오래된 결과 거절, 결과 저장 실패 후 재전송.

중복 제거 테스트는 수신자의 계약을 모델링한 대역이다.
실제 외부 서비스의 영속 중복 제거를 구현하거나 검증한 결과는 아니다.
OS 강제 종료 대신 중단 상태와 DB 오류를 테스트에서 재현했다.

한 번 실행하면 순차적으로 최대 `incident.notification.batch-size`건(기본 10)을 처리한다. `dispatchOne()`이 `false`를 반환하면 즉시 종료한다. 다음 실행은 현재 실행 종료 후 poll-delay-ms만큼 기다린다. 이 상한은 시도 건수이며 초당 성공 건수는 수신 서버의 응답 시간에 따라 달라진다.

알림은 발생 시점의 사실을 전달한다. 담당자가 나중에 바뀌어도 등록된 알림의 수신자와 종류를 유지한다.

009는 개발·테스트 DB에서 알림 종류를 대문자 ASSIGNED와 TRANSFERRED로 제한한다. 기존 볼륨은 컨테이너 시작 시 초기화 SQL이 재실행되지 않는다. 두 DB에 009 미적용인 기존 008 환경에서는 다음 명령을 한 번 실행한다.

```powershell
docker compose up -d mysql
docker compose exec -T mysql bash -c 'export MYSQL_PWD="$MYSQL_ROOT_PASSWORD"; mysql -uroot < /bootstrap/sql/009_constrain_notification_type.sql'
```

개발 DB의 알림 4건을 대상으로 한 claimDue EXPLAIN 결과는 `type=range`, `key=idx_notification_due`, `rows=5`, `Extra=Using index condition; Using where; Using filesort`였다. `rows`는 옵티마이저의 추정치이며, 실행 시간과 처리량은 측정하지 않았다.

```sql
EXPLAIN SELECT id, incident_id, recipient_key, notification_type, attempt_count
FROM incident_notifications
WHERE (status = 'PENDING' AND next_attempt_at <= UTC_TIMESTAMP(6))
   OR (status = 'PROCESSING' AND lease_until <= UTC_TIMESTAMP(6))
ORDER BY next_attempt_at, id LIMIT 1 FOR UPDATE SKIP LOCKED;
```
