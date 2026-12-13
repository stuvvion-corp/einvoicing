# STUVVION Facturación — cliente Kotlin Multiplatform

Frontend de facturación electrónica con la misma arquitectura que `stuvvion-corp/manager`: lógica compartida en Kotlin y una UI nativa por plataforma.
Build independiente del backend (este directorio tiene su propio `settings.gradle.kts`).

| Módulo | Contenido |
|---|---|
| `sharedLogic` | Ktor + kotlinx.serialization: sesión, HTTP autenticado, contratos de `/api/v1` (emisores, comprobantes, facturas, anulación, contactos, catálogo, contingencia), cálculo exacto de totales (`InvoiceMath`, mismo criterio que `InvoiceCalculator`), clave de idempotencia y carga del certificado `.p12`. Targets Android, iOS (framework `SharedLogic`) y JS (librería npm `sharedLogic` con `.d.ts`). |
| `sharedUI` | Compose Multiplatform (Android): inicio/contingencia, nueva factura, comprobantes y detalle (reintento, XML, anulación), contactos, catálogo, emisores, ajustes. |
| `androidApp` | Shell Android con flavors `dev`/`qa`/`prod`. |
| `webApp` | React + TypeScript + Vite (shadcn): mismas pantallas + RIDE (iframe aislado), exportación CSV y carga del certificado. |

## Identidad
El backend **no autentica**: la persona inicia sesión contra Management (`/api/v1/tenant/auth/*`) y el cliente envía ese Bearer a la API
de facturación, que lo valida por JWKS. OWNER administra (emisores, certificado, anulación); MEMBER emite y consulta. La UI oculta acciones
según `role` del token; el backend vuelve a autorizar.

| Variable | Qué es |
|---|---|
| `authBaseUrl` / `VITE_STUVVION_AUTH_BASE_URL` | Management API |
| `apiBaseUrl` / `VITE_STUVVION_API_BASE_URL` | API de facturación. En web, vacío = mismo origen |

La API de facturación rechaza `OPTIONS` (sin CORS): la web debe servirse en el mismo origen que `/api` (proxy inverso). En desarrollo,
Vite reenvía `/api` a `http://localhost:8083`. El origen web debe estar en `CORS_ALLOWED_ORIGINS` de Management.

## Emisión
`POST /api/v1/invoices` con `Idempotency-Key` (UUID v4 por intento; el mismo contenido reutiliza la clave al reintentar). Responde 202 y el
envío al SRI es asíncrono: el detalle consulta cada 5 s hasta un estado final. Los importes se envían como números JSON exactos (sin `Double`).
Un pago por el total calculado. Las formas de pago (01, 16, 19, 20) están por validar con la ficha técnica vigente; se acepta cualquier código de 2 dígitos.

## Comandos
```bash
./gradlew :sharedLogic:allTests          # pruebas de la lógica compartida
./gradlew :androidApp:assembleDevDebug   # APK de desarrollo (requiere Android SDK)
npm install && npm start                 # web en http://localhost:8093 (compila sharedLogic JS primero)
npm run build                            # build web de producción
```

## Pendiente
- `iosApp` (SwiftUI): `sharedLogic` ya exporta `createIosSession(authBaseUrl, apiBaseUrl, env)` e `IosApiGateway`; falta la app.
- Pantallas de notas de crédito/débito, retenciones, guías y liquidaciones (los endpoints existen en `VoucherController`).
- En Android, el RIDE y la carga del `.p12` se hacen desde la web.
