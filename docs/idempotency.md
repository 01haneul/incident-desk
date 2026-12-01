# 외부 이벤트 재전송의 중복 저장 방지

## 1. 문제와 식별 기준

이벤트 저장 후 응답이 전달되지 않으면 감시 시스템이 같은 이벤트를 다시 보낼 수 있다.

재전송 식별 기준은 serviceKey + externalEventId다. 외부 번호는 대소문자를 구분한다.

## 2. 처리 규칙

| 조건 | 결과 |
| --- | --- |
| 기존 이벤트와 제목·incidentKey가 같음 | 200, 추가 생성 없음 |
| 기존 이벤트와 제목 또는 incidentKey가 다름 | 409 EVENT_ID_CONFLICT |
| 새 이벤트이며 새 사건 생성 | 201 |
| 새 이벤트를 기존 미해결 사건(OPEN 또는 ACKNOWLEDGED)에 연결 | 200 |

제목과 incidentKey는 자동 변환 없이 비교한다.

재전송 응답의 eventId, incidentId, receivedAt은 기존 값을 사용한다. status는 연결된 사건의 현재 상태다. 두 생성 여부 필드는 false다.

externalEventId가 없으면 매번 새 이벤트를 만든다. incidentKey가 있으면 해당 이벤트를 기존 미해결 사건(OPEN 또는 ACKNOWLEDGED)에 연결할 수 있다.

## 3. 검토한 대안과 선택

| 방식 | 판단 |
| --- | --- |
| 사전 조회만 사용 | 두 동시 요청이 모두 미접수로 판단할 수 있음 |
| DB UNIQUE만 적용 | 중복 저장은 막지만 충돌 요청의 응답 처리가 필요 |
| 사전 조회 + UNIQUE + 롤백 후 재조회 | 현재 선택 |

DB에 UNIQUE(service_key, external_event_id)를 적용한다. NULL은 여러 행에서 허용한다.

## 4. 트랜잭션 경계

1. EventIngestionService가 기존 이벤트를 조회한다.
2. 새 이벤트면 EventCreationService를 호출한다.
3. 저장 서비스가 사건과 이벤트를 하나의 트랜잭션으로 저장한다.
4. 무결성 오류가 발생하면 저장 트랜잭션이 롤백된다.
5. 롤백 이후 같은 식별자의 이벤트를 다시 조회한다.
6. 기존 이벤트가 있으면 내용에 따라 재사용 또는 충돌로 응답한다.

접수 판단 서비스는 Propagation.NEVER를 사용해 외부 트랜잭션 안의 호출을 거절한다.

동일 이벤트를 찾지 못한 오류는 같은 서비스·장애 키의 미해결 사건 생성 충돌에 해당하는 경우에만 한 번 재시도한다. 모든 저장 오류를 무조건 재시도하지 않는다.

## 5. 검증 근거

실제 MySQL 테스트에서 다음을 확인한다.

- 동일 이벤트 재전송의 ID와 접수 시각 유지
- 다른 제목의 충돌과 추가 행 미생성
- 서비스·외부 번호·대소문자에 따른 식별 범위
- 외부 번호가 없는 요청의 새 이벤트 생성
- 두 요청이 모두 저장을 시도한 경쟁 상황에서 신규 생성 1건과 기존 결과 재사용 1건
- 동시 접수 종료 후 사건 1건과 이벤트 1건

[EventIngestionServiceIdempotencyTests](../src/test/java/io/github/haneul/incidentdesk/event/EventIngestionServiceIdempotencyTests.java)를 전체 자동 검사에 포함한다.

동시성 검사는 실제 MySQL의 서비스 호출 2건이다. 실제 HTTP 동시 부하와 대규모 처리량·지연 시간은 측정하지 않았다.

## 6. 관련 구현

- [접수 판단](../src/main/java/io/github/haneul/incidentdesk/event/EventIngestionService.java)
- [트랜잭션 저장](../src/main/java/io/github/haneul/incidentdesk/event/EventCreationService.java)
- [유니크 인덱스 SQL](../database/003_add_external_event_id.sql)
- [인증 규칙](security.md)

인계 응답을 잃은 경우 같은 토큰과 대상으로 재요청할 수 있다. 현재 담당자가 요청 대상이며 사건의 마지막 이력이 같은 수행자의 동일 인계이면 200을 반환하고 이력과 알림을 추가하지 않는다. 이후 다른 담당자에게 인계했다면 이전 수행자의 재요청은 403이다.
