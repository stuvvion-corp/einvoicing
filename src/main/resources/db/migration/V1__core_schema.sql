-- STUVVION Facturación Electrónica — esquema base (app_key stuvfact).
-- Reglas: todo registro lleva organization_id (tenant de Management); montos NUMERIC, nunca float;
-- artefactos y eventos son append-only (trigger). No hay tablas de usuarios ni contraseñas: la identidad es de Management.
CREATE SCHEMA IF NOT EXISTS einvoicing;

CREATE TABLE einvoicing.issuer (
    id                uuid PRIMARY KEY,
    organization_id   uuid        NOT NULL,
    ruc               varchar(13) NOT NULL,
    legal_name        text        NOT NULL,
    trade_name        text,
    matrix_address    text        NOT NULL,
    accounting_required boolean   NOT NULL DEFAULT false,
    special_taxpayer  varchar(13),
    withholding_agent varchar(8),
    rimpe_legend      text,
    environment       smallint    NOT NULL DEFAULT 1,
    active            boolean     NOT NULL DEFAULT true,
    created_at        timestamptz NOT NULL DEFAULT now(),
    updated_at        timestamptz NOT NULL DEFAULT now(),
    version           integer     NOT NULL DEFAULT 0,
    CONSTRAINT issuer_ruc_fmt CHECK (ruc ~ '^[0-9]{13}$'),
    CONSTRAINT issuer_env CHECK (environment IN (1, 2)),
    CONSTRAINT issuer_org_ruc_uq UNIQUE (organization_id, ruc)
);

CREATE TABLE einvoicing.establishment (
    id              uuid PRIMARY KEY,
    organization_id uuid        NOT NULL,
    issuer_id       uuid        NOT NULL REFERENCES einvoicing.issuer(id),
    code            char(3)     NOT NULL,
    address         text        NOT NULL,
    active          boolean     NOT NULL DEFAULT true,
    created_at      timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT establishment_code_fmt CHECK (code ~ '^[0-9]{3}$'),
    CONSTRAINT establishment_uq UNIQUE (issuer_id, code)
);

CREATE TABLE einvoicing.emission_point (
    id               uuid PRIMARY KEY,
    organization_id  uuid        NOT NULL,
    establishment_id uuid        NOT NULL REFERENCES einvoicing.establishment(id),
    code             char(3)     NOT NULL,
    active           boolean     NOT NULL DEFAULT true,
    created_at       timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT emission_point_code_fmt CHECK (code ~ '^[0-9]{3}$'),
    CONSTRAINT emission_point_uq UNIQUE (establishment_id, code)
);

-- Secuencial por (punto de emisión, tipo, ambiente). La asignación es atómica (UPDATE ... RETURNING / upsert).
CREATE TABLE einvoicing.document_sequence (
    emission_point_id uuid        NOT NULL REFERENCES einvoicing.emission_point(id),
    organization_id   uuid        NOT NULL,
    document_type     char(2)     NOT NULL,
    environment       smallint    NOT NULL,
    last_value        bigint      NOT NULL DEFAULT 0,
    updated_at        timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (emission_point_id, document_type, environment),
    CONSTRAINT sequence_env CHECK (environment IN (1, 2)),
    CONSTRAINT sequence_range CHECK (last_value >= 0 AND last_value <= 999999999)
);

-- Certificado de firma. El P12 y su contraseña se guardan SELLADOS (AES-256-GCM, AAD = org|issuer); jamás en claro.
CREATE TABLE einvoicing.certificate (
    id              uuid PRIMARY KEY,
    organization_id uuid        NOT NULL,
    issuer_id       uuid        NOT NULL REFERENCES einvoicing.issuer(id),
    subject         text        NOT NULL,
    serial_hex      text        NOT NULL,
    not_before      timestamptz NOT NULL,
    not_after       timestamptz NOT NULL,
    sealed_p12      bytea       NOT NULL,
    sealed_password bytea       NOT NULL,
    active          boolean     NOT NULL DEFAULT true,
    created_at      timestamptz NOT NULL DEFAULT now(),
    retired_at      timestamptz
);
CREATE UNIQUE INDEX certificate_one_active_uq ON einvoicing.certificate (issuer_id) WHERE active;

