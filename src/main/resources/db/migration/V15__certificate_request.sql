-- Solicitudes de certificado al proveedor (Uanataca). No se guardan fotos, documentos ni datos de contacto del titular;
-- la identificación se conserva para conciliar envíos sin respuesta.
CREATE TABLE einvoicing.certificate_request (
    id                    uuid         PRIMARY KEY,
    organization_id       uuid         NOT NULL,
    issuer_id             uuid         NOT NULL REFERENCES einvoicing.issuer(id),
    idempotency_key       varchar(100) NOT NULL,
    request_hash          char(64)     NOT NULL,
    product_id            uuid         NOT NULL,
    holder_identification varchar(20)  NOT NULL,
    status                varchar(16)  NOT NULL,
    provider_reference    uuid         UNIQUE,
    provider_status       varchar(40),
    detail                varchar(300),
    requested_by          varchar(200) NOT NULL,
    created_at            timestamptz  NOT NULL,
    updated_at            timestamptz  NOT NULL,
    last_checked_at       timestamptz,
    CONSTRAINT certificate_request_status CHECK (status IN ('SUBMITTING','UNCERTAIN','IN_REVIEW','ACTION_REQUIRED','ISSUED','REJECTED','CANCELED','FAILED')),
    CONSTRAINT certificate_request_key_uq UNIQUE (organization_id, idempotency_key)
);
-- Una sola solicitud abierta por emisor: evita pagar dos veces.
CREATE UNIQUE INDEX certificate_request_open_uq ON einvoicing.certificate_request (issuer_id)
    WHERE status IN ('SUBMITTING','UNCERTAIN','IN_REVIEW','ACTION_REQUIRED');
