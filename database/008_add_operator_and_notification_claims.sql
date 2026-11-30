-- 기존 이력의 수행자는 알 수 없으므로 NULL을 유지한다.
ALTER TABLE incident_desk.incident_history
    ADD COLUMN actor_key VARCHAR(100) NULL;

ALTER TABLE incident_desk_test.incident_history
    ADD COLUMN actor_key VARCHAR(100) NULL;

-- 전송 선점 정보와 재시도 제한을 추가한다.
ALTER TABLE incident_desk.incident_notifications
    ADD COLUMN claim_token CHAR(36)
        CHARACTER SET ascii COLLATE ascii_bin NULL,
    ADD COLUMN lease_until DATETIME(6) NULL,
    ADD COLUMN last_error_code VARCHAR(64) NULL,
    ADD INDEX idx_notification_lease (status, lease_until, id),
    ADD CONSTRAINT chk_notification_claim CHECK (
        (
            status = 'PROCESSING'
            AND claim_token IS NOT NULL
            AND lease_until IS NOT NULL
        )
        OR (
            status IN ('PENDING', 'SENT', 'FAILED')
            AND claim_token IS NULL
            AND lease_until IS NULL
        )
    ),
    ADD CONSTRAINT chk_notification_attempts
        CHECK (attempt_count BETWEEN 0 AND 3);

ALTER TABLE incident_desk_test.incident_notifications
    ADD COLUMN claim_token CHAR(36)
        CHARACTER SET ascii COLLATE ascii_bin NULL,
    ADD COLUMN lease_until DATETIME(6) NULL,
    ADD COLUMN last_error_code VARCHAR(64) NULL,
    ADD INDEX idx_notification_lease (status, lease_until, id),
    ADD CONSTRAINT chk_notification_claim CHECK (
        (
            status = 'PROCESSING'
            AND claim_token IS NOT NULL
            AND lease_until IS NOT NULL
        )
        OR (
            status IN ('PENDING', 'SENT', 'FAILED')
            AND claim_token IS NULL
            AND lease_until IS NULL
        )
    ),
    ADD CONSTRAINT chk_notification_attempts
        CHECK (attempt_count BETWEEN 0 AND 3);