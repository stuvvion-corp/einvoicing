CREATE TABLE IF NOT EXISTS sri_portal_credentials (
    org_id UUID PRIMARY KEY,
    ruc VARCHAR(13) NOT NULL,
    encrypted_password TEXT NOT NULL,
    active BOOLEAN NOT NULL DEFAULT TRUE,
    last_sync_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE IF NOT EXISTS received_documents (
    access_key VARCHAR(49) PRIMARY KEY,
    org_id UUID NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    authorization_number VARCHAR(49),
    authorization_date VARCHAR(40),
    issuer_ruc VARCHAR(13),
    issuer_name VARCHAR(300),
    doc_code VARCHAR(2),
    total_amount NUMERIC(14, 2),
    raw_xml TEXT,
    attempts INT NOT NULL DEFAULT 0,
    error_detail TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_received_docs_status_attempts
    ON received_documents (status, attempts, created_at);

CREATE INDEX IF NOT EXISTS idx_received_docs_org_created
    ON received_documents (org_id, created_at DESC);