CREATE TABLE einvoicing.fiscal_document (
    id                  uuid PRIMARY KEY,
    organization_id     uuid         NOT NULL,
    issuer_id           uuid         NOT NULL REFERENCES einvoicing.issuer(id),
    emission_point_id   uuid         NOT NULL REFERENCES einvoicing.emission_point(id),
    document_type       char(2)      NOT NULL,
    environment         smallint     NOT NULL,
    sequential          integer      NOT NULL,
    access_key          char(49)     NOT NULL,
    schema_version      text         NOT NULL,
    state               text         NOT NULL,
    tax_status          text         NOT NULL DEFAULT 'NONE',
    authorization_number varchar(49),
    authorized_at       timestamptz,
    buyer_id_type       varchar(2)   NOT NULL,
    buyer_id            varchar(20)  NOT NULL,
    buyer_name          text         NOT NULL,
    total               numeric(14,2) NOT NULL,
    request_json        jsonb        NOT NULL,
    request_hash        char(64)     NOT NULL,
    idempotency_key     varchar(100) NOT NULL,
    attempts            integer      NOT NULL DEFAULT 0,
    next_attempt_at     timestamptz,
    deadline_at         timestamptz,
    last_error          text,
    version             integer      NOT NULL DEFAULT 0,
    created_at          timestamptz  NOT NULL DEFAULT now(),
    updated_at          timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT doc_key_fmt CHECK (access_key ~ '^[0-9]{49}$'),
    CONSTRAINT doc_env CHECK (environment IN (1, 2)),
    CONSTRAINT doc_access_key_uq UNIQUE (access_key),
    CONSTRAINT doc_idem_uq UNIQUE (organization_id, idempotency_key),
    CONSTRAINT doc_seq_uq UNIQUE (emission_point_id, document_type, environment, sequential)
);
CREATE INDEX doc_org_created_idx ON einvoicing.fiscal_document (organization_id, created_at DESC, id DESC);
CREATE INDEX doc_pending_idx ON einvoicing.fiscal_document (next_attempt_at)
    WHERE state IN ('SIGNED','SUBMITTING','SUBMISSION_UNCERTAIN','SUBMITTED','PROCESSING');

CREATE TABLE einvoicing.document_artifact (
    id              uuid PRIMARY KEY,
    organization_id uuid        NOT NULL,
    document_id     uuid        NOT NULL REFERENCES einvoicing.fiscal_document(id),
    kind            text        NOT NULL,
    content         bytea       NOT NULL,
    sha256          char(64)    NOT NULL,
    created_at      timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT artifact_kind CHECK (kind IN ('XML_ORIGINAL','XML_SIGNED','XML_AUTHORIZED','SRI_RECEPTION_RESPONSE','SRI_AUTHORIZATION_RESPONSE'))
);
CREATE INDEX artifact_doc_idx ON einvoicing.document_artifact (document_id, kind, created_at DESC);

CREATE TABLE einvoicing.document_event (
    id              bigserial PRIMARY KEY,
    organization_id uuid        NOT NULL,
    document_id     uuid        NOT NULL,
    event_type      text        NOT NULL,
    from_state      text,
    to_state        text,
    detail          jsonb,
    correlation_id  varchar(64),
    created_at      timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX event_doc_idx ON einvoicing.document_event (document_id, id);

-- Outbox transaccional: la fila se inserta en la MISMA transacción que el cambio de estado.
CREATE TABLE einvoicing.outbox (
    id              bigserial PRIMARY KEY,
    organization_id uuid        NOT NULL,
    topic           text        NOT NULL,
    aggregate_id    uuid        NOT NULL,
    payload         jsonb       NOT NULL DEFAULT '{}'::jsonb,
    available_at    timestamptz NOT NULL DEFAULT now(),
    attempts        integer     NOT NULL DEFAULT 0,
    processed_at    timestamptz,
    last_error      text,
    created_at      timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX outbox_ready_idx ON einvoicing.outbox (available_at) WHERE processed_at IS NULL;

-- Artefactos y eventos son inmutables: se corrige con documentos nuevos/eventos nuevos, nunca editando ni borrando.
CREATE FUNCTION einvoicing.forbid_mutation() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'tabla % es append-only', TG_TABLE_NAME;
END $$;
CREATE TRIGGER artifact_immutable BEFORE UPDATE OR DELETE ON einvoicing.document_artifact
    FOR EACH ROW EXECUTE FUNCTION einvoicing.forbid_mutation();
CREATE TRIGGER event_immutable BEFORE UPDATE OR DELETE ON einvoicing.document_event
    FOR EACH ROW EXECUTE FUNCTION einvoicing.forbid_mutation();
-- Un documento autorizado no se borra jamás.
CREATE FUNCTION einvoicing.forbid_doc_delete() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'fiscal_document no admite DELETE';
END $$;
CREATE TRIGGER doc_no_delete BEFORE DELETE ON einvoicing.fiscal_document
    FOR EACH ROW EXECUTE FUNCTION einvoicing.forbid_doc_delete();
