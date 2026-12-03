# 검증 기록

최종 갱신일: 2026-12-01

## 1. 최신 판정

| 범위 | 확인한 결과 | 판정 |
| --- | --- | --- |
| 사용자 PC Docker MySQL | 8.0.46, 127.0.0.1:3307, healthy | 통과 |
| 전체 자동 검사 | CI와 기존 볼륨 로컬에서 각각 115건, 실패·오류·건너뜀 0건 | 통과 |
| 최초 GitHub Actions 실행 | DB 초기화·서식 검사·전체 테스트·보고서 업로드 | 통과 |
| README·API·보안 문서 변경 후 CI | 작업 success | 통과 |
| 현재 인증 구성을 포함한 실제 HTTP 전체 시연 | 접수·담당자 변경·상태 전이와 개발 DB 대조 완료(8절) | 통과 |
| 외부 운영 배포·실제 메일/SMS·부하 성능 | 현재 검증 범위에 포함하지 않음 | 후속 범위 |

## 2. 변경 전 사용자 PC의 Docker DB 검사 (108건)

- 환경: Windows, Java 21, Docker MySQL 8.0.46
- 테스트 DB: 127.0.0.1:3307/incident_desk_test
- 설정: scripts/load-env.ps1
- 실행 명령: .\gradlew.bat check --rerun-tasks
- 사용자 확인 결과: BUILD SUCCESSFUL
- 보고서: 전체 108건, 실패 0, 오류 0, 건너뜀 0

--rerun-tasks를 사용해 이전 테스트 결과를 재사용하지 않고 실행했다.

## 3. GitHub Actions

### CI 및 기존 볼륨의 로컬 전체 검사

| 환경 | 기준 | 실행 결과 |
| --- | --- | --- |
| GitHub Actions · 빈 MySQL | 2026-12-01, `8909114` | JUnit XML 18개 합계 115건 통과. 실패·오류·건너뜀 0건. 워크플로 1분 21초 |
| Windows · 기존 MySQL 볼륨 | 2026-12-01, `e2acb59` | `check --rerun-tasks --console=plain` 성공. JUnit XML 18개 합계 115건 통과. 실패·오류·건너뜀 0건 |

