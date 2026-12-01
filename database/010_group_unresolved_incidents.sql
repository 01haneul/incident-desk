ALTER TABLE incident_desk.incidents
    MODIFY COLUMN active_incident_key VARCHAR(100)
        CHARACTER SET ascii COLLATE ascii_bin
        GENERATED ALWAYS AS (
            CASE WHEN status IN ('OPEN', 'ACKNOWLEDGED') THEN incident_key
                 ELSE NULL END
        ) STORED;

ALTER TABLE incident_desk_test.incidents
    MODIFY COLUMN active_incident_key VARCHAR(100)
        CHARACTER SET ascii COLLATE ascii_bin
        GENERATED ALWAYS AS (
            CASE WHEN status IN ('OPEN', 'ACKNOWLEDGED') THEN incident_key
                 ELSE NULL END
        ) STORED;
