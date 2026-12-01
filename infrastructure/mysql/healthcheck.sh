#!/usr/bin/env bash
set -euo pipefail

# 두 DB 모두 마지막 마이그레이션의 CHECK를 적용해야 준비 완료다.
result=$(MYSQL_PWD="$DB_PASSWORD" mysql --protocol=tcp -h127.0.0.1 -uincident_app -Nse \
    "SELECT COUNT(*) FROM information_schema.TABLE_CONSTRAINTS
     WHERE CONSTRAINT_SCHEMA IN ('incident_desk', 'incident_desk_test')
       AND TABLE_NAME = 'incident_notifications'
       AND CONSTRAINT_TYPE = 'CHECK' AND ENFORCED = 'YES'
       AND CONSTRAINT_NAME = 'chk_notification_type'")

[[ "$result" == "2" ]]
