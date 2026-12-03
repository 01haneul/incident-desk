# Incident Desk 인수인계

최종 갱신일: 2026-12-03

## 1. 현재 상태

- 이벤트 접수·재전송·미해결 사건 연결 구현
- 담당자 배정·인계·확인·해결과 수행자 이력 구현
- 수집 API 키와 운영자별 Bearer 토큰 인증 구현
- 선점 커밋·HTTP 전송·결과 저장 분리와 만료 복구 구현
- 상태 enum과 단일 접수 메서드로 코드 정리
- Docker MySQL 초기화와 GitHub Actions 구성
- 변경 전 로컬 검사에서 108건 통과. [2026-12-03 CI](https://github.com/01haneul/incident-desk/actions/runs/47025069210)에서는 123건 통과(실패·오류·건너뜀 0).
- GitHub Actions 최초 실행과 핵심 문서 변경 후 실행 통과

현재 인증 구성에서 실제 HTTP 시연을 완료했다. 확인한 범위는 9절에 정리했다.

## 2. 저장소와 확인한 커밋

- 저장소: https://github.com/01haneul/incident-desk
- 기능·Docker 구성: 39d0f89
- CI 구성: 9c1651b
- README·API·보안 문서: 4ffabc8

확인한 CI:

- https://github.com/01haneul/incident-desk/actions/runs/46551376944
- https://github.com/01haneul/incident-desk/actions/runs/46553080061

추가 수정 후 저장 상태는 git status와 해당 커밋의 Actions 결과로 확인한다.

## 3. 실행 환경

- Java 21, Spring Boot 4.2.0, Gradle Wrapper
- MySQL 8.0.46, Docker Desktop
- 서버: 127.0.0.1:8081
- Docker DB: 127.0.0.1:3307
- 개발 DB: incident_desk
- 테스트 DB: incident_desk_test
- DB 구조: SQL 001~010

실제 비밀값은 로컬 .env에 있다. Git에는 .env.example만 저장한다.

새 복제본에서는 setup-env.ps1을 먼저 실행한다. 기존 작업 폴더의 새 터미널에서는 load-env.ps1로 설정을 읽는다.

## 4. 작업 재개 명령

Docker Desktop을 실행한 뒤 프로젝트 PowerShell에서:

```powershell
.\scripts\load-env.ps1
docker compose up -d --wait --wait-timeout 180 mysql
docker compose ps
```

전체 검사를 실제로 재실행하려면:

```powershell
.\gradlew.bat check --rerun-tasks
Start-Process .\build\reports\tests\test\index.html
```

서버 실행:

```powershell
.\scripts\load-env.ps1
.\gradlew.bat bootRun
```

Started IncidentDeskApplication 로그로 서버 시작을 확인한다.

## 5. Docker 명령 인식 문제

설치 전에 열었던 터미널이 이전 PATH를 사용하는 경우 저장된 값을 다시 읽는다.

```powershell
$machinePath = [Environment]::GetEnvironmentVariable("Path", "Machine")
$userPath = [Environment]::GetEnvironmentVariable("Path", "User")
$env:Path = "$machinePath;$userPath"

docker version
```

사용자 PC에서 이 방법으로 Client·Server 연결을 확인했다.

## 6. 유지할 핵심 규칙

- 재전송 기준은 serviceKey + externalEventId다.
- 내용 비교에는 제목과 incidentKey를 포함한다.
- 새 이벤트의 연결 대상은 같은 서비스·키의 미해결 사건(OPEN 또는 ACKNOWLEDGED)이다. RESOLVED 이후 재발하면 새 사건을 생성한다.
- 담당자 신원은 검증한 토큰에서 얻는다.
- 상태 변경 조건에 현재 담당자와 상태를 포함한다.
- 배정·인계의 변경·이력·알림은 함께 저장한다.
- HTTP 알림 전송 중 DB 트랜잭션을 유지하지 않는다.
- 선점은 최대 세 번이다. 선점 토큰은 DB 결과 갱신을 보호한다.
- 외부 부작용의 중복 제거는 수신 시스템의 책임도 필요하다.
- 알림 스케줄러는 기본 비활성이다.

## 7. 변경 후 재검증 순서

1. 현재 코드로 서버 시작.
2. 실제 HTTP 접수·재전송·충돌·인증·배정·인계·확인·해결.
3. 사건 상태·수행자 이력·PENDING 알림을 개발 DB와 대조.
4. 결과를 verification.md에 반영하고 커밋·CI 확인.
5. 요구사항과 증거를 대조해 로컬 백엔드 범위의 최종 완료 판정.

이미 구현된 기능을 다시 만들기 전에 현재 코드와 문서를 확인한다.

## 8. 종료

서버는 실행 터미널에서 Ctrl+C로 종료한다.

```powershell
docker compose down
```

DB 데이터는 Docker 볼륨에 보관한다.

## 9. 2026-12-01 실제 HTTP 시연 결과

현재 인증 구성을 포함한 실제 HTTP 전체 시연을 완료했다.

확인한 범위:

- 접수, 재전송, 충돌, 배정, 권한 거절, 확인, 해결, 인계, 이력, 알림 등록
- 자동 테스트 108건 통과와 실제 서버 시연 결과를 구분해 기록
- 실제 HTTP 시연은 실행 중인 서버와 개발 DB incident_desk 기준
- 알림 스케줄러는 기본 비활성
- 실제 메일/SMS 제공자는 연결하지 않음
- 외부 운영 배포와 부하 성능은 검증하지 않음

현재 로컬 백엔드 시연 범위에서는 접수부터 알림 등록까지 재현 가능하다.

시연 결과를 기록한 커밋 `2b45e33`의 [GitHub Actions 검사](https://github.com/01haneul/incident-desk/actions/runs/46569942888)가 통과했다.

