-- Facturas que se emiten solas cada cierto tiempo. `payload` es la solicitud de factura sin fecha de emisión.
CREATE TABLE einvoicing.recurring_invoice (
    id              uuid PRIMARY KEY,
    organization_id uuid        NOT NULL,
    created_by      text        NOT NULL,
    name            text        NOT NULL,
    payload         jsonb       NOT NULL,
    frequency       text        NOT NULL CHECK (frequency IN ('WEEKLY', 'MONTHLY', 'YEARLY')),
    anchor_day      int         NOT NULL,
    next_run        date        NOT NULL,
    active          boolean     NOT NULL DEFAULT true,
    retry_after     timestamptz,
    last_document_id uuid,
    last_error      text,
    created_at      timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX recurring_invoice_due_idx ON einvoicing.recurring_invoice (next_run) WHERE active;
CREATE INDEX recurring_invoice_org_idx ON einvoicing.recurring_invoice (organization_id);
