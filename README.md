# Incident Desk

[![Verify backend](https://github.com/01haneul/incident-desk/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/01haneul/incident-desk/actions/workflows/ci.yml)

장애 이벤트를 접수하고, 담당자의 배정·인계·확인·해결과 알림 재시도를 관리하는 백엔드 서비스다.

## 환불 실패 알림이 두 번 들어오면

결제 서비스가 환불 실패 알림을 보내면 Incident Desk는 **이벤트**를 저장하고, 당직 담당자가 처리할 **사건**을 연다. 이벤트는 개별 알림이고 사건은 담당자가 맡는 작업 단위다.

| 요청 상황 | 서버 응답 | 개발 DB에서 확인한 결과 |
| --- | --- | --- |
| 첫 환불 실패 알림 | `201 Created` | 이벤트 1건, `OPEN` 사건 1건 생성 |
| 같은 외부 이벤트 번호와 같은 내용으로 재전송 | `200 OK` | 기존 접수 결과 반환, 이벤트와 사건 수 유지 |
| 같은 서비스에서 같은 외부 이벤트 번호로 제목만 변경 | `409 EVENT_ID_CONFLICT` | 추가 저장 없이 기존 데이터 유지 |
| 새 외부 이벤트 번호로 같은 장애를 접수 | `200 OK` | 이벤트 2건이 같은 `OPEN` 사건에 연결 |
| 사건 해결 후 새 번호로 같은 장애를 접수 | `201 Created` | 새 `OPEN` 사건 생성, 이전 사건의 해결 이력 보존 |

담당자 인계도 같은 방식으로 확인했다. `oncall-01`이 `oncall-02`에게 사건을 넘긴 뒤, 개발 DB에서 현재 담당자와 인계 수행자를 각각 조회했다. 현재 담당자는 `oncall-02`, 인계를 수행한 운영자는 `oncall-01`이었다. 배정·인계 알림 2건은 `PENDING` 상태로 등록됐다. [실제 HTTP 시연과 DB 검증 기록](docs/verification.md#8-2026-12-01-실제-http-전체-시연)

## 코드 읽는 순서

| 궁금한 점 | 구현 진입점 | 함께 볼 근거 |
| --- | --- | --- |
| 같은 장애 알림이 동시에 들어오면 어떻게 한 사건에 연결하는가? | [EventIngestionService](src/main/java/io/github/haneul/incidentdesk/event/EventIngestionService.java) | [동시 접수 테스트](src/test/java/io/github/haneul/incidentdesk/event/EventIngestionServiceGroupingConcurrencyTests.java) · [사건 연결 설계](docs/incident-grouping.md) |
| 누가 사건을 인계하고 확인·해결할 수 있는가? | [IncidentStatusService](src/main/java/io/github/haneul/incidentdesk/incident/IncidentStatusService.java) | [API 계약](docs/api.md) · [권한 설계](docs/security.md) |
| 알림 전송에 실패하거나 처리 도중 중단되면 어떻게 복구하는가? | [NotificationDispatcher](src/main/java/io/github/haneul/incidentdesk/notification/NotificationDispatcher.java) | [전송 테스트](src/test/java/io/github/haneul/incidentdesk/notification/NotificationDispatcherTests.java) · [재시도와 복구 설계](docs/notifications.md) |

시연에는 가상 장애 데이터를 사용했다. 실제 HTTP 시연에서는 알림 등록까지 확인했고, 알림 전송·재시도·복구는 자동 테스트로 검증했다.

## 핵심 처리 규칙

| 기능 | 규칙 |
| --- | --- |
| 재전송 식별 | serviceKey + externalEventId |
| 재전송 충돌 | 같은 식별자에 제목이나 incidentKey가 다르면 409 |
| 사건 연결 | serviceKey + incidentKey가 같고 상태가 OPEN인 사건 |
| 초기 상태 | OPEN |
| 상태 전이 | OPEN → ACKNOWLEDGED → RESOLVED |
| 담당자 배정 | 인증된 운영자 본인에게만 배정 |
| 인계 | OPEN 사건의 현재 담당자가 등록된 다른 운영자에게 인계 |
| 확인·해결 | 현재 담당자만 수행 |
| 저장 실패 | 함께 성공해야 하는 변경을 트랜잭션으로 롤백 |

새 사건 생성은 HTTP 201, 기존 사건 연결과 동일 이벤트 재전송은 HTTP 200으로 응답한다.

## 시스템 구성

| 구성 요소 | 실행 위치와 역할 |
| --- | --- |
| Spring Boot | 호스트의 Java 21에서 실행, 기본 주소 127.0.0.1:8081 |
| MySQL 8.0.46 | Docker 컨테이너에서 실행, 호스트 접속 포트 3307 |
| incident_desk | 개발·시연 데이터 |
| incident_desk_test | 자동 테스트 데이터 |
| 알림 수신 서버 | 별도로 준비하는 HTTP 연동 대상 |
| Docker 볼륨 | 컨테이너 종료 후에도 DB 데이터 보관 |

Spring Boot는 Spring Data JPA와 JdbcTemplate을 사용해 MySQL에 접근한다.

## 기술 스택

- Java 21
- Spring Boot 4.2.0
- Spring MVC, Spring Data JPA, Spring Security
- MySQL 8.0.46
- Gradle Wrapper, JUnit 5, Mockito, MockMvc
- Spotless, Docker Compose, GitHub Actions

## 데이터 모델

| 테이블 | 역할 |
| --- | --- |
| incidents | 사건의 상태와 현재 담당자 관리 |
| events | 개별 알림과 연결된 사건 보관 |
| incident_history | 상태·담당자 변경과 수행자 기록 |
| incident_notifications | 전송 대기·선점·성공·실패 상태 관리 |

하나의 사건에 여러 이벤트·대응 이력·알림이 연결된다.

## 주요 설계 판단

- 사건과 이벤트 생성은 하나의 트랜잭션으로 처리한다.
- 중복 이벤트와 OPEN 사건 생성 경쟁은 DB 유니크 제약조건으로 제한한다.
- 저장 실패가 롤백된 뒤 기존 결과를 조회하거나 제한된 재시도를 수행한다.
- 상태 변경 UPDATE에도 현재 상태와 담당자 조건을 포함한다.
- 담당자 변경·대응 이력·발송할 알림을 함께 저장한다.
- 알림 전송 전 선점 정보를 커밋하고, 외부 HTTP 호출은 트랜잭션 없이 수행한다.
- 결과 저장에는 선점 토큰과 만료 조건을 적용해 이전 작업자의 늦은 결과를 거절한다.

## 로컬 실행 준비

필요한 도구:

- JDK 21
- Git
- Docker Desktop
- Windows PowerShell

Docker Desktop을 실행한 뒤 프로젝트를 준비한다.

```powershell
git clone https://github.com/01haneul/incident-desk.git
cd incident-desk

java -version
docker version
docker compose version
```

Java 21과 Docker의 Client·Server 연결을 확인한다.

```powershell
.\scripts\setup-env.ps1
.\scripts\load-env.ps1

docker compose config --quiet
docker compose up -d --wait --wait-timeout 180 mysql
docker compose ps
```

mysql 서비스가 healthy 상태가 되면 DB 준비가 완료된다.

최초의 빈 데이터 볼륨에서는 초기화 스크립트가 두 DB와 앱 계정을 만들고, database 폴더의 SQL 001~008을 순서대로 실행한다.

## 환경 변수

setup-env.ps1이 로컬 .env 파일을 생성한다.

| 변수 | 용도 |
| --- | --- |
| MYSQL_ROOT_PASSWORD | Docker DB 초기화용 관리자 비밀번호 |
| DB_PASSWORD | incident_app 계정 비밀번호 |
| INGESTION_API_KEY | 장애 이벤트 수집 인증 키 |
| OPERATOR_ONCALL_01_TOKEN | oncall-01의 운영자 토큰 |
| OPERATOR_ONCALL_02_TOKEN | oncall-02의 운영자 토큰 |
| MYSQL_PORT | 호스트 MySQL 접속 포트, 기본 3307 |

실제 .env는 Git에서 제외하고 .env.example에 설정 이름만 보관한다.

load-env.ps1은 현재 터미널에 비밀값과 서버 JDBC 주소, 테스트 DB 포트를 설정한다. 새 PowerShell을 열면 다시 실행한다.

기존 볼륨을 사용하는 상태에서 .env의 DB 비밀번호만 수정해도 MySQL 계정 비밀번호가 자동 변경되지는 않는다.

## 전체 테스트

```powershell
.\scripts\load-env.ps1
.\gradlew.bat check --rerun-tasks

Start-Process .\build\reports\tests\test\index.html
```

check는 코드 서식 검사와 전체 테스트를 수행한다. 테스트 DB는 incident_desk_test다.

2026-12-01 기준 사용자 PC의 Docker DB 대상 전체 테스트는 108건 통과, 실패·오류·건너뜀 0건이다.

GitHub Actions에서도 빈 MySQL 초기화, 코드 서식 검사, 전체 테스트와 보고서 업로드를 확인했다.

- [확인한 CI 실행](https://github.com/01haneul/incident-desk/actions/runs/46551376944)
- [전체 Actions 실행](https://github.com/01haneul/incident-desk/actions)

웹 계약·인증 검사는 MockMvc를 사용하고, 저장·권한·동시성·롤백·알림 선점 검사는 실제 MySQL을 사용한다.

## 서버 실행

```powershell
.\scripts\load-env.ps1
.\gradlew.bat bootRun
```

Started IncidentDeskApplication 로그로 시작을 확인한다.

서버를 실행한 터미널은 열어 두고, 다른 PowerShell에서 확인한다.

```powershell
curl.exe -i http://127.0.0.1:8081/api/health
```

HTTP 200과 status=UP이 기준이다. 이 API는 애플리케이션의 HTTP 응답 여부를 확인하며 DB 연결은 검사하지 않는다.

## 이벤트 접수와 사건 조회 예시

프로젝트 폴더의 다른 PowerShell에서 실행한다.

```powershell
.\scripts\load-env.ps1

$base = "http://127.0.0.1:8081"

$body = @{
    serviceKey = "demo-" + [Guid]::NewGuid().ToString("N")
    externalEventId = "evt-001"
    incidentKey = "payment-approval-failure"
    title = "Simulated payment approval failure"
} | ConvertTo-Json -Compress

$eventRequest = @{
    Uri = "$base/api/events"
    Method = "Post"
    Headers = @{ "X-API-Key" = $env:INGESTION_API_KEY }
    ContentType = "application/json; charset=utf-8"
    Body = [System.Text.Encoding]::UTF8.GetBytes($body)
}

$receipt = Invoke-RestMethod @eventRequest
$receipt | ConvertTo-Json

$detailRequest = @{
    Uri = "$base/api/incidents/$($receipt.incidentId)"
    Method = "Get"
    Headers = @{
        Authorization = "Bearer $($env:OPERATOR_ONCALL_01_TOKEN)"
    }
}

Invoke-RestMethod @detailRequest
```

접수 결과에는 eventId, incidentId, status, receivedAt, eventCreated, incidentCreated가 포함된다.

배정·인계·확인·해결과 오류 응답은 [API 계약](docs/api.md)에 있다.

## 알림 처리와 한계

알림 스케줄러는 기본 비활성이다. 별도의 HTTP 수신 서버를 준비한 뒤 incident.notification.scheduling-enabled 설정으로 활성화한다.

- 선점 횟수는 최대 3회다. 전송 전에 중단돼도 횟수를 사용한다.
- HTTP 성공 직후 결과 저장이 실패하면 동일 알림이 재전송될 수 있다.
- 재전송에는 같은 알림 ID를 Idempotency-Key로 전달한다.
- 외부 수신자의 영속적인 중복 처리 방지가 필요하다.
- SENT는 수신 서버의 2xx 응답과 결과 저장 성공을 뜻한다.
- 실제 이메일·SMS의 최종 도착과 정확히 한 번 전달은 보장하지 않는다.

현재 운영자는 oncall-01과 oncall-02다. 서비스별 권한 분리, 외부 운영 배포, 부하 성능 측정은 현재 검증 범위에 포함하지 않는다.

## 종료

서버는 실행 터미널에서 Ctrl+C로 종료한다.

```powershell
docker compose down
```

MySQL 데이터는 Docker 볼륨에 보관한다.

## 기술 문서

- [요구사항](docs/requirements.md)
- [API 계약](docs/api.md)
- [데이터 모델](docs/data-model.md)
- [검증 기록](docs/verification.md)
- [보안 설계](docs/security.md)
- [이벤트 재전송 처리](docs/idempotency.md)
- [사건 연결 설계](docs/incident-grouping.md)
- [알림 선점·전송·복구](docs/notifications.md)
- [트러블슈팅](docs/troubleshooting.md)
- [인수인계](docs/handoff.md)

## 진행 원칙

AI와 함께 구현하며, 코드 흐름과 설계 이유를 직접 설명하고 수정할 수 있는 상태를 목표로 한다. 기술적 판단은 코드·테스트·문서와 확인한 결과를 연결해 기록한다.