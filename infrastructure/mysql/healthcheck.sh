#!/usr/bin/env bash
set -euo pipefail

# 실제 앱 계정의 TCP 접속과 마지막 변경의 컬럼 8개를 확인한다.
result=$(MYSQL_PWD="$DB_PASSWORD" mysql --protocol=tcp -h127.0.0.1 -uincident_app -Nse \
    "SELECT COUNT(*) FROM information_schema.COLUMNS
     WHERE TABLE_SCHEMA IN ('incident_desk', 'incident_desk_test')
       AND ((TABLE_NAME = 'incident_history' AND COLUMN_NAME = 'actor_key')
         OR (TABLE_NAME = 'incident_notifications'
           AND COLUMN_NAME IN ('claim_token', 'lease_until', 'last_error_code')))")

[[ "$result" == "8" ]]