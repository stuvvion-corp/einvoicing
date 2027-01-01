-- Ficha del producto como en un catálogo comercial: descripción e imagen. No forman parte del XML del comprobante.
ALTER TABLE einvoicing.catalog_item
    ADD COLUMN description text,
    ADD COLUMN image       bytea,
    ADD COLUMN image_type  text CHECK (image_type IN ('image/png', 'image/jpeg'));
