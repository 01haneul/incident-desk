# Incident Desk 인수인계

최종 갱신일: 2026-11-30

## 현재 진행 상태

- 장애 이벤트 접수, 재전송 처리, OPEN 사건 연결을 구현했다.
- 사건 배정·인계·확인·해결과 대응 이력 조회를 구현했다.
- 사건 상태·이력 동작·알림 상태·알림 유형을 enum으로 정의했다.
- 사건 API에 운영자 인증을 적용하고, 상태 변경에 현재 담당자 권한을 검사한다.
- 알림 선점, 외부 HTTP 전송, 결과 저장을 별도 경계로 분리했다.
- 접수 receive/create는 각각 4개 인자의 메서드 하나로 통일했다.
- Result와 이벤트·요청 객체의 호환용 생성자를 제거하고 호출 테스트를 갱신했다.
- 수정본 검증 환경에서 spotlessApply check가 성공했다. 전체 108건, 실패·오류·건너뜀 0건이다.
- 사용자 PC에서는 직전 단계의 전체 108건 통과를 확인했다. 이번 호환 코드 제거분은 적용 후 재확인해야 한다.
- 이번 수정분의 원격 저장 여부는 별도로 확인해야 한다.

## 프로젝트와 실행 환경

- 저장소: https://github.com/01haneul/incident-desk
- Java 21, Spring Boot 4.2.0, Gradle Wrapper 사용
- MySQL 8.0.46, Spring Data JPA와 JdbcTemplate 사용
- 로컬 서버: http://127.0.0.1:8081
- 개발 DB: incident_desk / 테스트 DB: incident_desk_test
- 애플리케이션 DB 계정: incident_app
- DB 구조 변경은 관리자 계정으로 수행한다.
- database의 001~008 SQL로 구조를 관리한다. 기존 DB는 아직 적용하지 않은 변경만 확인해서 적용한다.

## 서비스의 의미와 식별 기준

외부 감시 시스템의 장애 알림을 받아 담당자가 대응할 사건으로 관리한다. 시연 데이터는 직접 만든 가상 알림이며, 이 서버가 결제 시스템의 장애를 직접 감지하거나 복구하지는 않는다.

| 값 | 역할 |
| --- | --- |
| serviceKey | 알림을 보낸 서비스 식별 |
| externalEventId | 같은 알림의 재전송 식별 |
| incidentKey | 여러 알림을 같은 장애 유형으로 연결 |

- 재전송 기준은 serviceKey + externalEventId다. 제목이나 incidentKey가 다르면 409 EVENT_ID_CONFLICT다.
- 사건 연결 기준은 serviceKey + incidentKey + OPEN 상태다. 사건의 대표 제목과 생성 시각은 유지한다.
- 외부 번호가 없으면 새 이벤트를 생성한다. 사건 연결 키가 있으면 기존 OPEN 사건에 연결할 수 있다.
- 사건 연결 키가 없으면 새 사건을 생성한다. 동일 이벤트의 재전송은 기존 접수 결과를 반환한다.
- 새 사건 생성은 201, 기존 사건 연결과 동일 이벤트 재전송은 200이다.

## 인증과 사건 변경 규칙

