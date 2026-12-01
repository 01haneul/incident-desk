# 보안 설계와 검증 범위

## 1. 적용 범위

단일 조직의 로컬 개발·시연 환경을 기준으로 한다.

| API | 인증 |
| --- | --- |
| GET /api/health | 공개 |
| POST /api/events | X-API-Key |
| /api/incidents/** | 운영자 Bearer 토큰 |

인증에 성공한 뒤 입력 검증과 기능별 권한 검사를 수행한다.

## 2. 이벤트 수집 인증

감시 시스템과 Incident Desk가 수집용 API 키를 공유한다.

- 요청 헤더: X-API-Key
- 서버 설정: INGESTION_API_KEY
- 키가 비어 있으면 웹 서버의 인증 설정 초기화를 실패시킨다.
- 키 누락·잘못된 키·중복 키 헤더는 401로 거절한다.
- 인증 실패 시 이벤트 접수 서비스를 호출하지 않는다.
- 인증 성공 후에도 입력 검증과 중복·충돌 규칙을 적용한다.

인증 실패 응답:

```json
{
  "code": "UNAUTHORIZED",
  "message": "인증 정보가 없거나 올바르지 않습니다.",
  "fieldErrors": []
}
```

응답에는 다음 헤더를 설정한다.

- WWW-Authenticate: ApiKey realm="incident-desk"
- Cache-Control: no-store

## 3. 운영자 인증

기본 설정의 운영자는 oncall-01과 oncall-02다.

| 운영자 | 서버 환경 변수 |
| --- | --- |
| oncall-01 | OPERATOR_ONCALL_01_TOKEN |
| oncall-02 | OPERATOR_ONCALL_02_TOKEN |

요청은 Authorization: Bearer 토큰 형식으로 전달한다.

1. Authorization 헤더가 한 개이고 Bearer 방식인지 확인한다.
2. 토큰을 검증한다.
3. 일치하는 운영자 신원을 서버에서 결정한다.
4. 인증된 신원을 Principal로 컨트롤러에 전달한다.

운영자 토큰은 32자 이상의 허용 형식을 검사하고, 등록한 토큰 중 중복이 있으면 인증 설정 초기화를 실패시킨다.

setup-env.ps1은 각 비밀값에 32바이트 난수를 사용하고 64자의 16진수 문자열로 저장한다.

X-Actor-Key 같은 임의 헤더나 요청 본문의 이름을 요청자 신원으로 사용하지 않는다.

운영자 인증 실패는 401이며 WWW-Authenticate: Bearer realm="incident-desk"를 반환한다.

## 4. 기능별 권한

| 작업 | 권한과 조건 |
| --- | --- |
| 사건·이력 조회 | 인증된 운영자 |
| 담당자 배정 | OPEN 사건에 인증된 본인 배정 |
| 인계 | OPEN 사건의 현재 담당자 |
| 확인 | OPEN 사건의 현재 담당자 |
| 해결 | ACKNOWLEDGED 사건의 현재 담당자 |

현재 담당자가 아닌 요청은 403으로 거절한다.

확인·해결의 같은 상태 재요청에도 현재 담당자 권한을 검사한다.

상태 변경 UPDATE에는 현재 상태와 수행자 조건을 포함한다. 인계 UPDATE에도 현재 담당자 조건을 포함해, 조회 이후 상황이 바뀐 요청이 이전 권한으로 변경하지 못하도록 한다.

성공한 변경에 actor_key를 기록한다. 상태·담당자 변경과 관련 이력·알림 저장은 하나의 트랜잭션으로 처리한다.

등록되지 않은 인계 대상은 400, 현재 상태에서 수행할 수 없는 작업은 권한 확인 후 409다.

## 5. 인증 구현과 비밀값 관리

- SecretVerifier는 SHA-256 다이제스트를 MessageDigest.isEqual로 비교한다.
- 세션·쿠키 인증, 폼 로그인, Basic 로그인은 제공하지 않는다.
- 사건 API는 매 요청의 Bearer 토큰으로 인증한다.
- CSRF 검사는 현재의 명시적인 헤더 인증 구성에서 비활성화했다.
- 인증 방식이 변경되면 관련 설정을 다시 검토해야 한다.

실제 비밀값은 로컬 .env에 보관하고 Git에서 제외한다. .env.example에는 설정 이름만 둔다.

인증 토큰을 교체할 때는 .env 변경 후 load-env.ps1로 환경 변수를 불러오고 서버를 재시작한다.

키·토큰은 URL이나 요청 JSON에 넣지 않는다. 인증 처리 코드는 전달받은 비밀값을 출력하지 않는다.

## 6. DB와 오류 응답

- Docker MySQL은 호스트의 127.0.0.1:3307로 공개한다.
- Spring Boot의 기본 실행 주소는 127.0.0.1:8081이다.
- DB 구조 생성은 초기화 스크립트의 관리자 계정이 수행한다.
- 앱 계정 incident_app에는 개발·테스트 DB의 SELECT, INSERT, UPDATE, DELETE만 부여한다.
- JPA의 자동 테이블 변경 대신 번호가 붙은 SQL로 스키마를 관리한다.

클라이언트 오류 응답은 고정된 code, message, fieldErrors 구조다.

예상하지 못한 오류도 응답에 SQL, 접속 정보, 스택 트레이스, 인증 비밀값을 포함하지 않는다. 서버 예외 로그는 클라이언트 응답과 분리한다.

## 7. 검증 근거

| 테스트 | 확인하는 규칙 |
| --- | --- |
| SecretVerifierTests | 비밀값 검증 |
| OperatorTokenAuthenticatorTests | 토큰과 운영자 신원 연결 |
| IngestionAuthenticationWebTests | 실제 수집 인증 필터의 차단과 전달 |
| OperatorAuthenticationWebTests | 실제 운영자 인증 필터와 공통 응답 |
| OperatorAuthorizationTests | 실제 MySQL에서 권한·변경 결과·수행자 이력·동시 변경 |

HTTP 인증 검사는 실제 필터를 포함한 MockMvc를 사용한다. 권한 통합 검사는 실제 서비스와 MySQL을 사용한다.

2026-12-01 기준 사용자 PC의 Docker DB 대상 전체 테스트 108건이 통과했고, GitHub Actions에서도 코드 서식 검사와 전체 테스트가 통과했다.

- [확인한 CI 실행](https://github.com/01haneul/incident-desk/actions/runs/46551376944)
- [테스트 코드](../src/test/java/io/github/haneul/incidentdesk/security)

## 8. 현재 한계

- 운영자 추가는 설정 변경과 서버 재시작이 필요하다.
- 인증된 운영자 간 서비스별 조회 권한을 분리하지 않았다.
- 수집 API 키는 모든 serviceKey에 사용할 수 있다.
- 토큰의 자동 만료·사용자별 발급·중앙 폐기 기능은 없다.
- 요청 속도 제한과 외부 운영 환경의 보안 검증은 수행하지 않았다.
- 현재 HTTP 실행은 로컬 환경을 기준으로 한다. 외부 환경에서는 HTTPS와 배포 구성을 별도로 검토해야 한다.

운영자는 `incident.operator.tokens.<운영자키>=${환경변수}`로 등록합니다. 인증과 인계 대상 조회가 같은 설정을 사용하며 중복 토큰은 서버 기동 시 거절합니다.
