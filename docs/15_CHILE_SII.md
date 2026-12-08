# 15 — Chile (SII) — estado POR VALIDAR

**Validación parcial contra fuentes del SII (2026‑11‑30).** Sin compilar y sin probar contra maullin (el sitio no era accesible desde el entorno; no se pudieron descargar XSD). Lo único ejecutado: RUT (algoritmo), XMLDSig RSA-SHA1 y firma TED con JDK (prototipo Java) y el esquema SQL en PostgreSQL 16.

## Incluido (`cl/`)
- `Rut` (módulo 11), `DteType` (33/34 emitibles; 56/61/52 modelados, **no emitibles**), `DteCalculator` (CLP entero, IVA 19 %).
- `CafParser`: lee AUTORIZACION del SII (clave PKCS#1→PKCS#8). `DteXmlBuilder`: `<DTE>` + TED firmado SHA1withRSA con la clave del CAF.
- `DsigSigner`: XMLDSig enveloped (C14N 1.0, RSA-SHA1) con el mismo P12 sellado de Facturación. `EnvioDteBuilder`: sobre `EnvioDTE/SetDTE`.
- `SiiGateway` + `SiiGatewayAdapter`: semilla→token→DTEUpload→QueryEstUp. Hosts: maullin (certificación) / palena (producción). Fallo de red = `Uncertain`, nunca rechazo.
- Tablas V2: `cl_caf` (CAF sellado), `cl_document`, `cl_document_artifact` (inmutable). Emisor `jurisdiction='CL'` con giro/acteco/comuna; alta valida RUT.

## Estado de la emisión (2026-12-03)
**Escrito (sin compilar ni probar en Kotlin):**
- `DteType`: 33, 34, 56, 61, 52 emitibles. `DteData` con `references` (Referencia) y `transport` (IndTraslado/Transporte). `DteValidator`: NC/ND exigen Referencia con CodRef 1–3 y razón; guía exige traslado completo; Referencia no posterior al documento.
- `DteXmlBuilder`: `<DTE xmlns="http://www.sii.cl/SiiDte">`, IndTraslado en IdDoc, Transporte antes de Totales, Referencia entre Detalle y TED. `SiiGatewayAdapter` distingue RPR (aceptado con reparos ≠ rechazo).
- `ClEmissionService` (una transacción: folio + documento + firma; un fallo no quema el folio), `ClCafService` (carga solo OWNER; rango no solapado; sellado con el vault), `ClProcessService` + `ClDocumentWorker` (firma EnvioDTE, semilla→token→DTEUpload→QueryEstUp, reintentos y conciliación), `R2dbcClRepository`, `ClController` (`/api/v1/cl/*`). `ClCryptoPort` mantiene la regla ArchUnit (application no importa adapter).

**Ejecutado (PostgreSQL 16 real, 2026-12-03):** migraciones V1–V4 aplican sin error; la asignación atómica de folios con **60 solicitudes concurrentes sobre un CAF de 50 folios entregó exactamente 50 folios distintos (1–50) y rechazó 10 sin duplicar**; `claimDue` con concesión de 5 min no entrega el mismo documento dos veces.
**NO ejecutado:** compilación Kotlin, `ChileVouchersTest`, `DsigAndTedTest` (el `xmlns` añadido a `<DTE>` puede cambiar el digest: revisar al correr), contra XSD oficiales y contra maullin.

## Falta para certificar (SII)
1. Compilar y pasar tests; validar contra `DTE_v10.xsd`/`EnvioDTE_v10.xsd`/`SiiTypes_v10.xsd` (descarga binaria no posible desde este entorno).
2. Obtener CAF reales de certificación, ejecutar set de pruebas (FE + NC + ND como mínimo), simulación, intercambio, muestras impresas y declaración de cumplimiento — trámites ante el SII, no automatizables desde código.
3. Datos de resolución (`cl_resolution_number/date`) y RUT del certificado por emisor.
`CL_ENABLED=false` por defecto: Chile no se activa hasta cerrar 1–3.

## Validación realizada contra fuentes del SII (2026‑11‑30)
| Fuente | Resultado |
|---|---|
| `sii.cl/servicios_online/3532-formato_xml-3811.html` | Confirma XSD oficiales: `schema_dte.zip` = `EnvioDTE_v10.xsd`, `DTE_v10.xsd`, `SiiTypes_v10.xsd`, `xmldsignature_v10.xsd` (+ IECV, LGD, IC, boletas). **Los archivos se descargan como binario: no se pudieron leer ni validar** → descargue `schema_dte.zip` y use `xmllint --schema EnvioDTE_v10.xsd` |
| `Formato DTE v2.5 (2026‑02)` | Obligatoriedad por tipo: en **NC (61) y ND (56) la zona Referencia es obligatoria** (TpoDocRef, FolioRef, CodRef, FchRef); en **Guía (52) `IndTraslado` es obligatorio** (1 venta … 9 venta para exportación; `CdgTraslado` si 8/9; patente/RUT transportista/chofer/destino obligatorios); Factura 33 exige giro/dirección/comuna del receptor. Firma XMLDSig sobre Encabezado, Detalle, Descuentos‑Recargos, Referencia, TmstFirma y TED |
| `Res. Ex. SII N.º 121 (4‑sep‑2026)` | Nuevas validaciones por **schema, firma, TED, folio, montos**; estados **Aceptado / Aceptado con reparos / Rechazado**; traslados exigen DTE enviado antes del traslado (Res. 99/2019) y trazabilidad (Res. 154/2025). No fija fechas concretas |
| Estructura del TED (DD/FRMT) | **No se pudo leer** (el documento quedó truncado): la estructura implementada sale del instructivo conocido, **POR VALIDAR** |

Consecuencias para el código: `SiiStatus` debe distinguir *aceptado con reparos* (no es rechazo); NC/ND/Guía requieren Referencia / IndTraslado (ver implementación de 56/61/52 en `cl/`).
