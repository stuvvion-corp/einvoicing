-- Espacio de trabajo de Facturación: contactos, catálogo, borradores y sesión de aplicación (SSO de Management).
-- Mismo estilo que V1: uuid, timestamptz, numeric, CHECK/UNIQUE explícitos, organization_id en toda tabla de negocio.

CREATE TABLE einvoicing.contact (
    id              uuid PRIMARY KEY,
    organization_id uuid        NOT NULL,
    kind            varchar(8)  NOT NULL DEFAULT 'CUSTOMER',
    id_type         varchar(2)  NOT NULL,                 -- tabla SRI: 04 RUC, 05 cédula, 06 pasaporte, 07 consumidor final, 08 exterior
    identification  varchar(20) NOT NULL,
    legal_name      text        NOT NULL,
    trade_name      text,
    email           text,
    phone           varchar(30),
    address         text,
    active          boolean     NOT NULL DEFAULT true,
    created_at      timestamptz NOT NULL DEFAULT now(),
    updated_at      timestamptz NOT NULL DEFAULT now(),
    version         integer     NOT NULL DEFAULT 0,
    CONSTRAINT contact_kind CHECK (kind IN ('CUSTOMER','SUPPLIER','BOTH')),
    CONSTRAINT contact_id_type CHECK (id_type IN ('04','05','06','07','08')),
    CONSTRAINT contact_uq UNIQUE (organization_id, id_type, identification)
);
CREATE INDEX contact_name_idx ON einvoicing.contact (organization_id, lower(legal_name));

CREATE TABLE einvoicing.catalog_item (
    id              uuid PRIMARY KEY,
    organization_id uuid        NOT NULL,
    code            varchar(25) NOT NULL,
    name            text        NOT NULL,
    kind            varchar(8)  NOT NULL DEFAULT 'PRODUCT',
    unit_price      numeric(14,6) NOT NULL DEFAULT 0,
    vat_rate        varchar(12) NOT NULL DEFAULT 'FIFTEEN', -- nombre del enum IvaRate
    active          boolean     NOT NULL DEFAULT true,
    created_at      timestamptz NOT NULL DEFAULT now(),
    updated_at      timestamptz NOT NULL DEFAULT now(),
    version         integer     NOT NULL DEFAULT 0,
    CONSTRAINT item_kind CHECK (kind IN ('PRODUCT','SERVICE')),
    CONSTRAINT item_price CHECK (unit_price >= 0),
    CONSTRAINT item_uq UNIQUE (organization_id, code)
);
CREATE INDEX item_name_idx ON einvoicing.catalog_item (organization_id, lower(name));

CREATE TABLE einvoicing.invoice_draft (
    id                uuid PRIMARY KEY,
    organization_id   uuid        NOT NULL,
    created_by        text        NOT NULL,
    emission_point_id uuid,
    buyer_name        text,
    total             numeric(14,2) NOT NULL DEFAULT 0,
    payload           jsonb       NOT NULL,
    created_at        timestamptz NOT NULL DEFAULT now(),
    updated_at        timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX draft_org_idx ON einvoicing.invoice_draft (organization_id, updated_at DESC);

-- Sesión local tras el canje del código SSO de Management. NO es una credencial: no hay contraseña ni JWT propio;
-- solo guarda la identidad ya validada por Management. Se guarda el hash SHA-256 de la cookie, nunca el valor.
CREATE TABLE einvoicing.app_session (
    token_hash      char(64)    PRIMARY KEY,
    organization_id uuid        NOT NULL,
    user_id         uuid        NOT NULL,
    email           text        NOT NULL,
    display_name    text        NOT NULL,
    role            varchar(16) NOT NULL,
    organization_name text      NOT NULL DEFAULT '',
    subscription_status varchar(16) NOT NULL DEFAULT '',
    created_at      timestamptz NOT NULL DEFAULT now(),
    expires_at      timestamptz NOT NULL,
    CONSTRAINT session_role CHECK (role IN ('OWNER','MEMBER'))
);
CREATE INDEX session_exp_idx ON einvoicing.app_session (expires_at);

-- Búsquedas del listado de comprobantes por receptor/RUC.
CREATE INDEX doc_org_buyer_idx ON einvoicing.fiscal_document (organization_id, buyer_id);
CREATE INDEX doc_org_state_idx ON einvoicing.fiscal_document (organization_id, state, created_at DESC);