- POST /api/events는 X-API-Key로 수집 요청을 인증한다.
- /api/incidents/**는 운영자 Bearer 토큰으로 인증한다.
- 운영자는 oncall-01과 oncall-02이며 서로 다른 비밀 토큰을 사용한다.
- 요청자 신원은 검증한 토큰으로 결정한다. 임의 요청자 헤더나 본문 값을 신원으로 사용하지 않는다.
- 담당자 배정은 본인에게만 가능하다. 인계·확인·해결은 현재 담당자만 가능하다.
- 상태 변경은 OPEN → ACKNOWLEDGED → RESOLVED다. DB 변경에도 현재 상태와 담당자 조건을 포함한다.
- 성공한 변경의 actor_key를 대응 이력에 기록한다.
- 인증된 운영자 간 서비스별 조회 권한 분리는 현재 범위에 포함하지 않는다.

## 주요 API

- GET /api/health
- POST /api/events
- GET /api/incidents/{incidentId}
- GET /api/incidents/{incidentId}/history?afterId=0
- POST /api/incidents/{incidentId}/assign
- POST /api/incidents/{incidentId}/transfer
- POST /api/incidents/{incidentId}/acknowledge
- POST /api/incidents/{incidentId}/resolve

## 접수 코드의 경계

- EventController는 receive(serviceKey, title, externalEventId, incidentKey)를 호출한다.
- EventIngestionService는 재전송 판단과 충돌 복구를 조정하며 외부 트랜잭션에서 호출할 수 없다.
- EventCreationService.create는 조회·사건 생성·이벤트 저장을 하나의 트랜잭션으로 처리한다.
- 저장 실패가 롤백된 뒤 재전송 여부를 다시 확인한다. OPEN 사건 유니크 충돌에 한해서 한 번 재시도한다.
- Result는 receipt, created, incidentCreated를 명시적으로 받는다.
- Event의 protected 기본 생성자는 JPA용으로 유지한다.

## 알림 처리와 한계

1. 사건 변경·이력·PENDING 알림을 함께 커밋한다.
2. 짧은 트랜잭션으로 선점 토큰·만료 시각·시도 횟수를 기록하고 커밋한다.
3. 트랜잭션 없이 HTTP를 전송한다.
4. 별도 트랜잭션에서 유효한 선점 토큰과 만료 조건을 확인해 결과를 기록한다.

- 선점은 최대 3회이며, 전송 전에 중단돼도 횟수를 사용한다.
- 만료된 선점은 다시 처리할 수 있다. 이전 작업자의 늦은 결과가 새 선점 결과를 덮어쓰지 못한다.
- HTTP 성공 직후 중단되면 재전송될 수 있다. 동일 알림 ID를 Idempotency-Key로 전달하며 수신 측의 영속 중복 제거가 필요하다.
- SENT는 수신 서버의 2xx와 결과 저장 성공을 뜻한다. 실제 메일·SMS 도착과 정확히 한 번 전달은 보장하지 않는다.
- 자세한 설계와 검증 조건은 [알림 처리 문서](notifications.md)에 있다.

## 실행과 검증

서버 실행에 필요한 환경 변수:

- DB_PASSWORD
- INGESTION_API_KEY
- OPERATOR_ONCALL_01_TOKEN
- OPERATOR_ONCALL_02_TOKEN

실제 비밀값은 소스·문서·명령 출력에 기록하지 않는다. 서버를 실행할 터미널에 설정한다.

프로젝트 루트 PowerShell에서:

```powershell
.\gradlew.bat spotlessApply
.\gradlew.bat check
Start-Process .\build\reports\tests\test\index.html
```

테스트는 MySQL의 incident_desk_test와 DB_PASSWORD를 사용한다. 인증 테스트에는 테스트 전용 토큰이 설정돼 있다.

서버 실행은 별도로 수행한다.

```powershell
.\gradlew.bat bootRun
```

Started IncidentDeskApplication 로그로 서버 시작을 확인한다. 테스트 성공과 서버 시작은 구분한다.

## 검증 범위와 다음 작업

- 입력·응답 계약은 MockMvc와 서비스 대역으로 검사한다.
- 인증 필터 검사는 실제 필터를 포함한다. 권한·저장·동시성·롤백·알림 선점 검사는 실제 MySQL을 사용한다.
- 알림 HTTP 검사는 로컬 수신 서버를 사용한다. 실제 외부 메일·SMS 제공자는 연결하지 않았다.
- 부하 성능 측정, 실제 OS 강제 종료, 외부 배포 검증은 수행하지 않았다.
- 다음 작업은 Docker Compose 실행 환경, GitHub Actions, 최종 실행 문서와 검증 기록 정리다.
## 2026-11-30 작업 종료 지점

- 상태 enum, 운영자 인증·담당자 권한, 알림 전송 분리, 호환 코드 정리를 적용했다.
- Docker Desktop 설치와 명령 연결을 확인했다.
- Docker MySQL 8.0.46이 127.0.0.1:3307에서 healthy 상태로 기동했다.
- Docker DB 대상 전체 테스트 결과는 아직 대화에서 확인하지 않았다.
- 다음 작업: 전체 테스트 확인 → GitHub Actions 연결 → README와 검증 문서 정리.
