-- Webhooks salientes por organización. El secreto de firma se guarda sellado (AES-GCM, AAD org|endpoint), nunca en claro.
CREATE TABLE einvoicing.webhook_endpoint (
    id              uuid PRIMARY KEY,
    organization_id uuid        NOT NULL,
    url             text        NOT NULL CHECK (url LIKE 'https://%' AND length(url) <= 500),
    secret_sealed   bytea       NOT NULL,
    active          boolean     NOT NULL DEFAULT true,
    created_at      timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX webhook_endpoint_org_idx ON einvoicing.webhook_endpoint (organization_id) WHERE active;
