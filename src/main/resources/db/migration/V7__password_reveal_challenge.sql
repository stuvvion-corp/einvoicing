-- Códigos de un solo uso (enviados por correo) para ver la contraseña del certificado guardado. Solo se guarda el hash con sal.
CREATE TABLE einvoicing.password_reveal_challenge (
    id              uuid        PRIMARY KEY,
    organization_id uuid        NOT NULL,
    issuer_id       uuid        NOT NULL,
    actor_id        text        NOT NULL,
    code_salt       bytea       NOT NULL,
    code_hash       bytea       NOT NULL,
    expires_at      timestamptz NOT NULL,
    attempts        int         NOT NULL DEFAULT 0,
    consumed_at     timestamptz,
    created_at      timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX password_reveal_challenge_lookup_idx
    ON einvoicing.password_reveal_challenge (organization_id, issuer_id, actor_id, created_at DESC);
