ALTER TABLE incident_desk.incident_notifications
    ADD CONSTRAINT chk_notification_type
    CHECK (BINARY notification_type IN ('ASSIGNED', 'TRANSFERRED'));

ALTER TABLE incident_desk_test.incident_notifications
    ADD CONSTRAINT chk_notification_type
    CHECK (BINARY notification_type IN ('ASSIGNED', 'TRANSFERRED'));
