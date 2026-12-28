-- Credenciales del portal SRI y ejecuciones de sincronización de comprobantes recibidos.
-- La contraseña y la identificación adicional se guardan selladas con el vault AES-256-GCM existente.
CREATE TABLE einvoicing.sri_credential (
    id                  uuid PRIMARY KEY,
    organization_id     uuid NOT NULL,
    issuer_id           uuid NOT NULL REFERENCES einvoicing.issuer(id),
    sealed_additional_id bytea NOT NULL,
    sealed_password     bytea NOT NULL,
    status              varchar(24) NOT NULL DEFAULT 'PENDING',
    credential_version  bigint NOT NULL DEFAULT 1,
    last_authenticated_at timestamptz,
    last_error_code     varchar(64),
    updated_by          text NOT NULL,
    created_at          timestamptz NOT NULL DEFAULT now(),
    updated_at          timestamptz NOT NULL DEFAULT now(),
    UNIQUE (organization_id, issuer_id),
    CHECK (status IN ('PENDING','VALID','INVALID','REQUIRES_USER_ACTION'))
);

CREATE TABLE einvoicing.sri_credential_challenge (
    id              uuid PRIMARY KEY,
    token_hash      char(64) NOT NULL UNIQUE,
    organization_id uuid NOT NULL,
    issuer_id       uuid NOT NULL REFERENCES einvoicing.issuer(id),
    actor_id        text NOT NULL,
    expires_at      timestamptz NOT NULL,
    consumed_at     timestamptz,
    created_at      timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX sri_credential_challenge_expiry_idx
    ON einvoicing.sri_credential_challenge (expires_at) WHERE consumed_at IS NULL;

CREATE TABLE einvoicing.sri_received_sync (
    id              uuid PRIMARY KEY,
    organization_id uuid NOT NULL,
    issuer_id       uuid NOT NULL REFERENCES einvoicing.issuer(id),
    date_from       date NOT NULL,
    date_to         date NOT NULL,
    status          varchar(24) NOT NULL DEFAULT 'PENDING',
    total_found     integer NOT NULL DEFAULT 0,
    imported_count  integer NOT NULL DEFAULT 0,
    duplicate_count integer NOT NULL DEFAULT 0,
    error_code      varchar(64),
    requested_by    text NOT NULL,
    started_at      timestamptz,
    finished_at     timestamptz,
    created_at      timestamptz NOT NULL DEFAULT now(),
    updated_at      timestamptz NOT NULL DEFAULT now(),
    CHECK (date_from <= date_to),
    CHECK (status IN ('PENDING','AUTHENTICATING','EXTRACTING','DOWNLOADING','PROCESSING','COMPLETED','PARTIAL','FAILED','REQUIRES_USER_ACTION','CANCELLED'))
);
CREATE INDEX sri_received_sync_org_idx
    ON einvoicing.sri_received_sync (organization_id, issuer_id, created_at DESC);
-- Una sola sesión del portal SRI por emisor/tenant a la vez; evita invalidaciones y carreras entre consultas.
CREATE UNIQUE INDEX sri_received_sync_one_active_per_issuer
    ON einvoicing.sri_received_sync (organization_id, issuer_id)
    WHERE status IN ('AUTHENTICATING','EXTRACTING','DOWNLOADING','PROCESSING');

ALTER TABLE einvoicing.received_document
    ADD COLUMN IF NOT EXISTS xml_sha256 char(64),
    ADD COLUMN IF NOT EXISTS source varchar(24) NOT NULL DEFAULT 'MANUAL',
    ADD COLUMN IF NOT EXISTS authorization_status varchar(24) NOT NULL DEFAULT 'AUTHORIZED';
