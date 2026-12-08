-- Registro de auditoría de acciones administrativas y sensibles (ISO/IEC 27001:2022 A.8.15 / A.5.28).
-- Append-only: sin UPDATE ni DELETE. No guarda secretos ni contenido de documentos; solo quién, qué, sobre qué y resultado.
CREATE TABLE einvoicing.audit_log (
    id              uuid PRIMARY KEY,
    organization_id uuid         NOT NULL,
    actor_id        varchar(200) NOT NULL,
    actor_role      varchar(40),
    action          varchar(80)  NOT NULL,
    target_type     varchar(40),
    target_id       varchar(100),
    outcome         varchar(10)  NOT NULL,
    correlation_id  varchar(64),
    detail          text,
    created_at      timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT audit_outcome CHECK (outcome IN ('SUCCESS','DENIED','FAILURE'))
);
CREATE INDEX audit_org_idx ON einvoicing.audit_log (organization_id, created_at DESC);
CREATE TRIGGER audit_immutable BEFORE UPDATE OR DELETE ON einvoicing.audit_log
    FOR EACH ROW EXECUTE FUNCTION einvoicing.forbid_mutation();
