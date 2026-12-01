# 반복 이벤트의 미해결 사건 연결

## 1. 목적

같은 장애에 대한 별개의 알림을 이벤트로 보관하면서 하나의 미해결 사건에 연결한다.

재전송은 같은 이벤트의 재수신이고, 사건 연결은 서로 다른 이벤트를 같은 대응 단위로 묶는 처리다.

## 2. 연결 기준

- serviceKey와 incidentKey가 같고 상태가 OPEN 또는 ACKNOWLEDGED인 사건을 찾는다.
- incidentKey는 선택값이며 대소문자를 구분한다.
- 키가 있으면 1~100자의 영문·숫자·점·밑줄·콜론·하이픈을 허용한다.
- 제목이 달라도 연결 기준이 같으면 같은 미해결 사건에 연결한다.
- 사건의 최초 제목과 생성 시각을 유지한다.
- 각 이벤트에는 접수 당시 제목과 incidentKey를 저장한다.

연결 대상은 OPEN과 ACKNOWLEDGED다. RESOLVED는 연결 대상에서 제외하며, 같은 키의 미해결 사건이 없으면 새 OPEN 사건을 만든다.

동일 외부 이벤트의 재전송은 상태가 바뀌어도 원래 사건의 접수 결과를 사용한다.

## 3. 접수 순서와 응답

재전송을 먼저 판별한 뒤 새 이벤트의 연결 대상을 찾는다.

| 처리 | HTTP | eventCreated | incidentCreated |
| --- | --- | --- | --- |
| 새 사건과 이벤트 | 201 | true | true |
| 기존 미해결 사건에 새 이벤트 | 200 | true | false |
| 같은 이벤트 재전송 | 200 | false | false |

같은 외부 이벤트 번호에 제목이나 incidentKey가 다르면 409다.

externalEventId가 없으면 새 이벤트를 생성한다. incidentKey가 있으면 기존 미해결 사건에 연결할 수 있다.

incidentKey가 없고 재전송도 아니면 새 사건과 이벤트를 생성한다.

## 4. DB 제약조건

incidents.active_incident_key는 다음과 같이 계산되는 STORED 생성 컬럼이다.

- OPEN·ACKNOWLEDGED: incident_key
- 그 외: NULL

UNIQUE(service_key, active_incident_key)로 같은 기준의 미해결 사건 중복을 제한한다.

애플리케이션은 생성 컬럼에 직접 값을 쓰지 않는다.

## 5. 동시 생성과 실패 처리

- 사건 생성과 이벤트 저장을 함께 커밋한다.
- 새 사건 생성 후 이벤트 저장에 실패하면 새 사건도 롤백한다.
- 기존 사건에 이벤트를 추가하다 실패하면 기존 사건과 기존 이벤트를 보존한다.
- 동시 요청의 미해결 사건 유니크 충돌은 롤백 이후 새 트랜잭션에서 한 번 재시도한다.
- 같은 외부 이벤트가 먼저 생성됐으면 재전송 결과 재사용을 우선한다.
- 다른 종류의 DB 오류는 무조건 재시도하지 않는다.

## 6. 검증 근거

- 같은 연결 기준의 다른 이벤트: 사건 1건, 이벤트 2건
- 다른 서비스·다른 키·대소문자가 다른 키: 별도 사건
- 같은 외부 번호의 연결 키 변경: 409와 추가 저장 없음
- 같은 기준의 동시 접수: 미해결 사건 중복 생성 방지
- 신규 사건과 기존 사건 연결의 이벤트 저장 실패: 롤백 확인
- 확인 후 반복 이벤트는 기존 사건에 연결하고, 해결 후 재발은 새 OPEN 사건을 생성

관련 검사:

- [사건 연결](../src/test/java/io/github/haneul/incidentdesk/event/EventIngestionServiceGroupingTests.java)
- [동시 사건 연결](../src/test/java/io/github/haneul/incidentdesk/event/EventIngestionServiceGroupingConcurrencyTests.java)
- [기존 사건 롤백](../src/test/java/io/github/haneul/incidentdesk/event/ExistingIncidentRollbackTests.java)
- [DB 변경](../database/004_add_incident_grouping.sql)