[CI 실행 및 테스트 보고서](https://github.com/01haneul/incident-desk/actions/runs/46602405641)

### 최초 확인한 실행

- 코드/워크플로 커밋: 9c1651b
- 실행 결과: success
- MySQL 초기화: 성공
- 코드 서식 검사와 전체 테스트: 성공
- test-reports 아티팩트 존재: 확인
- 검사용 DB 정리: 성공

[실행 결과](https://github.com/01haneul/incident-desk/actions/runs/46551376944)

### 핵심 문서 변경 후 실행

- 커밋: 4ffabc8
- 실행 결과: success

[실행 결과](https://github.com/01haneul/incident-desk/actions/runs/46553080061)

CI는 실행마다 임시 비밀값과 빈 MySQL 환경을 준비한다. 실제 운영 비밀값이나 운영 DB를 사용하지 않는다.

## 4. 변경 전 108건의 검사 구성

| 검사 범위 | 실행 건수 |
| --- | ---: |
| 접수·조회 API 계약 | 30 |
| 중복·연결·동시 접수·롤백 | 20 |
| 인증·권한·비밀값 | 45 |
| 알림 전송·선점·복구 | 12 |
| 애플리케이션 컨텍스트 기동 | 1 |
| 합계 | 108 |

### HTTP 계약과 인증

MockMvc로 입력 검증, 응답 JSON, 상태 코드와 예외 응답을 검사한다.

계약 검사 일부는 필터를 비활성화하고 서비스 대역을 사용한다. 인증 검사는 실제 인증 필터를 포함한다.

### 실제 MySQL

서비스와 DB를 연결해 중복 저장 제한, 사건 연결, 조건부 변경, 수행자 이력, 중간 실패 롤백과 알림 선점을 검사한다.

동시 접수는 서비스 호출 두 건의 시점을 조절해 재현한다.

### 알림 HTTP

로컬 HTTP 수신 서버로 요청 JSON, Idempotency-Key와 실패 응답을 검사한다.

결과 DB 오류 후 수신 측 중복 제거는 계약을 모델링한 대역을 사용한다.

## 5. 과거 수동 검증 요약

아래 기록은 당시 구현을 실제 로컬 서버와 개발 DB에서 확인한 결과다.

| 시기 | 확인한 내용 |
| --- | --- |
| 2026-11-24 | 가상 이벤트 접수 201, 사건·이벤트 저장과 시각 일치 |
| 2026-11-25 | 공백 제목 400과 추가 저장 없음, 사건 조회와 오류 응답 |
| 2026-11-26 | 재전송 200, 충돌 409, 다른 이벤트의 같은 OPEN 사건 연결 |
| 2026-11-27 | 배정·인계·확인·해결과 이력, 알림 실패 후 재시도 |
| 2026-11-27 | 별도 빈 MySQL과 새 복제본의 접수·조회·저장 및 전체 테스트 |

초기 수동 검증 이후 운영자 인증과 알림 선점 구조가 변경됐다. 과거 기록을 현재 인증 구성의 실제 HTTP 전체 시연 결과로 확대하지 않는다.

과거 상세 기록은 [문서 변경 전 기록](https://github.com/01haneul/incident-desk/blob/39d0f89222c7ed092543247d8dd06cc978c14da1/docs/verification.md)에서 확인할 수 있다.

## 6. 재현 명령

Docker Desktop을 실행하고 프로젝트 폴더의 PowerShell에서 실행한다.

```powershell
.\scripts\load-env.ps1
docker compose up -d --wait --wait-timeout 180 mysql
.\gradlew.bat check --rerun-tasks
Start-Process .\build\reports\tests\test\index.html
```

새 복제본의 최초 준비는 [README](../README.md)를 따른다.

## 7. 실제 HTTP 재검증 절차

현재 서버를 실행한 뒤 다음 흐름을 확인한다.

1. 인증 없는 사건 조회는 401.
2. 정상 이벤트 접수, 동일 요청 재전송, 다른 내용의 충돌.
3. 본인 배정과 다른 운영자의 권한 없는 변경 거절.
4. 현재 담당자의 인계, 새 담당자의 확인·해결.
5. 사건 상태와 수행자 이력, 알림 등록 결과 대조.

서버 시작, 실제 HTTP 응답, DB 반영과 자동 테스트 결과를 각각 구분해 기록한다.

실제 외부 제공자의 전달 보장, OS 강제 종료, 대규모 부하의 처리량·지연 시간은 검증하지 않았다.

## 8. 2026-12-01 실제 HTTP 전체 시연

현재 인증 구성을 포함한 실제 HTTP 전체 시연을 완료했다.

확인한 범위:

- GET /api/health HTTP 200
- Docker MySQL 컨테이너 healthy
- 이벤트 접수 201
- 동일 이벤트 재전송 200과 DB 중복 없음
- 같은 OPEN 사건으로 반복 이벤트 연결
- RESOLVED 이후 같은 장애 재발 시 새 OPEN 사건 생성
- 같은 외부 이벤트 번호에 다른 내용 전달 시 409 EVENT_ID_CONFLICT
- oncall-01과 oncall-02의 본인 배정
- 현재 담당자 권한이 없는 확인 요청 403
- 확인·해결 상태 전이
- 같은 담당자의 확인 재요청 200과 추가 이력 없음
- RESOLVED 사건에 확인 재요청 시 409 INCIDENT_STATUS_CONFLICT
- oncall-01에서 oncall-02로 인계
- incident_history의 ASSIGNED, ACKNOWLEDGED, RESOLVED, TRANSFERRED 기록 확인
- incident_notifications의 ASSIGNED, TRANSFERRED PENDING 알림 확인

판정:

| 범위 | 판정 |
| --- | --- |
| 현재 인증 구성을 포함한 실제 HTTP 전체 시연 | 통과 |
| 자동 테스트 결과와 실제 서버 시연 결과의 구분 | 완료 |
| 알림 스케줄러 실행과 실제 메일/SMS 전달 | 검증하지 않음 |
| 외부 운영 배포와 부하 성능 | 검증하지 않음 |

이번 검증은 실행 중인 Spring Boot 서버와 개발 DB incident_desk를 대상으로 수행했다. 자동 테스트 통과와 별도로, 실제 HTTP 요청의 응답과 개발 DB의 사건·이력·알림 상태를 대조했다.


## 백엔드 보완 5건 검증 상태

- 통과: 변경 Java 파일의 google-java-format 1.34.1 검사, git diff --check, healthcheck.sh의 bash -n 구문 검사.
- 통과: Java 21에서 인증기와 SecretVerifier를 컴파일하고 운영자 3명의 토큰 인증과 중복 토큰 생성 거절을 확인했다.
- 검증 보류: Gradle 배포본 다운로드가 차단되어 전체 check와 Spring/MySQL 통합 테스트는 실행되지 않았다.
- 검증 보류: MySQL 8.0.46에서 009 적용, 기존 볼륨의 healthcheck, claimDue의 EXPLAIN 실측 및 이 변경의 GitHub Actions 결과.
- 기존 108건은 변경 전 기록이다.

### 2026-12-01 백엔드 보완 후 CI 결과

- 검증 커밋 `bd99415`에서 빈 MySQL 기동과 009를 포함한 마이그레이션, 코드 서식 검사, 전체 테스트가 통과했다.
- 이전 실행에서는 전체 114건 중 알림 종류 제약 테스트 1건이 실패했다. Spring 예외 유형에 대한 가정을 수정하고 MySQL 오류 번호 3819와 제약 이름을 검사한 뒤 재실행해 통과했다.
- 테스트 보고서 업로드를 확인했다. 기존 개발 DB 볼륨에 대한 009 적용과 claimDue 쿼리의 EXPLAIN 실측은 검증 보류다.

[GitHub Actions 실행 결과](https://github.com/01haneul/incident-desk/actions/runs/46592537511)

### 기존 MySQL 볼륨의 009 적용과 알림 조회 계획

2026-12-01, 사용자 PC의 기존 Docker MySQL 8.0.46 볼륨에서 확인했다.

| 확인 항목 | 관찰한 결과 | 판정 |
| --- | --- | --- |
| 적용 전 | 개발·테스트 DB 모두 `chk_notification_type` 적용 건수 0 | 기존 볼륨에 009 미적용 확인 |
| 009 적용 후 | `incident_desk`, `incident_desk_test` 모두 제약 활성화 확인 | 통과 |
| 앱 계정 헬스체크 | `bash /bootstrap/healthcheck.sh` 종료 코드 0 | 통과 |
| `claimDue` 실행 계획 | 009 적용 전 개발 DB 알림 4건에서 `idx_notification_due` 사용, `type=range`, 추정 `rows=5`, 추가 정렬 확인 | 실측 기록 완료 |

[알림 조회 쿼리와 EXPLAIN 결과](notifications.md)

### 2026-12-01 기존 MySQL 볼륨의 010 업그레이드 — 통과

Windows PowerShell에서 기존 Docker MySQL 8.0.46 볼륨을 유지한 채 개발 DB와 테스트 DB를 검사했다. 같은 서비스·장애 키에 OPEN 또는 ACKNOWLEDGED 사건이 둘 이상인 그룹은 두 DB 모두 0건이었다. 010 SQL의 해당 ALTER를 DB별로 적용한 뒤 앱 계정 헬스체크를 실행했다.

```text
incident_desk : 010 적용 완료
incident_desk_test : 010 적용 완료
기존 볼륨 010 검증 통과
```

기능 동작은 별도 새 볼륨의 HTTP 시연에서 확인했다. 첫 알림은 이벤트 1·사건 1(201), 확인 후 반복 알림은 이벤트 2·사건 1(200), 해결 후 재발은 이벤트 3·사건 2(201)였다.

[기존 볼륨 적용 절차](incident-grouping.md) · [010 변경의 main CI](https://github.com/01haneul/incident-desk/actions/runs/46599117046)

### 2026-12-02 로컬 API 시연 화면 검증

- 사건 #1 → #3을 연속 선택한 뒤, 목록의 선택 표시와 오른쪽 상세가 모두 사건 #3(OPEN)으로 유지되는 것을 확인했다.

- 2026-12-02 · Chrome DevTools의 Network 기록을 비운 뒤 사건 #3을 한 번 선택했다. `GET /api/incidents/3`과 `GET /api/incidents/3/history`가 각각 200으로 응답했고, `GET /api/incidents` 목록 재조회는 발생하지 않았다.