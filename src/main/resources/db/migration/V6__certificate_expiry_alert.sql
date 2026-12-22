-- Alertas de caducidad de certificados de firma: una fila por (certificado, umbral) para no repetir avisos tras reinicios.
CREATE TABLE einvoicing.certificate_expiry_alert (
    certificate_id  uuid        NOT NULL REFERENCES einvoicing.certificate(id),
    organization_id uuid        NOT NULL,
    threshold_days  int         NOT NULL,
    alerted_at      timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (certificate_id, threshold_days)
);
CREATE INDEX certificate_not_after_active_idx ON einvoicing.certificate (not_after) WHERE active;