## 7. 선택 이유와 한계

서비스만으로 묶으면 서로 다른 장애가 합쳐질 수 있고, 제목으로 묶으면 문구 변화에 따라 같은 장애가 나뉠 수 있다.

감시 시스템이 제공하는 incidentKey를 사용하므로 발신 시스템의 키 부여 규칙이 정확해야 한다.

담당자의 확인은 대응 시작을 뜻한다. 확인 후에도 같은 장애의 이벤트를 한 사건에 모으고, 해결한 시점에 연결 키를 해제한다.

[미해결 사건 연결 마이그레이션](../database/010_group_unresolved_incidents.sql)

## 8. 기존 009 볼륨에 010 적용

빈 볼륨에서는 초기화 스크립트가 SQL을 번호순으로 실행한다. 기존 볼륨은 초기화를 건너뛴다. 따라서 009까지 적용된 DB는 MySQL이 실행 중이어도 010을 요구하는 헬스체크에서 실패할 수 있다.

기존 데이터를 유지한 채 마이그레이션하려면 서버와 테스트의 DB 쓰기를 잠시 중단한다. 해당 볼륨을 사용하던 프로젝트 폴더에서 MySQL만 시작한다. 이 단계에서는 `--wait`를 생략한다.

```powershell
docker compose up -d mysql
```

다음 쿼리를 개발·테스트 DB 각각에 실행한다. `incident_key`가 NULL인 사건은 그룹화 대상에서 제외한다. 같은 서비스·키의 미해결 사건이 둘 이상이면 010의 유니크 제약과 충돌한다.

```powershell
$query = @"
SELECT service_key, incident_key, COUNT(*) AS active_count,
       GROUP_CONCAT(id ORDER BY id) AS incident_ids
FROM incidents
WHERE status IN ('OPEN', 'ACKNOWLEDGED') AND incident_key IS NOT NULL
GROUP BY service_key, incident_key
HAVING COUNT(*) > 1;
"@
foreach ($db in 'incident_desk', 'incident_desk_test') {
    Write-Host $db
    $query | docker compose exec -T mysql sh -c 'export MYSQL_PWD=$DB_PASSWORD; exec mysql -uincident_app --table $1' sh $db
    if ($LASTEXITCODE -ne 0) { throw "조회 실패: $db" }
}
```

양쪽 조회가 성공하고 결과 행이 모두 0건일 때만 다음 명령을 실행한다. 충돌 행이 있으면 출력된 사건 ID로 담당자와 대응 이력을 검토하고 충돌을 해소한 뒤 다시 조회한다.

```powershell
docker compose exec -T mysql sh -c 'export MYSQL_PWD=$MYSQL_ROOT_PASSWORD; exec mysql -uroot < /bootstrap/sql/010_group_unresolved_incidents.sql'
if ($LASTEXITCODE -eq 0) {
    docker compose up -d --wait --wait-timeout 180 mysql
}
```

두 DB의 `ALTER TABLE`은 개별적으로 커밋된다. 중간에 실패했다면 각 DB에서 `SHOW CREATE TABLE incidents`로 `active_incident_key`의 생성 식을 확인한다. `ACKNOWLEDGED`가 아직 포함되지 않은 DB에만 010 파일의 해당 `ALTER TABLE`을 적용한 뒤 헬스체크를 다시 실행한다.

## 9. 마이그레이션 이력 관리의 한계와 개선 계획

번호가 붙은 SQL 원본은 Git에서 관리한다. 빈 볼륨은 자동 초기화하고 기존 DB에는 필요한 변경을 수동 적용한다. 현재 헬스체크는 두 DB의 009 제약과 010 생성 식을 검사한다. 각 SQL의 적용 시각·순서·체크섬은 기록하지 않으므로 헬스체크만으로 전체 적용 이력을 확인할 수 없다.

후속 개선 후보는 Flyway다. 도입 전에는 기존 개발·테스트 스키마의 실제 상태를 대조해 기준 버전을 정한다. 빈 DB 설치와 기존 볼륨 업그레이드를 각각 검증하고, 이후 스키마별 이력 테이블에서 적용 버전과 체크섬을 확인한다.
