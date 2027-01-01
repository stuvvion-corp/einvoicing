# 24 · Espacio de trabajo web y consulta de RUC (2026-12-07)

Alcance: SOLO facturación electrónica. Contabilidad, cartera, nómina y formularios de impuestos (que sí tiene Contifinanzas) pertenecen al ERP y no están aquí.
Referencia de experiencia de uso: Contifinanzas (menú Vender → Comprobantes / Nueva factura / Consultar al SRI, contactos, productos).

## Estado honesto
| Pieza | Estado |
|---|---|
| SQL `V5__workspace.sql` y las consultas de búsqueda, contactos, catálogo, borradores y sesión | **Ejecutado y pasó** en PostgreSQL 16 (migraciones V1–V5 y consultas con datos de prueba; el duplicado de contacto falla por `contact_uq` como se espera) |
| Frontend Vue 3 (`web/`) | **Compila** (`vue-tsc` + `vite build`), 3 pruebas de totales pasan, capturas revisadas contra un servidor simulado |
| Backend Kotlin nuevo | **Escrito, NO compilado** (sin acceso a Maven Central/Gradle en el entorno). Esperar errores de compilación menores |
| Pruebas Kotlin nuevas (`EcuadorIdTest`, `TaxpayerLookupServiceTest`) | Escritas, no ejecutadas. Los vectores de cédula/RUC se generaron con el mismo algoritmo en Python |
| Catastro público del SRI (`SriCatastroAdapter`) | Sin documentación oficial. Activado por defecto; rutas y campos comprobados contra el SRI el 2026-12-25 |
| Canje SSO con Management | Escrito contra `docs/CUSTOMER_AUTH.md` y `SsoIdentityResponse` de Management. No probado de extremo a extremo |

## Por qué el RUC no traía datos y cómo se resuelve
No había ninguna consulta: la emisión recibía el comprador ya escrito. Ahora `GET /api/v1/taxpayers/{id}`:
1. valida el número (cédula módulo 10; RUC de persona natural, sociedad privada y entidad pública) **antes** de llamar a terceros;
2. una cédula de 10 dígitos se consulta como RUC `cédula+001`;
3. consulta el catastro público del SRI (sin proveedores de terceros); cachea 24 h los aciertos y 5 min los "no existe"; 30 consultas/min por organización;
4. si ninguna fuente responde devuelve 503 y el formulario deja escribir a mano (nunca inventa datos).
El registro público **no trae correo ni teléfono**: se piden al usuario. Esto aplica al formulario de factura, a Contactos y al alta de emisor (razón social, dirección matriz, contabilidad, régimen).

## Autenticación (sin login propio)
Management es la única fuente de identidad. Flujo web: Management "Abrir app" → `https://app/?code=…` → la SPA llama `POST /api/v1/auth/sso/exchange` → el backend canjea el código en `POST /api/v1/tenant/sso/validate` (cuenta de servicio con scope **`tenant:sso:validate`**, que debe añadirse al cliente `stuvvion-stuvfact` en Management) → sesión local (cookie `STUVFACT_SESSION` HttpOnly, SameSite=Lax, 8 h; en BD solo el hash SHA-256). No hay usuario/contraseña, registro ni emisión de JWT. Las mutaciones por cookie exigen la cabecera `X-Stuvfact-Csrf`. Los clientes API siguen usando Bearer (JWKS de Management).
Plan, pagos y usuarios se administran solo en Management; esta app solo consulta `module.einvoicing` y reporta uso.

## Endpoints nuevos
`GET /api/v1/taxpayers/{id}` · `/contacts` (CRUD, `/import` CSV, `/import/template`) · `/catalog` (CRUD; DELETE archiva; `?status=ACTIVE|ARCHIVED|ALL`, `/{id}/restore`, `/{id}/image`; `details` guarda códigos secundarios, clasificación, unidades, costos, listas de precio y reglas de descuento: `null` conserva, y aún no se aplican al emitir) · `GET /documents/search|export|by-access-key/{key}` · `/drafts` (CRUD, por usuario) · `GET /issuers`, `/issuers/{id}/establishments|emission-points` · `/auth/sso/exchange|session|logout`.

## Variables nuevas (solo nombres)
`SRI_CATASTRO_ENABLED`, `SRI_CATASTRO_URL`, `SESSION_COOKIE_SECURE` (false solo en desarrollo http).

## Limitaciones conocidas
- No hay vista previa de RIDE desde un borrador (requeriría generar el XML sin firmar); el RIDE se ve tras emitir.
- La regla "consumidor final hasta USD 50" solo se avisa en el formulario; no se valida en el servidor.
- Notas de crédito/débito, retenciones y guías existen en la API pero esta primera versión de la web solo emite facturas.
- Habrá que aplicar en Management el scope `tenant:sso:validate` y registrar la URL de lanzamiento de stuvfact.
