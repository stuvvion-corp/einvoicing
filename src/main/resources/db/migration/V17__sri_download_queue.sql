CREATE TABLE einvoicing.sri_download (
    id              uuid PRIMARY KEY,
    organization_id uuid NOT NULL,
    issuer_id       uuid NOT NULL REFERENCES einvoicing.issuer(id),
    access_key      char(49) NOT NULL,
    status          varchar(16) NOT NULL DEFAULT 'PENDING',
    attempts        integer NOT NULL DEFAULT 0,
    next_attempt_at timestamptz NOT NULL DEFAULT now(),
    last_error      text,
    created_at      timestamptz NOT NULL DEFAULT now(),
    updated_at      timestamptz NOT NULL DEFAULT now(),
    UNIQUE (organization_id, access_key),
    CHECK (status IN ('PENDING','DOWNLOADING','DONE','FAILED'))
);
CREATE INDEX sri_download_due_idx ON einvoicing.sri_download (next_attempt_at) WHERE status IN ('PENDING','DOWNLOADING');
