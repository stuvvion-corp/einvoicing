-- Proformas: no son comprobantes tributarios. `payload` es la solicitud de factura en la que se convierten.
CREATE TABLE einvoicing.quote (
    id              uuid PRIMARY KEY,
    organization_id uuid          NOT NULL,
    number          bigint        NOT NULL,
    created_by      text          NOT NULL,
    buyer_name      text          NOT NULL,
    total           numeric(14,2) NOT NULL,
    valid_until     date          NOT NULL,
    payload         jsonb         NOT NULL,
    document_id     uuid,
    created_at      timestamptz   NOT NULL DEFAULT now(),
    UNIQUE (organization_id, number)
);
CREATE TABLE einvoicing.quote_sequence (
    organization_id uuid PRIMARY KEY,
    last_number     bigint NOT NULL
);
