# API 계약

기본 주소: http://127.0.0.1:8081

JSON 요청은 Content-Type: application/json을 사용한다. 식별자와 시각은 예시이며 실제 값은 서버에서 생성한다.

## 1. 인증

| 대상 | 인증 |
| --- | --- |
| GET /api/health | 인증 없음 |
| POST /api/events | X-API-Key |
| /api/incidents/** | Authorization: Bearer 토큰 |

기본 설정의 운영자는 oncall-01과 oncall-02다. 서버가 검증한 토큰으로 요청자 신원을 결정한다.

인증이 필요한 API는 인증 성공 후 입력값과 권한을 검사한다. 인증 실패는 401 UNAUTHORIZED다.

## 2. 장애 이벤트 접수

POST /api/events

```json
{
  "serviceKey": "payment-api",
  "externalEventId": "evt-001",
  "incidentKey": "payment-approval-failure",
  "title": "Payment approval failed"
}
```

### 입력 규칙

| 필드 | 규칙 |
| --- | --- |
| serviceKey | 필수, 1~100자, 영문 소문자·숫자·하이픈 |
| title | 필수, 1~200자, 공백만으로 구성할 수 없음 |
| externalEventId | 선택, null 허용, 제공 시 1~100자 |
| incidentKey | 선택, null 허용, 제공 시 1~100자 |

externalEventId와 incidentKey는 영문 대소문자·숫자·점·밑줄·콜론·하이픈을 허용한다. 대소문자를 구분한다.

입력값을 자동으로 잘라내거나 공백을 제거하지 않는다. receivedAt은 서버가 UTC로 기록한다.

### 접수 판단

1. 외부 이벤트 번호가 있으면 serviceKey + externalEventId로 기존 이벤트를 찾는다.
2. 기존 이벤트가 있고 제목과 incidentKey가 같으면 기존 접수 결과를 반환한다.
3. 제목이나 incidentKey가 다르면 409 EVENT_ID_CONFLICT다.
4. 새 이벤트이고 incidentKey가 있으면 같은 서비스·연결 키의 미해결 사건(OPEN 또는 ACKNOWLEDGED)을 찾는다.
5. 해당 미해결 사건이 있으면 새 이벤트를 연결하고, 없으면 사건을 생성한다.

외부 이벤트 번호가 없으면 매번 새 이벤트를 생성한다. 이때도 incidentKey가 있으면 기존 미해결 사건에 연결할 수 있다.

### 성공 응답

성공 응답의 Location은 /api/incidents/{incidentId}다.

```json
{
  "eventId": 10,
  "incidentId": 20,
  "status": "OPEN",
  "receivedAt": "2026-12-01T00:30:00.123456Z",
  "eventCreated": true,
  "incidentCreated": true
}
```

| 처리 결과 | HTTP | eventCreated | incidentCreated |
| --- | --- | --- | --- |
| 새 사건과 이벤트 생성 | 201 | true | true |
| 기존 미해결 사건에 새 이벤트 연결 | 200 | true | false |
| 동일 이벤트 재전송 | 200 | false | false |

재전송의 eventId, incidentId, receivedAt은 원래 저장한 값을 사용한다. status는 응답 시 조회한 사건의 상태다.

같은 사건에 새 이벤트를 연결해도 사건의 대표 제목과 생성 시각은 유지한다. 개별 이벤트에는 각 접수 당시의 제목과 연결 키를 보관한다.

새 사건 생성과 이벤트 저장은 함께 커밋한다. 저장 실패 시 새 사건만 남는 부분 저장을 롤백한다.

## 3. 서버 응답 확인

GET /api/health

HTTP 200:

```json
{
  "status": "UP",
  "service": "incident-desk"
}
```

애플리케이션의 HTTP 응답 여부를 확인한다. DB 연결 상태는 검사하지 않는다.

## 4. 사건 상세 조회

GET /api/incidents/{incidentId}

운영자 Bearer 토큰이 필요하다.

HTTP 200:

```json
{
  "incidentId": 20,
  "serviceKey": "payment-api",
  "title": "Payment approval failed",
  "status": "OPEN",
  "assigneeKey": null,
  "createdAt": "2026-12-01T00:30:00.123456Z"
}
```

존재하지 않는 사건은 404 INCIDENT_NOT_FOUND다.

incidentId는 Long 범위의 양의 정수여야 한다. 0·음수·문자·범위 초과는 400 INVALID_REQUEST다.

## 5. 담당자 배정

POST /api/incidents/{incidentId}/assign

```json
{
  "assigneeKey": "oncall-01"
}
```

- OPEN 상태의 미배정 사건에 본인을 배정한다.
- assigneeKey는 인증된 요청자의 신원과 같아야 한다.
- 다른 운영자를 본문에 지정하면 403 FORBIDDEN이다.
- 같은 운영자가 이미 배정된 OPEN 사건에 같은 요청을 보내면 200이며 추가 이력·알림을 만들지 않는다.
- 현재 상태에서 배정할 수 없으면 권한 확인 후 409로 거절한다.

HTTP 200:

```json
{
  "incidentId": 20,
  "assigneeKey": "oncall-01"
}
```

## 6. 담당자 인계

POST /api/incidents/{incidentId}/transfer

```json
{
  "nextAssignee": "oncall-02"
}
```

- OPEN 사건의 현재 담당자만 인계할 수 있다.
- 대상은 등록된 다른 운영자여야 한다.
- 등록되지 않은 대상은 400 INVALID_REQUEST다.
- 본인에게 인계하거나 인계할 수 없는 상태면 409 INCIDENT_STATUS_CONFLICT다.
- 현재 담당자가 아닌 요청자는 403 FORBIDDEN이다.
- 직전의 동일 인계를 재전송하면 예외적으로 200을 반환한다. 아래 인계 재전송 규칙을 따른다.

HTTP 200:

```json
{
  "incidentId": 20,
  "assigneeKey": "oncall-02"
}
```

배정과 인계의 요청 값은 영문 소문자·숫자·하이픈 1~100자이며 필수다.

담당자 변경, 성공 이력, PENDING 알림은 하나의 트랜잭션으로 저장한다.

## 7. 사건 확인과 해결

요청 본문 없이 호출한다.

| 요청 | 허용되는 전이 |
| --- | --- |
| POST /api/incidents/{incidentId}/acknowledge | OPEN → ACKNOWLEDGED |
| POST /api/incidents/{incidentId}/resolve | ACKNOWLEDGED → RESOLVED |

현재 담당자만 수행할 수 있다.

확인 성공은 HTTP 200이다.

```json
{
  "incidentId": 20,
  "status": "ACKNOWLEDGED"
}
```

해결 성공도 같은 구조로 status=RESOLVED를 반환한다.

같은 현재 담당자가 같은 목표 상태를 재요청하면 200이며 추가 이력을 생성하지 않는다. 현재 담당자가 아니면 같은 상태의 재요청도 403이다.

허용되지 않는 전이는 409 INCIDENT_STATUS_CONFLICT다. 상태 변경과 이력 저장은 함께 커밋한다.

## 8. 대응 이력 조회

GET /api/incidents/{incidentId}/history?afterId=0

운영자 Bearer 토큰이 필요하다.

- afterId 기본값은 0이다.
- Long 범위의 0 이상 정수여야 한다.
- historyId가 afterId보다 큰 이력을 ID 오름차순으로 최대 50건 반환한다.
- 이어서 조회할 때 마지막으로 받은 historyId를 afterId로 사용한다.
- 이력이 없으면 빈 배열을 반환한다.
- 사건 자체가 없으면 404다.

HTTP 200:

```json
[
  {
    "historyId": 1,
    "actionType": "ASSIGNED",
    "previousAssigneeKey": null,
    "newAssigneeKey": "oncall-01",
    "actorKey": "oncall-01",
    "occurredAt": "2026-12-01T00:31:00Z"
  }
]
```

actionType은 ASSIGNED, TRANSFERRED, ACKNOWLEDGED, RESOLVED다.

기존 이력 중 수행자를 알 수 없는 행의 actorKey는 null일 수 있다.

## 9. 오류 응답

공통 구조는 code, message, fieldErrors다.

입력 오류 예시:

```json
{
  "code": "INVALID_REQUEST",
  "message": "입력값을 확인해주세요.",
  "fieldErrors": [
    {
      "field": "title",
      "message": "제목은 공백일 수 없습니다."
    }
  ]
}
```

| HTTP | code | 대표 조건 |
| --- | --- | --- |
| 400 | INVALID_REQUEST | 입력 검증 실패, 잘못된 JSON·식별자 |
| 400 | INVALID_REQUEST | 등록되지 않은 운영자 지정 |
| 401 | UNAUTHORIZED | 인증 누락 또는 잘못된 키·토큰 |
| 403 | FORBIDDEN | 본인 배정 규칙 위반 또는 현재 담당자 권한 없음 |
| 404 | INCIDENT_NOT_FOUND | 사건 없음 |
| 409 | EVENT_ID_CONFLICT | 같은 외부 이벤트 번호에 다른 내용 |
| 409 | INCIDENT_STATUS_CONFLICT | 현재 상태에서 수행할 수 없는 작업 |
| 500 | INTERNAL_ERROR | 예상하지 못한 서버 오류 |

등록되지 않은 운영자는 message="등록되지 않은 운영자입니다."로 응답한다.

필드별 오류가 없으면 fieldErrors는 빈 배열이다. 오류 응답에 SQL, DB 접속 정보, 스택 트레이스, 인증 비밀값을 포함하지 않는다.

인계 응답을 잃은 경우 같은 토큰과 대상으로 재요청할 수 있다. 현재 담당자가 요청 대상이며 사건의 마지막 이력이 같은 수행자의 동일 인계이면 200을 반환하고 이력과 알림을 추가하지 않는다. 이후 다른 담당자에게 인계했다면 이전 수행자의 재요청은 403이다.

배정 요청의 `assigneeKey`는 향후 관리자 배정용으로 남겨 둔 필드다. 현재는 인증된 본인 키만 허용한다.

## 사건 목록

`GET /api/incidents?status=OPEN&unassigned=true`는 운영자 Bearer 토큰이 필요하다(누락 시 401). status와 unassigned는 선택값이다. true는 미배정, false는 배정, 생략은 전체다. createdAt, incidentId 오름차순으로 최대 50개를 JSON 배열로 반환한다. 항목에는 incidentId, serviceKey, title, status, assigneeKey, createdAt이 포함된다.

첫 페이지는 afterId를 생략하거나 0으로 요청한다. 다음 페이지는 같은 필터에 직전 응답의 마지막 incidentId를 afterId로 전달한다. 서버는 해당 사건의 (createdAt, incidentId) 다음부터 반환한다. 빈 배열 또는 50건 미만이면 마지막 페이지다. 음수는 400, 존재하지 않는 양수 커서는 빈 배열이다. 페이지 사이에 배정이나 상태가 바뀌면 다음 조회의 필터 결과도 달라질 수 있다.
