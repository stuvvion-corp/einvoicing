-- Comprobantes electrónicos recibidos por un emisor (compras y retenciones que le hicieron). Alimentan reportes y ATS.
CREATE TABLE einvoicing.received_document (
    id              uuid PRIMARY KEY,
    organization_id uuid        NOT NULL,
    issuer_id       uuid        NOT NULL REFERENCES einvoicing.issuer(id),
    access_key      char(49)    NOT NULL,
    doc_type        char(2)     NOT NULL,
    supplier_id     varchar(20) NOT NULL,
    supplier_name   text        NOT NULL,
    number          varchar(17) NOT NULL,
    issue_date      date        NOT NULL,
    total           numeric(14,2) NOT NULL,
    support_code    varchar(2)  NOT NULL DEFAULT '01',
    xml             bytea       NOT NULL,
    created_at      timestamptz NOT NULL DEFAULT now(),
    UNIQUE (organization_id, access_key)
);
CREATE INDEX received_document_period_idx ON einvoicing.received_document (organization_id, issuer_id, issue_date);
