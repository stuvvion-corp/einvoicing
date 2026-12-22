-- Observabilidad para el cliente. Solo metadatos: sin cuerpos, sin IP y sin la ruta real, que puede llevar cédulas, RUC o claves de acceso.
CREATE TABLE einvoicing.api_request_log (
    id              bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    organization_id uuid         NOT NULL,
    request_id      uuid         NOT NULL,
    method          varchar(8)   NOT NULL,
    route           varchar(200) NOT NULL,              -- patrón: /api/v1/invoices/{id}
    status          smallint     NOT NULL,
    duration_ms     integer      NOT NULL,
    error_code      varchar(80),                        -- `code` del problem+json, nunca el mensaje
    user_agent      varchar(255),
    created_at      timestamptz  NOT NULL
);
CREATE INDEX api_request_log_org_time_idx ON einvoicing.api_request_log (organization_id, created_at DESC);
CREATE INDEX api_request_log_time_idx ON einvoicing.api_request_log (created_at);

-- Un intento de entrega de webhook. Sin FK: el historial sobrevive al destino.
CREATE TABLE einvoicing.webhook_delivery (
    id              bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    organization_id uuid         NOT NULL,
    endpoint_id     uuid         NOT NULL,
    event_id        varchar(80)  NOT NULL,
    event_type      varchar(60)  NOT NULL,
    document_id     uuid         NOT NULL,
    status          smallint,                           -- NULL: no hubo respuesta HTTP
    error           varchar(80),
    duration_ms     integer      NOT NULL,
    created_at      timestamptz  NOT NULL
);
CREATE INDEX webhook_delivery_org_time_idx ON einvoicing.webhook_delivery (organization_id, created_at DESC);
CREATE INDEX webhook_delivery_time_idx ON einvoicing.webhook_delivery (created_at);
