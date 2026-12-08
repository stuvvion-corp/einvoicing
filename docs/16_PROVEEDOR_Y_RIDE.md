# 16 — Proveedor del sistema (Anexo 26) y RIDE

- Anexo 26 (ficha 2.34): `<campoAdicional nombre="RUC Proveedor">` (≤300 car.) dentro de `infoAdicional`. Se agrega **siempre**, tomado de `einvoicing.provider.*` (`PROVIDER_RUC`, obligatorio: sin él la app no arranca). El cliente no puede enviar ese nombre (validación 422) y el campo cuenta en el cupo de 15 campos adicionales.
- El RIDE (`GET /api/v1/invoices/{id}/ride`, HTML) muestra un bloque "Proveedor del sistema de facturación electrónica" con software, razón social y RUC proveedor. Todo texto del XML se escapa y el XML se parsea sin DTD/entidades externas (`SecureXml`).
- Aviso en el RIDE si el comprobante aún no está autorizado. Código de barras: pendiente.
- Nota: la transmisión inmediata y fechas de la normativa provienen de fuentes secundarias; confirmar con el texto de las resoluciones.

## Certificado: contraseña única
`PUT /api/v1/issuers/{id}/certificate` (multipart `p12` + `password`) valida (abre P12, elige clave RSA≥2048 vigente, prueba firma), sella P12 y contraseña con AES-256-GCM (AAD org|emisor) y reemplaza el activo en una transacción. **Emitir nunca pide contraseña**; se descifra en memoria al firmar. `GET …/certificate` informa vencimiento (`expiringSoon` <30 días). La contraseña no se registra ni se devuelve.
