# Módulo `received` para `stuvfact` (Extracción de Comprobantes Recibidos SRI)

Este paquete contiene todos los archivos listos para integrar en `stuvvion-corp/einvoicing` (`stuvfact`) siguiendo la arquitectura hexagonal del proyecto:
- **Kotlin + Spring Boot 4 WebFlux + Coroutines**
- **R2DBC / PostgreSQL + Flyway**
- **Multi-tenant (`org_id` extraído del JWT / JWKS de Management)**
- **Cifrado AES-256-GCM con `VAULT_MASTER_KEY`** para las credenciales del portal SRI

## Pasos de integración

1. **Dependencia en `build.gradle.kts`:**
   Agrega Playwright en el bloque `dependencies`:
   ```kotlin
   implementation("com.microsoft.playwright:playwright:1.49.0")
   ```

2. **Variables de entorno (`.env` / `application.yml`):**
   Asegúrate de tener definidas:
   - `VAULT_MASTER_KEY` (clave Base64 de 32 bytes, ya requerida por `stuvfact`)
   - `SRI_CAPTCHA_API_KEY` (API key de 2Captcha)
   - `SRI_WS_AUTORIZACION_URL` (por defecto `https://cel.sri.gob.ec/comprobantes-electronicos-ws/AutorizacionComprobantesOffline`)

3. **Migración Flyway:**
   Renombra `V99__create_received_documents.sql` con el siguiente número secuencial disponible en `src/main/resources/db/migration/` (por ejemplo `V12__create_received_documents.sql`).

4. **Habilitar `@EnableScheduling`:**
   Verifica que tu clase principal `@SpringBootApplication` tenga `@EnableScheduling` habilitado para que se ejecuten los jobs automáticos (`ReceivedDocumentsScheduler`).

5. **Endpoints REST incluidos (`/api/v1/received-documents`):**
   - `POST /api/v1/received-documents/credentials`: Registra o actualiza el RUC y clave del portal SRI de la organización (`org_id` del token), cifrando la clave con AES-GCM.
   - `POST /api/v1/received-documents/sync`: Dispara bajo demanda la recolección de claves de acceso para un año/mes/día específico y encola los registros `PENDING`.
   - `GET /api/v1/received-documents`: Lista los comprobantes recibidos de la organización (filtrables por estado y paginados).
   - `GET /api/v1/received-documents/{accessKey}/xml`: Devuelve el XML limpio autorizado (`application/xml`).
   - `POST /api/v1/received-documents/{accessKey}/retry`: Reencola un documento en estado `ERROR` a `PENDING`.
