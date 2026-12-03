# 문제 재현과 설계 개선

아래 사례는 로컬 개발과 자동 테스트에서 확인한 문제 재현·설계 개선 기록이다. 실제 운영 장애 대응이나 성능 측정 결과로 표현하지 않는다.

## 1. 같은 이벤트의 동시 접수와 부분 저장 방지

### 문제와 영향

기존 이벤트의 사전 조회만으로 중복을 판단하면 두 요청이 모두 미접수로 판단할 수 있다.

사건 저장 후 이벤트 저장이 실패하면 사건만 남는 부분 저장도 방지해야 한다.

### 재현 조건과 근거

- 두 요청이 모두 최초 저장 지점에 도착하도록 시점을 조절한다.
- 실제 MySQL에서 같은 서비스·외부 이벤트 번호로 저장을 시도한다.
- 별도 롤백 검사에서는 사건 INSERT 이후 이벤트 저장에 예외를 주입한다.

### 선택과 구현

사전 조회, DB 유니크 제약조건, 트랜잭션 롤백 후 재조회를 함께 사용한다.

- EventIngestionService: 조회와 충돌 복구 조정
- EventCreationService: 사건·이벤트 저장 트랜잭션
- UNIQUE(service_key, external_event_id): 중복 저장 제한
- 저장 트랜잭션이 종료된 뒤 기존 접수 결과 재조회

### 검증 결과

동시 접수 후 신규 생성 1건과 결과 재사용 1건이며 사건·이벤트가 각각 1건으로 남는다.

이벤트 저장에 실패한 신규 접수는 사건·이벤트 모두 0건으로 남는다.

### 한계와 증거

두 서비스 호출의 경쟁과 주입한 실패를 검증했다. 대규모 HTTP 부하의 처리량은 측정하지 않았다.

- [중복·동시 접수 검사](../src/test/java/io/github/haneul/incidentdesk/event/EventIngestionServiceIdempotencyTests.java)
- [롤백 검사](../src/test/java/io/github/haneul/incidentdesk/event/EventIngestionServiceRollbackTests.java)

## 2. 반복 장애의 OPEN 사건 생성 경쟁

### 문제와 영향

서로 다른 이벤트가 동시에 같은 장애를 알리면 두 요청이 각각 새 사건을 만들 수 있다.

### 선택과 구현

004에서는 OPEN 사건에만 연결 키를 부여했다. 010부터는 OPEN과 ACKNOWLEDGED 사건이 연결 키를 유지하며, 같은 서비스·키에 미해결 사건을 최대 한 건으로 제한한다.

유니크 충돌에 해당하는 경우에만 실패한 저장을 롤백하고 새 트랜잭션에서 한 번 재시도한다.

서비스만으로 묶는 방식과 제목으로 묶는 방식은 장애 구분이 모호해 명시적인 incidentKey를 선택했다.

### 검증 결과

- 같은 연결 기준의 다른 이벤트 동시 접수: 사건 1건, 이벤트 2건
- 같은 외부 이벤트의 동시 접수: 사건 1건, 이벤트 1건
- 기존 사건 연결 중 실패: 최초 사건과 이벤트 보존

### 한계와 증거

담당자가 확인한 뒤 들어온 반복 알림도 기존 사건에 연결한다. 해결하면 연결 키가 해제되고, 이후 재발한 장애는 새 사건이 된다.

- [동시 사건 연결 검사](../src/test/java/io/github/haneul/incidentdesk/event/EventIngestionServiceGroupingConcurrencyTests.java)
- [기존 사건 보존 검사](../src/test/java/io/github/haneul/incidentdesk/event/ExistingIncidentRollbackTests.java)

## 3. 요청 본문의 담당자 값을 신원으로 사용하는 문제

### 문제와 영향

본문이나 임의 헤더에 적힌 담당자 이름을 요청자의 신원으로 사용하면 다른 담당자를 사칭할 수 있다.

### 선택과 구현

운영자별 Bearer 토큰을 검증한 뒤 서버가 운영자 신원을 결정한다.

컨트롤러는 Principal을 서비스에 전달하고, 조건부 UPDATE에도 현재 상태와 담당자 조건을 포함한다.

같은 목표 상태를 재요청해도 현재 담당자 권한을 확인한다. 성공 이력에 actor_key를 남긴다.

### 검증 결과

- 인증 누락·잘못된 토큰: 401
- 다른 운영자를 본인 배정 값으로 지정: 403
- 현재 담당자가 아닌 운영자의 변경: 403
- 거절된 요청: 상태·담당자·추가 이력·알림 미변경
- 인계와 확인의 동시 변경: 조건에 맞는 결과만 반영

### 한계와 증거

고정 운영자 두 명의 공유 비밀 토큰 방식이다. 서비스별 권한 분리와 토큰 자동 만료는 포함하지 않는다.

- [HTTP 인증 검사](../src/test/java/io/github/haneul/incidentdesk/security/OperatorAuthenticationWebTests.java)
- [MySQL 권한 검사](../src/test/java/io/github/haneul/incidentdesk/security/OperatorAuthorizationTests.java)

## 4. 외부 알림 전송 중 DB 잠금 유지

### 문제와 영향

외부 HTTP를 호출하는 동안 트랜잭션과 행 잠금을 유지하면 수신 서버의 지연이 DB 잠금 시간에 영향을 준다.

처리하지 않은 전송 예외로 트랜잭션 전체가 롤백되면 시도 횟수도 남지 않을 수 있다.

### 선택과 구현

선점 커밋 → 트랜잭션 없는 HTTP → 별도 결과 저장으로 분리했다.

- 선점 때 PROCESSING·횟수·토큰·만료를 먼저 커밋한다.
- 전송 중 RuntimeException은 실패 종류를 기록한다.
- 결과 저장은 현재 선점 토큰과 미만료 조건을 확인한다.
- 중단 상태는 만료 후 복구하며 최대 세 번 선점한다.

### 검증 결과

- 전송 진입 시 트랜잭션 비활성 확인
- 별도 트랜잭션의 NOWAIT 조회로 잠금 해제 확인
- 만료 후 재선점과 이전 작업자의 결과 거절
- 예상 밖 전송 예외의 횟수 기록과 종료
- 결과 저장 실패 후 동일 알림 ID로 재전송

### 한계와 증거

HTTP 성공과 DB 결과 저장은 하나의 원자적 작업이 아니다. 재전송될 수 있으므로 수신 측의 영속 중복 제거가 필요하다.

실제 OS 강제 종료와 외부 메일·SMS 제공자 장애를 검증한 결과는 아니다.

- [선점·실패·복구 검사](../src/test/java/io/github/haneul/incidentdesk/notification/NotificationClaimTests.java)
- [알림 처리 설계](notifications.md)