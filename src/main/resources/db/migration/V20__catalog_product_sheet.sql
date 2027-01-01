-- Ficha de producto: códigos secundarios, clasificación, unidades, costos y reglas comerciales. Aún no forman parte del XML del comprobante.
ALTER TABLE einvoicing.catalog_item ADD COLUMN details jsonb NOT NULL DEFAULT '{}';
