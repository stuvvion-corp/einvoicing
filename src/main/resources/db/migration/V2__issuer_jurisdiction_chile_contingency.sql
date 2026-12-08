-- V2 (delta): jurisdicción del emisor, certificados con metadatos de alta, módulo Chile (SII) y soporte de contingencia.
-- Aditiva: no modifica ni elimina nada de V1.
ALTER TABLE einvoicing.issuer ADD COLUMN jurisdiction char(2) NOT NULL DEFAULT 'EC';
ALTER TABLE einvoicing.issuer ADD CONSTRAINT issuer_jurisdiction_chk CHECK (jurisdiction IN ('EC','CL'));
-- Chile: RUT con dígito verificador (hasta 'NNNNNNNN-K'); el CHECK de RUC de 13 dígitos de V1 aplica solo a EC.
ALTER TABLE einvoicing.issuer DROP CONSTRAINT issuer_ruc_fmt;
ALTER TABLE einvoicing.issuer ALTER COLUMN ruc TYPE varchar(13);
ALTER TABLE einvoicing.issuer ADD CONSTRAINT issuer_tax_id_fmt CHECK (
    (jurisdiction = 'EC' AND ruc ~ '^[0-9]{13}$') OR
    (jurisdiction = 'CL' AND ruc ~ '^[0-9]{7,8}-[0-9K]$'));
-- Chile: giro y actividad económica (obligatorios en el DTE; fuente: instructivo SII, POR VALIDAR contra XSD vigente)
ALTER TABLE einvoicing.issuer ADD COLUMN cl_giro text;
ALTER TABLE einvoicing.issuer ADD COLUMN cl_acteco integer;
ALTER TABLE einvoicing.issuer ADD COLUMN cl_comuna text;
ALTER TABLE einvoicing.issuer ADD COLUMN cl_resolution_number integer;
ALTER TABLE einvoicing.issuer ADD COLUMN cl_resolution_date date;

-- El certificado se carga UNA vez (contraseña verificada al cargar) y queda sellado; nunca se vuelve a pedir.
ALTER TABLE einvoicing.certificate ADD COLUMN uploaded_by text;
ALTER TABLE einvoicing.certificate ADD COLUMN key_algorithm text;
ALTER TABLE einvoicing.certificate ADD COLUMN fingerprint_sha256 char(64);
CREATE INDEX certificate_expiry_idx ON einvoicing.certificate (not_after) WHERE active;

-- ===== Chile: CAF (Código de Autorización de Folios) =====
CREATE TABLE einvoicing.cl_caf (
    id              uuid PRIMARY KEY,
    organization_id uuid        NOT NULL,
    issuer_id       uuid        NOT NULL REFERENCES einvoicing.issuer(id),
    document_type   smallint    NOT NULL,
    folio_from      bigint      NOT NULL,
    folio_to        bigint      NOT NULL,
    next_folio      bigint      NOT NULL,
    authorized_on   date        NOT NULL,
    environment     smallint    NOT NULL,
    caf_xml_sealed  bytea       NOT NULL,   -- <CAF> completo, sellado (AES-GCM)
    private_key_sealed bytea    NOT NULL,   -- RSASK del CAF, sellado
    active          boolean     NOT NULL DEFAULT true,
    created_at      timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT cl_caf_range CHECK (folio_from > 0 AND folio_to >= folio_from AND next_folio >= folio_from AND next_folio <= folio_to + 1),
    CONSTRAINT cl_caf_env CHECK (environment IN (1,2)),
    CONSTRAINT cl_caf_uq UNIQUE (issuer_id, document_type, environment, folio_from)
);
CREATE INDEX cl_caf_active_idx ON einvoicing.cl_caf (issuer_id, document_type, environment) WHERE active;

-- ===== Chile: documento tributario (DTE) =====
CREATE TABLE einvoicing.cl_document (
    id              uuid PRIMARY KEY,
    organization_id uuid          NOT NULL,
    issuer_id       uuid          NOT NULL REFERENCES einvoicing.issuer(id),
    caf_id          uuid          NOT NULL REFERENCES einvoicing.cl_caf(id),
    document_type   smallint      NOT NULL,
    environment     smallint      NOT NULL,
    folio           bigint        NOT NULL,
    state           text          NOT NULL,
    sii_track_id    text,
    sii_status      text,
    receiver_rut    varchar(12)   NOT NULL,
    receiver_name   text          NOT NULL,
    net_amount      numeric(18,0) NOT NULL,
    vat_amount      numeric(18,0) NOT NULL,
    total           numeric(18,0) NOT NULL,
    request_hash    char(64)      NOT NULL,
    idempotency_key varchar(100)  NOT NULL,
    attempts        integer       NOT NULL DEFAULT 0,
    next_attempt_at timestamptz,
    last_error      text,
    version         integer       NOT NULL DEFAULT 0,
    created_at      timestamptz   NOT NULL DEFAULT now(),
    updated_at      timestamptz   NOT NULL DEFAULT now(),
    CONSTRAINT cl_doc_env CHECK (environment IN (1,2)),
    CONSTRAINT cl_doc_folio_uq UNIQUE (issuer_id, document_type, environment, folio),
    CONSTRAINT cl_doc_idem_uq UNIQUE (organization_id, idempotency_key)
);
CREATE INDEX cl_doc_org_idx ON einvoicing.cl_document (organization_id, created_at DESC, id DESC);
CREATE INDEX cl_doc_pending_idx ON einvoicing.cl_document (next_attempt_at)
    WHERE state IN ('SIGNED','SUBMITTING','SUBMISSION_UNCERTAIN','SUBMITTED','PROCESSING');
CREATE TABLE einvoicing.cl_document_artifact (
    id              uuid PRIMARY KEY,
    organization_id uuid        NOT NULL,
    document_id     uuid        NOT NULL REFERENCES einvoicing.cl_document(id),
    kind            text        NOT NULL,
    content         bytea       NOT NULL,
    sha256          char(64)    NOT NULL,
    created_at      timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT cl_artifact_kind CHECK (kind IN ('DTE_XML','ENVIO_DTE_XML','SII_UPLOAD_RESPONSE','SII_STATUS_RESPONSE'))
);
CREATE INDEX cl_artifact_doc_idx ON einvoicing.cl_document_artifact (document_id, kind, created_at DESC);
CREATE TRIGGER cl_artifact_immutable BEFORE UPDATE OR DELETE ON einvoicing.cl_document_artifact
    FOR EACH ROW EXECUTE FUNCTION einvoicing.forbid_mutation();
CREATE TRIGGER cl_doc_no_delete BEFORE DELETE ON einvoicing.cl_document
    FOR EACH ROW EXECUTE FUNCTION einvoicing.forbid_doc_delete();

-- ===== Contingencia (Ecuador): índice para estadísticas de cola por organización =====
CREATE INDEX doc_org_pending_idx ON einvoicing.fiscal_document (organization_id, created_at)
    WHERE state IN ('SIGNED','SUBMITTING','SUBMISSION_UNCERTAIN','SUBMITTED','PROCESSING');
