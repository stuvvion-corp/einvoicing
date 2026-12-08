# 04 — Auditoría tributaria (Ecuador / SRI)

Fecha de verificación de fuentes: **2026-11-30**. Regla: nada de esta página es norma inventada; lo no confirmado está marcado **POR VALIDAR**.

## Fuentes oficiales consultadas
| Fuente | Qué se verificó | Alcance real de la lectura |
|---|---|---|
| Portal SRI — Facturación electrónica (esquema offline) | Versión vigente de la ficha técnica: **v2.34 (julio 2026)**; lista de XSD por tipo de comprobante | Página leída |
| Ficha técnica esquema offline **v2.32** | Estructura de clave de acceso (49 dígitos, módulo 11), tablas de tipo de comprobante / ambiente / tipo de emisión, estados de recepción y autorización, errores 43/45/70, plazo máx. 24 h tras RECIBIDA, firma XAdES-BES RSA-SHA1 2048, tabla 17 de IVA | **Solo los primeros ~100 000 caracteres** del documento |
| Ficha **v2.34** | — | **No leída.** Hay que releerla antes de producción para ver cambios vs. 2.32 |

## Verificado
- Clave de acceso: `ddMMyyyy + tipoComprobante(2) + RUC(13) + ambiente(1) + serie(6) + secuencial(9) + código numérico(8) + tipoEmisión(1) + DV(1)`; DV módulo 11 (pesos 2–7 cíclicos desde la derecha; 11→0, 10→1). Implementado en `AccessKey` y contrastado con una implementación Python independiente.
- Ambiente: 1 pruebas, 2 producción. Tipo de emisión: 1 (normal).
- Recepción: `RECIBIDA` / `DEVUELTA`. Autorización: `AUTORIZADO` / `NO AUTORIZADO` / en proceso (PPR).
- Errores con tratamiento especial: **43** (clave ya registrada ⇒ ya recibida), **70** (en procesamiento ⇒ no reenviar ni cambiar clave), **45** (ver ficha).
- Anulación de comprobantes autorizados: se hace en el portal *SRI en línea*; **no existe API**. Este servicio no la implementa.
- WS: celcer (pruebas) / cel (producción); operaciones `validarComprobante` y `autorizacionComprobante`.

## XSD empaquetados (de kuaipiaoBackend, validados con xmllint)
13 esquemas en `src/main/resources/sri/xsd/` + `xmldsig-core-schema.xsd` (esquema W3C, tomado de la rueda PyPI `signxml` porque faltaba en el repo origen). 12 de 13 XML de ejemplo validaron; `factura_V2.0.0.xml` falla por elementos `incoTerm` vacíos (dato de plantilla, no defecto del XSD).

## POR VALIDAR antes de producción (bloqueantes marcados ★)
1. ★ **Versión de factura**: se usa `1.1.0` por defecto (`einvoicing.sri.invoice-schema-version`). Comprobar en ficha v2.34 cuál es obligatoria/vigente (1.1.0 vs 2.1.0).
2. ★ **Namespaces SOAP** de recepción/autorización (`ec.gob.sri.ws.recepcion` / `.autorizacion`): los WSDL de celcer no se pudieron descargar. Confirmar contra el WSDL real.
3. ★ **Firma**: la ficha pide XAdES-BES RSA-SHA1; DSS `XAdES_BASELINE_B` con SHA-1 debe probarse contra celcer (ver doc 12). Riesgo: SHA-1 es débil; se acepta solo por exigencia del SRI.
4. Catálogos completos de forma de pago y tipo de identificación (solo se validan formato y los casos 04/05/07).
5. Tarifa IVA 8 % (turismo), ICE, IRBPNR, retenciones, guías y notas: **no implementados**.
6. Redondeo tolerado por el SRI (error 52 "diferencias"): se usa HALF_UP por línea y suma por grupo; confirmar en pruebas.
7. "Transmisión inmediata 2026": no verificada; confirmar si cambia el modelo asíncrono.
8. Máximo de `campoAdicional` (límite local 15).

## Actualización 2026-11-30 — validación contra fuentes (ficha 2.34 y resoluciones)
Método: búsqueda web y lectura de páginas; **no se pudo abrir el texto original de las resoluciones** (solo resúmenes de terceros que las citan). Cada punto indica su certeza.

| Tema | Lo que se encontró | Certeza |
|---|---|---|
| Transmisión inmediata | NAC‑DGERCGC25‑00000014 (publicada 27/30‑jun‑2025) reformada por NAC‑DGERCGC25‑00000017: se eliminó el plazo de hasta 4 días hábiles; **vigente desde 1‑ene‑2026** | Media (varias fuentes concuerdan; alguna da 1‑ago‑2025 como fecha de las reglas de anulación) |
| Anulación | Hasta el **día 7** del mes siguiente (antes día 10); si cae en día no hábil pasa al siguiente hábil; después solo nota de crédito. Facturas a consumidor final no se anulan ni se corrigen con NC | Media (dos fuentes dicen 7; no se vio la norma) |
| Proveedores de sistemas | **NAC‑DGERCGC26‑00000027** (RO 5.º Suplemento 335, 28‑jul‑2026): registro de proveedores en el RUC (establecimiento y actividad económica exclusivos); el SRI publica listado mensual; los comprobantes emitidos con sistema de terceros llevan el **RUC del proveedor** en `infoAdicional` (campo «RUC Proveedor», ficha 2.34 Anexo 26) | Media‑alta (fuentes concuerdan; plazos citados difieren: «60 días calendario» vs «hábiles»; ver nota) |
| Placa en guías | NAC‑DGERCGC26‑00000028: placa del vehículo en transporte comercial; plazo para adaptar sistemas hasta 31‑dic‑2026 | Media (una fuente) |
| Tipo de emisión | Solo `1` (normal); contingencia = operativa (docs/14) | Alta (ficha 2.34 Tabla 2, leída en sesión previa) |

**Acción propia del propietario (no del software):** si STUVVION vende este sistema a terceros, debe **registrarse como proveedor en el RUC** (resolución 26‑00000027). Esta obligación no puede cumplirla el código; las fuentes la ubican en agencia del SRI. Verifique plazo y requisitos en el Registro Oficial 5.º Suplemento 335.

**Implementado según lo anterior:** RUC Proveedor en XML y RIDE; regla de plazo de anulación (`VoidPolicy`, día 7, feriados configurables vía `einvoicing.sri.holidays`); rechazo de NC a consumidor final; placa obligatoria en guía; transmisión inmediata (`ImmediateDispatchEmit`).
**Sigue POR VALIDAR contra el texto oficial:** el plazo exacto (día 7 vs 10), feriados, y si la NC a consumidor final está prohibida en todos los casos.
