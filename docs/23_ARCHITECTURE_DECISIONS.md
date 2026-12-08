# 23 — Decisiones de arquitectura

| ID | Decisión | Motivo |
|---|---|---|
| D-1 | Repo nuevo `stuvvion-einvoicing` (app_key `stuvfact`); el resto de `einvoicing` queda como base del ERP; de `kuaipiaoBackend` solo XSD/XML | Evitar reproducir la mezcla ERP/Facturación |
| D-2 | Sin auth propio; Management es la identidad | ADR-006 |
| D-3 | Ecuador/SRI primera jurisdicción, contrastada con fuentes oficiales | — |
| D-4 | Hexagonal como Management (domain/application/adapter; ArchUnit) | Consistencia |
| D-5 | BD propia de Facturación; nada compartido con el ERP; integración por API/eventos versionados | Prompt de separación |
| D-6 | Multi-tenant por `organization_id` (claim) en todas las tablas y consultas | Aislamiento |
| D-7 | Estado técnico ≠ tributario; incierto se concilia consultando | Seguridad fiscal |
| D-8 | Artefactos/eventos append-only; documentos no se borran | Auditoría |
| D-9 | XML como texto con escape estricto, validado con XSD oficial | Control del orden de elementos |
| D-10 | Artefactos en `bytea` (MVP) | Simplicidad; migrar a object storage si el volumen lo exige |
