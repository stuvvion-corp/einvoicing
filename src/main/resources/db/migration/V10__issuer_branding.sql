-- Marca propia de cada emisor para el RIDE y el correo al comprador.
CREATE TABLE einvoicing.issuer_branding (
    issuer_id       uuid PRIMARY KEY REFERENCES einvoicing.issuer (id),
    organization_id uuid        NOT NULL,
    logo            bytea,
    logo_type       text CHECK (logo_type IN ('image/png', 'image/jpeg')),
    email           text,
    phone           text,
    website         text,
    updated_at      timestamptz NOT NULL DEFAULT now()
);
