# 데이터 모델

MySQL 8.0.46과 InnoDB를 사용한다. 개발 DB는 incident_desk, 테스트 DB는 incident_desk_test이며 같은 구조를 사용한다.

시각은 DATETIME(6)에 UTC 기준으로 저장하고 API에서는 UTC Instant 형식으로 응답한다.

## 1. 주요 관계

아래 ERD는 관계와 주요 식별 필드를 표시한다. 전체 컬럼은 뒤의 표에 정리한다.

```mermaid
erDiagram
    incidents ||--o{ events : contains
    incidents ||--o{ incident_history : records
    incidents ||--o{ incident_notifications : queues

    incidents {
        bigint id PK
        varchar service_key
        varchar incident_key
        varchar status
        varchar assignee_key
    }

    events {
        bigint id PK
        bigint incident_id FK
        varchar external_event_id
        varchar incident_key
    }

    incident_history {
        bigint id PK
        bigint incident_id FK
        varchar action_type
        varchar actor_key
    }

    incident_notifications {
        bigint id PK
        bigint incident_id FK
        varchar status
        int attempt_count
        char claim_token
        datetime lease_until
    }
```

각 테이블의 id는 BIGINT AUTO_INCREMENT 기본키다.

## 2. incidents

| 컬럼 | 타입 | NULL | 역할 |
| --- | --- | --- | --- |
| id | BIGINT | 불가 | 사건 ID |
| service_key | VARCHAR(100) | 불가 | 서비스 식별자 |
| title | VARCHAR(200) | 불가 | 최초 사건 제목 |
| status | VARCHAR(20) | 불가 | OPEN, ACKNOWLEDGED, RESOLVED |
| created_at | DATETIME(6) | 불가 | 최초 생성 시각 |
| incident_key | VARCHAR(100) | 허용 | 사건 연결 키, ASCII 대소문자 구분 |
| active_incident_key | VARCHAR(100) | 허용 | 미해결 사건의 연결 키를 계산하는 STORED 생성 컬럼 |
| assignee_key | VARCHAR(100) | 허용 | 현재 담당자, NULL이면 미배정 |

Java에서는 상태를 IncidentStatus enum으로 관리하고 기존 VARCHAR 컬럼에는 이름을 저장한다.

active_incident_key는 OPEN 또는 ACKNOWLEDGED일 때 incident_key이고 그 외에는 NULL이다. 애플리케이션의 쓰기 필드로 매핑하지 않는다.

UNIQUE(service_key, active_incident_key)로 같은 연결 기준의 미해결 사건을 최대 하나로 제한한다.

ACKNOWLEDGED에서는 연결 키를 유지한다. RESOLVED가 되면 연결 키가 해제되어 이후 재발 시 새 OPEN 사건을 만들 수 있다.

## 3. events

| 컬럼 | 타입 | NULL | 역할 |
| --- | --- | --- | --- |
| id | BIGINT | 불가 | 이벤트 ID |
| incident_id | BIGINT | 불가 | incidents.id 참조 |
| service_key | VARCHAR(100) | 불가 | 접수 당시 서비스 |
| title | VARCHAR(200) | 불가 | 접수 당시 제목 |
| received_at | DATETIME(6) | 불가 | 서버 접수 시각 |
| external_event_id | VARCHAR(100) | 허용 | 외부 이벤트 번호, ASCII 대소문자 구분 |
| incident_key | VARCHAR(100) | 허용 | 접수 당시 연결 키, ASCII 대소문자 구분 |

UNIQUE(service_key, external_event_id)로 같은 이벤트의 중복 저장을 제한한다.

external_event_id가 NULL인 행은 여러 개 허용한다. 이 경우 새 이벤트를 저장하되 incident_key에 따라 기존 미해결 사건에 연결할 수 있다.

events.incident_id의 외래키는 사건 삭제를 RESTRICT한다.

## 4. incident_history

| 컬럼 | 타입 | NULL | 역할 |
| --- | --- | --- | --- |
| id | BIGINT | 불가 | 이력 ID |
| incident_id | BIGINT | 불가 | incidents.id 참조 |
| action_type | VARCHAR(20) | 불가 | ASSIGNED, TRANSFERRED, ACKNOWLEDGED, RESOLVED |
| previous_assignee_key | VARCHAR(100) | 허용 | 이전 담당자 |
| new_assignee_key | VARCHAR(100) | 허용 | 새 담당자 |
| actor_key | VARCHAR(100) | 허용 | 실제 수행자 |
| occurred_at | DATETIME(6) | 불가 | 발생 시각 |

