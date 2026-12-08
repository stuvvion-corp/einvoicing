-- Flujo de anulación (SRI en línea: solicita el emisor, confirma el receptor). Este sistema lo SIGUE y automatiza plazos/avisos;
-- no hay API pública del SRI documentada para ejecutarlo. Estados en docs/19_ANULACION.md.
CREATE TABLE einvoicing.void_request (
    id               uuid PRIMARY KEY,
    organization_id  uuid         NOT NULL,
    document_id      uuid         NOT NULL REFERENCES einvoicing.fiscal_document(id),
    status           varchar(16)  NOT NULL,
    reason           varchar(300) NOT NULL,
    deadline         date         NOT NULL,
    requested_by     varchar(200) NOT NULL,
    requested_at     timestamptz  NOT NULL DEFAULT now(),
    sri_reference    varchar(100),
    decided_at       timestamptz,
    reminded         boolean      NOT NULL DEFAULT false,
    version          integer      NOT NULL DEFAULT 0,
    CONSTRAINT void_status CHECK (status IN ('REQUESTED','FILED_IN_SRI','CONFIRMED','REJECTED','EXPIRED','CANCELLED'))
);
-- Una sola solicitud abierta por documento.
CREATE UNIQUE INDEX void_request_open_uq ON einvoicing.void_request (document_id) WHERE status IN ('REQUESTED','FILED_IN_SRI');
CREATE INDEX void_request_org_idx ON einvoicing.void_request (organization_id, requested_at DESC);
CREATE INDEX void_request_deadline_idx ON einvoicing.void_request (deadline) WHERE status = 'REQUESTED';
