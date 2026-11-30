#!/usr/bin/env bash
# 비어 있는 데이터 볼륨의 최초 초기화에서만 실행된다.
(
    set -euo pipefail
    : "${DB_PASSWORD:?DB_PASSWORD is required}"
    password_base64=$(printf %s "$DB_PASSWORD" | base64 | tr -d '\n')

    MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql --protocol=socket -uroot <<SQL
CREATE DATABASE incident_desk CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
CREATE DATABASE incident_desk_test CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
SET @password = CONVERT(FROM_BASE64('$password_base64') USING utf8mb4);
SET @statement = CONCAT('CREATE USER ''incident_app''@''localhost'' IDENTIFIED BY ', QUOTE(@password));
PREPARE create_account FROM @statement;
EXECUTE create_account;
DEALLOCATE PREPARE create_account;
SET @statement = CONCAT('CREATE USER ''incident_app''@''%'' IDENTIFIED BY ', QUOTE(@password));
PREPARE create_account FROM @statement;
EXECUTE create_account;
DEALLOCATE PREPARE create_account;
GRANT SELECT, INSERT, UPDATE, DELETE ON incident_desk.* TO 'incident_app'@'localhost', 'incident_app'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON incident_desk_test.* TO 'incident_app'@'localhost', 'incident_app'@'%';
SQL

    for migration in /bootstrap/sql/*.sql; do
        MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql --protocol=socket -uroot < "$migration"
    done
)