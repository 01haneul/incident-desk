# Incident Desk

[![Verify backend](https://github.com/01haneul/incident-desk/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/01haneul/incident-desk/actions/workflows/ci.yml)

외부 감시 시스템의 장애 알림을 접수하고, 당직자가 사건을 인계하거나 해결할 때까지 담당자와 대응 이력을 관리하는 개인 백엔드 프로젝트입니다.

**Java 21 · Spring Boot 4.2.0 · MySQL 8.0.46 · Docker Compose · GitHub Actions**

[직접 재생해 보기](https://01haneul.github.io/incident-desk/replay.html) · 서버 설치 없이 결제 환불 장애의 접수부터 해결 후 재발까지 살펴볼 수 있습니다.

[실제 시연 결과](#실제-시연-결과) · [핵심 설계](#핵심-설계) · [코드 읽기](#코드-읽기) · [로컬 실행](#로컬-실행) · [API 문서](docs/api.md)

![결제 환불 장애 대응 시연](docs/media/incident-desk.gif)

*예시 데이터로 재현한 상황판입니다. 알림 세 건이 사건 두 건으로 이어지는 과정을 보여줍니다.*

## 실제 시연 결과

결제 서비스에서 환불 실패 알림이 두 번 들어왔습니다. 첫 요청의 응답을 받지 못해 같은 알림을 다시 보냈을 수도 있고, 다른 환불 요청에서 같은 장애가 한 번 더 발생했을 수도 있습니다. 두 상황을 구분하려고 **이벤트**와 **사건**을 별도로 저장했습니다.

- **이벤트**는 외부에서 접수한 개별 장애 알림입니다.
- **사건**은 당직자가 담당자를 정하고 확인·해결하는 대응 단위입니다. 하나의 사건에 여러 이벤트가 연결될 수 있습니다.

실행 중인 Spring Boot 서버에 요청을 보내고, 같은 서비스의 데이터를 개발용 MySQL에서 조회한 결과입니다.

| 요청 | HTTP 응답 | DB에서 확인한 결과 |
| --- | --- | --- |
| 첫 환불 실패 알림 접수 | `201 Created` | 이벤트 1건, `OPEN` 사건 1건 생성 |
| 같은 외부 이벤트 번호와 같은 내용으로 재전송 | `200 OK` | 기존 이벤트·사건 ID 반환. 이벤트 1건, 사건 1건 유지 |
| 새 외부 이벤트 번호로 같은 장애 접수 | `200 OK` | 이벤트 2건이 같은 `OPEN` 사건에 연결 |
| 사건 해결 후 같은 장애 재발 | `201 Created` | 이벤트 3건, 사건 2건. 새 사건은 `OPEN` |
| 이미 사용한 외부 이벤트 번호로 제목을 바꿔 전송 | `409 EVENT_ID_CONFLICT` | 이벤트 3건, 사건 2건 유지 |

별도 사건에서는 `oncall-01`이 본인에게 배정한 뒤 `oncall-02`에게 인계했습니다. DB에서 **현재 담당자**는 `oncall-02`, **인계를 수행한 사람**은 `oncall-01`로 확인했습니다. 배정·인계 알림도 각각 `PENDING`, 시도 횟수 `0`으로 등록됐습니다.

[실제 HTTP 시연 및 DB 검증 기록](docs/verification.md#8-2026-12-01-실제-http-전체-시연)

담당자가 사건을 확인한 뒤에도 같은 장애 키의 새 알림은 기존 사건에 쌓입니다. 사건을 해결한 뒤 같은 장애가 재발하면 새 사건을 엽니다.

## 핵심 설계

### 1. 재전송과 장애 재발은 서로 다른 키로 판단합니다

| 판단할 질문 | 기준 | 처리 |
| --- | --- | --- |
| 이미 접수한 이벤트인가? | `serviceKey` + `externalEventId` | 제목과 `incidentKey`까지 같으면 기존 접수 결과 반환. 내용이 다르면 `409` |
| 새 이벤트를 어느 사건에 연결할까? | `serviceKey` + `incidentKey` + 미해결 사건(`OPEN` 또는 `ACKNOWLEDGED`) | 일치하는 사건에 연결. 연결 대상이 없으면 새 사건 생성 |

두 요청이 동시에 들어오면 애플리케이션이 각각 조회한 시점에는 둘 다 기존 데이터가 없다고 판단할 수 있습니다. DB 유니크 제약으로 중복 저장을 제한하고, 저장 경쟁으로 트랜잭션이 롤백되면 기존 결과를 다시 조회하거나 제한된 범위에서 재시도합니다. 새 사건을 만드는 도중 이벤트 저장이 실패하면 사건 생성도 함께 롤백합니다.

[재전송 처리 설계](docs/idempotency.md) · [사건 연결과 동시 접수](docs/incident-grouping.md)

### 2. 담당자와 상태를 변경할 때 이력을 함께 기록합니다

사건은 `OPEN → ACKNOWLEDGED → RESOLVED` 순서로 진행됩니다. 요청자의 신원은 운영자별 Bearer 토큰에서 얻습니다.

| 작업 | 허용 조건 | 저장 결과 |
| --- | --- | --- |
| 배정 | 미배정 `OPEN` 사건에 인증된 운영자가 본인을 배정 | 현재 담당자, 배정 이력, 대기 알림 |
| 인계 | `OPEN` 사건의 현재 담당자가 등록된 다른 운영자에게 인계 | 새 담당자, 인계 이력, 대기 알림 |
| 확인 | 현재 담당자가 `OPEN` 사건을 확인 | `ACKNOWLEDGED`, 확인 이력 |
| 해결 | 현재 담당자가 확인한 사건을 해결 | `RESOLVED`, 해결 이력 |

권한을 검사한 직후에도 다른 요청이 먼저 상태를 변경할 수 있습니다. 이를 고려해 실제 `UPDATE` 조건에도 현재 담당자와 사건 상태를 포함했습니다. 배정·인계에서는 담당자 변경, 수행자 이력, 발송할 알림을 한 트랜잭션으로 저장합니다. 같은 담당자가 확인을 다시 요청한 시연에서는 `200`을 반환했고 추가 이력은 생기지 않았습니다.

[권한 설계](docs/security.md) · [상태 변경 API](docs/api.md)

### 3. 알림 전송 중에는 DB 트랜잭션을 열어 두지 않습니다

외부 HTTP 응답이 늦어질 수 있어 알림 처리를 세 단계로 나눴습니다.

1. **선점** — 작업자가 처리할 알림을 확보하고 선점 정보를 커밋합니다.
2. **전송** — DB 트랜잭션 밖에서 수신 서버를 호출합니다. 같은 알림을 재시도할 때는 같은 `Idempotency-Key`를 전달합니다.
3. **결과 저장** — 별도 트랜잭션에서 선점 토큰과 만료 조건을 확인합니다. 이전 작업자의 늦은 응답이 현재 처리 결과를 덮어쓰는 일을 막습니다.

선점은 최대 3회이며 전송 전 중단도 한 번으로 계산합니다. 수신 서버가 이미 처리한 직후 결과 저장에 실패하면 같은 알림이 다시 전송될 수 있습니다. 이 경우 수신 측에서도 키를 보관하고 중복을 제거해야 합니다.

[알림 전송·재시도·만료 복구 설계](docs/notifications.md)

## 코드 읽기

| 확인할 내용 | 구현 진입점 | 함께 볼 테스트 |
| --- | --- | --- |
| 같은 이벤트의 재전송 | [EventIngestionService](src/main/java/io/github/haneul/incidentdesk/event/EventIngestionService.java) | [재전송 처리](src/test/java/io/github/haneul/incidentdesk/event/EventIngestionServiceIdempotencyTests.java) |
| 동시 접수와 저장 실패 | [이벤트 처리 패키지](src/main/java/io/github/haneul/incidentdesk/event) | [동시 사건 연결](src/test/java/io/github/haneul/incidentdesk/event/EventIngestionServiceGroupingConcurrencyTests.java) · [저장 실패 롤백](src/test/java/io/github/haneul/incidentdesk/event/EventIngestionServiceRollbackTests.java) |
| 담당자와 사건 상태 변경 | [IncidentStatusService](src/main/java/io/github/haneul/incidentdesk/incident/IncidentStatusService.java) | [사건 관련 테스트](src/test/java/io/github/haneul/incidentdesk/incident) |
| 알림 전송과 결과 반영 | [NotificationDispatcher](src/main/java/io/github/haneul/incidentdesk/notification/NotificationDispatcher.java) | [알림 전송 테스트](src/test/java/io/github/haneul/incidentdesk/notification/NotificationDispatcherTests.java) |

운영자는 `GET /api/incidents?status=OPEN&unassigned=true`로 오래된 미배정 사건부터 최대 50건을 조회할 수 있습니다.

## 데이터 모델

| 테이블 | 한 행이 의미하는 것 |
| --- | --- |
| `events` | 접수된 장애 알림 한 건. 연결된 사건 ID와 외부 이벤트 번호를 보관합니다. |
| `incidents` | 대응할 사건 한 건. 현재 상태와 현재 담당자를 관리합니다. |
| `incident_history` | 사건에서 실제로 발생한 변경 한 건. 수행자와 담당자 변경 내역을 기록합니다. |
| `incident_notifications` | 발송할 알림 한 건. 수신자, 전송 상태, 시도 횟수를 관리합니다. |

[테이블 관계와 제약조건](docs/data-model.md)

## 검증 결과와 범위

| 검증 환경 | 확인한 내용 | 결과 |
| --- | --- | --- |
| GitHub Actions · 빈 MySQL | DB 초기화·마이그레이션, 서식 검사, 전체 테스트, 보고서 업로드 | **123건 통과** (`bd7e569`) · [CI 실행](https://github.com/01haneul/incident-desk/actions/runs/47020193637) |
| 실행 중인 서버 · 개발 DB | 이벤트 접수·재전송·충돌, 담당자 배정·인계, 권한 거절, 확인·해결, 이력·알림 등록 | HTTP 응답과 최종 DB 상태 대조 |

시연에는 가상 장애 데이터를 사용했습니다. 실제 서버 시연에서 확인한 알림의 마지막 단계는 **DB의 발송 대기 등록**입니다. HTTP 전송·재시도·복구는 로컬 수신 서버와 테스트 대역을 사용해 검증했습니다. 실제 메일·SMS 도착, 외부 운영 배포, 대규모 부하 성능은 후속 범위입니다.

[전체 검증 기록](docs/verification.md) · [트러블슈팅](docs/troubleshooting.md)

## 로컬 실행

Windows PowerShell, JDK 21, Git, 실행 중인 Docker Desktop을 기준으로 합니다. Spring Boot는 호스트에서 실행하고 MySQL은 Docker Compose로 기동합니다.

### 1. 저장소와 데이터베이스 준비

```powershell
git clone https://github.com/01haneul/incident-desk.git
cd incident-desk

.\scripts\setup-env.ps1
.\scripts\load-env.ps1

docker compose up -d --wait --wait-timeout 180 mysql
docker compose ps
```

`mysql`이 `healthy`로 표시되면 DB가 준비된 상태입니다. 최초 빈 볼륨에서는 초기화 스크립트가 개발 DB `incident_desk`와 테스트 DB `incident_desk_test`를 만들고 SQL `001`~`010`을 적용합니다.

### 2. 서버 시작

```powershell
.\gradlew.bat bootRun
```
서버가 시작되면 브라우저에서 [로컬 API 시연 화면](http://127.0.0.1:8081/)을 여세요. 운영자 토큰으로 사건을 조회하고, 이벤트 접수 API 키로 장애 알림을 보낼 수 있습니다.

`Started IncidentDeskApplication` 로그를 확인한 뒤, 프로젝트 폴더에서 **두 번째 PowerShell**을 열어 실행합니다.

```powershell
.\scripts\load-env.ps1
curl.exe -i http://127.0.0.1:8081/api/health
```

기본 서버 주소는 `http://127.0.0.1:8081`이고 MySQL 호스트 포트는 `3307`입니다. 헬스 API의 `200 OK`와 `status=UP`은 서버가 HTTP 요청에 응답한다는 뜻입니다. DB 저장은 아래 이벤트 접수로 확인할 수 있습니다.

### 3. 같은 이벤트를 두 번 보내기

두 번째 PowerShell에서 아래 블록을 실행하면 첫 접수와 재전송 결과가 한 표에 표시됩니다. 실행할 때마다 새 서비스 키를 만들어 이전 시연 데이터와 구분합니다.

```powershell
$base = 'http://127.0.0.1:8081'
$body = @{
    serviceKey      = 'demo-' + [Guid]::NewGuid().ToString('N')
    incidentKey     = 'payment-refund-failure'
    externalEventId = 'evt-001'
    title           = 'Simulated payment refund failure'
} | ConvertTo-Json -Compress

$request = @{
    Uri             = "$base/api/events"
    Method          = 'Post'
    Headers         = @{ 'X-API-Key' = $env:INGESTION_API_KEY }
    ContentType     = 'application/json; charset=utf-8'
    Body            = [System.Text.Encoding]::UTF8.GetBytes($body)
    UseBasicParsing = $true
    ErrorAction     = 'Stop'
}

$results = foreach ($attempt in 1..2) {
    $response = Invoke-WebRequest @request
    $receipt = $response.Content | ConvertFrom-Json

    [pscustomobject]@{
        Attempt         = $attempt
        HTTP            = $response.StatusCode
        EventId         = $receipt.eventId
        IncidentId      = $receipt.incidentId
        EventCreated    = $receipt.eventCreated
        IncidentCreated = $receipt.incidentCreated
    }
}
$results | Format-Table -AutoSize
```

첫 요청은 `201`과 두 생성 플래그 `True`, 두 번째 요청은 `200`과 두 플래그 `False`가 기대값입니다. 두 응답의 `EventId`와 `IncidentId`는 각각 일치해야 합니다.

같은 터미널에서 생성된 사건도 조회할 수 있습니다.

```powershell
Invoke-RestMethod `
    -Method Get `
    -Uri "$base/api/incidents/$($results[0].IncidentId)" `
    -Headers @{ Authorization = "Bearer $env:OPERATOR_ONCALL_01_TOKEN" }
```

### 4. 자동 검사와 종료

```powershell
.\gradlew.bat check --rerun-tasks
Start-Process .\build\reports\tests\test\index.html
```

`check`는 코드 서식 검사와 전체 테스트를 실행합니다. 종료할 때는 서버 터미널에서 `Ctrl+C`를 누른 뒤 `docker compose down`을 실행합니다. DB 데이터는 Docker 볼륨에 보관됩니다.

### 환경 변수

최초 실행 시 `setup-env.ps1`이 로컬 `.env`를 생성합니다. 새 PowerShell에서는 `load-env.ps1`로 현재 터미널에 설정을 불러옵니다.

| 변수 | 용도 |
| --- | --- |
| `MYSQL_ROOT_PASSWORD` | MySQL 초기화용 관리자 비밀번호 |
| `DB_PASSWORD` | 애플리케이션 DB 계정 비밀번호 |
| `INGESTION_API_KEY` | 이벤트 접수 API의 `X-API-Key` |
| `OPERATOR_ONCALL_01_TOKEN` | 운영자 `oncall-01` 인증 |
| `OPERATOR_ONCALL_02_TOKEN` | 운영자 `oncall-02` 인증 |
| `MYSQL_PORT` | 호스트에서 접속할 MySQL 포트. 기본값 `3307` |

Git에는 `.env.example`을 보관하고 실제 비밀값이 담긴 `.env`는 제외합니다. 기존 Docker 볼륨을 재사용할 경우 `.env`의 비밀번호를 바꿔도 MySQL 계정에는 자동 반영되지 않습니다. 알림 스케줄러는 기본 비활성이며, 전송을 실행하려면 별도 HTTP 수신 서버와 `incident.notification.scheduling-enabled` 설정이 필요합니다.

## 기술 문서

| 목적 | 문서 |
| --- | --- |
| 프로젝트의 사용자, 요구사항, 완료 기준 확인 | [요구사항](docs/requirements.md) |
| 요청·응답 예시와 오류 코드 확인 | [API 계약](docs/api.md) |
| 데이터 구조와 인증 경계 확인 | [데이터 모델](docs/data-model.md) · [보안 설계](docs/security.md) |
| 구현 당시 선택한 방법과 실패 처리 확인 | [재전송 처리](docs/idempotency.md) · [사건 연결](docs/incident-grouping.md) · [알림 복구](docs/notifications.md) |
| 검증 결과와 작업 재현 | [검증 기록](docs/verification.md) · [트러블슈팅](docs/troubleshooting.md) · [인수인계](docs/handoff.md) |

개인 프로젝트로 AI와 함께 구현했습니다. 주요 기술 판단은 관련 코드, 테스트, 실제 시연 기록을 연결해 확인할 수 있도록 정리했습니다.