기존 이력 중 수행자를 알 수 없는 행은 actor_key=NULL을 유지한다. 새 변경에는 인증된 수행자를 기록한다.

담당자와 수행자는 현재 고정된 운영자 목록으로 검증하며 운영자 테이블과 외래키는 없다.

incident_id의 외래키는 사건 삭제 시 CASCADE다. 이력 삭제 HTTP API는 제공하지 않는다.

## 5. incident_notifications

| 컬럼 | 타입 | NULL | 역할 |
| --- | --- | --- | --- |
| id | BIGINT | 불가 | 알림 ID, 재전송의 Idempotency-Key |
| incident_id | BIGINT | 불가 | incidents.id 참조 |
| recipient_key | VARCHAR(100) | 불가 | 수신 운영자 |
| notification_type | VARCHAR(20) | 불가 | ASSIGNED 또는 TRANSFERRED |
| status | VARCHAR(20) | 불가 | PENDING, PROCESSING, SENT, FAILED |
| attempt_count | INT | 불가 | 선점 횟수, 0~3 |
| next_attempt_at | DATETIME(6) | 불가 | 다음 처리 가능 시각 |
| created_at | DATETIME(6) | 불가 | 생성 시각 |
| claim_token | CHAR(36) | 허용 | 현재 선점의 UUID, ASCII 대소문자 구분 |
| lease_until | DATETIME(6) | 허용 | 선점 만료 시각 |
| last_error_code | VARCHAR(64) | 허용 | 실패 종류 |

DB CHECK 제약조건:

- attempt_count는 0~3이다.
- PROCESSING이면 claim_token과 lease_until이 있어야 한다.
- PENDING·SENT·FAILED이면 claim_token과 lease_until은 NULL이어야 한다.

incident_id의 외래키는 사건 삭제 시 CASCADE다.

현재 사건·이벤트·이력·알림의 삭제 HTTP API는 제공하지 않는다.

## 6. 주요 인덱스

| 인덱스 | 컬럼 | 목적 |
| --- | --- | --- |
| 각 테이블 PRIMARY KEY | id | 식별자 조회 |
| uk_events_service_external | service_key, external_event_id | 재전송 식별과 중복 제한 |
| uk_incidents_service_active | service_key, active_incident_key | 미해결 사건 조회와 중복 제한 |
| idx_events_incident_id | incident_id | 사건별 이벤트 접근 |
| idx_incident_history_order | incident_id, id | 사건별 이력의 커서 조회 |
| idx_notification_due | status, next_attempt_at, id | 대기 알림 조회 |
| idx_notification_lease | status, lease_until, id | 만료된 선점 조회 |

유니크 인덱스는 표의 컬럼 조합에 적용된다. 각 컬럼이 개별적으로 유일하다는 뜻은 아니다.

성능 개선 수치와 대규모 데이터의 실행 계획 비교는 측정하지 않았다.

## 7. 트랜잭션 경계

- 새 사건 생성과 첫 이벤트 저장을 함께 커밋한다.
- 기존 사건 연결에 실패하면 기존 데이터는 보존한다.
- 담당자 변경·대응 이력·발송할 알림을 함께 커밋한다.
- 확인·해결 상태 변경과 이력을 함께 커밋한다.
- 알림 선점과 결과 저장은 각각 별도의 짧은 트랜잭션이다.
- 외부 HTTP 전송은 트랜잭션 없이 수행한다.

## 8. 스키마 변경 파일

| SQL | 내용 |
| --- | --- |
| 001 | 개발 사건·이벤트 |
| 002 | 테스트 DB·테이블과 권한 |
| 003 | 외부 이벤트 번호와 유니크 인덱스 |
| 004 | 사건 연결 키·생성 컬럼·유니크 인덱스 |
| 005 | 현재 담당자 |
| 006 | 알림 |
| 007 | 대응 이력 |
| 008 | 수행자·알림 선점·재시도 제약조건 |
| 009 | 알림 종류를 ASSIGNED·TRANSFERRED로 제한 |
| 010 | 같은 장애 키의 OPEN·ACKNOWLEDGED 사건을 합쳐 최대 1건으로 제한 |

Docker의 빈 데이터 볼륨 최초 초기화에서 번호순으로 적용한다. 기존 DB의 변경은 이미 적용한 SQL을 확인한 뒤 관리한다.