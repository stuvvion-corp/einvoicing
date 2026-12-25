-- Claves de API para integradores. Solo se guarda el SHA-256; la clave se muestra una vez al crearla.
CREATE TABLE einvoicing.api_key (
    id              uuid PRIMARY KEY,
    organization_id uuid        NOT NULL,
    name            text        NOT NULL,
    hint            varchar(12) NOT NULL,
    key_hash        char(64)    NOT NULL UNIQUE,
    created_by      text        NOT NULL,
    created_at      timestamptz NOT NULL DEFAULT now(),
    last_used_at    timestamptz,
    revoked_at      timestamptz
);
CREATE INDEX api_key_org_idx ON einvoicing.api_key (organization_id);
