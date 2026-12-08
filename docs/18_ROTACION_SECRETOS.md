# 18 — Rotación de secretos (runbook)

**Hallazgo SEC-2026-11-30 (crítico):** los zips recibidos contenían archivos de entorno con valores reales. **Se reportan solo los nombres de variable**; ningún valor se copió a documentos, logs ni código. Trátelos todos como **comprometidos**.

| Repositorio | Archivo(s) | Variables a rotar (nombres) |
|---|---|---|
| ERP (`stuvvion-erp` y `einvoicing` original) | `.env.dev`, `.env.staging`, `.env.prod` | `OPENAI_API_KEY`, `ANTHROPIC_API_KEY`, `DEEPSEEK_API_KEY`, `RESEND_API_KEY`, `BREVO_API_KEY`, `JWT_SECRET`, `POSTGRES_PASSWORD`, `REDIS_PASSWORD`, `SRI_ENCRYPTION_KEY`, `SUPER_ADMIN_API_KEY`, `API_ADMIN_KEY` |
| `kuaipiaoBackend` | `.env` | `JWT_SECRET`, `POSTGRES_PASSWORD`, `RESEND_API_KEY`, `BREVO_API_KEY`, `OPENAI_API_KEY`, `DEEPSEEK_API_KEY` |
| `Management` | `.env` (ignorado por git, pero incluido en el zip) | **`ADMIN_JWT_PRIVATE_KEY`** (firma todos los tokens → invalida sesiones al rotar), `ADMIN_MFA_ENCRYPTION_KEY` (re‑cifrar secretos MFA antes de retirar la anterior), `DB_*_PASSWORD` (5 roles), `REDIS_PASSWORD`, `METRICS_PASSWORD`, `GRAFANA_ADMIN_PASSWORD`, `BOOTSTRAP_ADMIN_PASSWORD`, `STUVVION_ALERTMANAGER_SECRET` |
| StuvGraph (de la sesión anterior) | `errorgraph.md` | clave de Resend |

Los repos nuevos (`stuvvion-einvoicing`, `stuvvion-erp`) quedaron **sin** archivos `.env` con valores; `scripts/security/secret-scan.sh` pasa sin hallazgos en ambos y detecta los del original.

## Orden recomendado
1. **Proveedores externos primero** (OpenAI, Anthropic, DeepSeek, Resend, Brevo): revocar la clave en su consola y emitir otra. Revisar el uso reciente por abuso.
2. **Management**: generar nuevo par RSA para `ADMIN_JWT_PRIVATE_KEY` (y publicar el nuevo `kid` en JWKS conservando el anterior hasta que expiren los tokens; TTL cortos) → rotar contraseñas de BD (`ALTER ROLE … PASSWORD`) → `ADMIN_MFA_ENCRYPTION_KEY` con re‑cifrado.
3. **ERP/kuaipiao**: `JWT_SECRET` ya no se usa en el ERP nuevo (sin auth propia). Rotar BD y Redis.
4. **Historial git**: si algún `.env` llegó a un repositorio, reescribir historial (`git filter-repo`) *además* de rotar; rotar es lo que cierra el riesgo.
5. Guardar secretos en un gestor (Vault/Secrets Manager/Doppler), inyectarlos como variables y activar `gitleaks` en CI.

## Rotación de la clave del vault de certificados (Facturación)
1. Generar 32 bytes aleatorios en base64: `openssl rand -base64 32`.
2. Configurar: `VAULT_KEY_ID=<n+1>`, `VAULT_MASTER_KEY=<nueva>`, `einvoicing.vault.previous-keys.<n>=<anterior>` y `VAULT_REKEY_ON_STARTUP=true`.
3. Arrancar una vez: re‑sella todos los P12/contraseñas (log: «rotación de clave: N certificado(s) re‑sellados»).
4. Quitar `previous-keys` y poner `VAULT_REKEY_ON_STARTUP=false`; destruir la clave anterior.
Si falta la clave anterior, el blob viejo **no se puede abrir**: el emisor debe volver a cargar su certificado (`PUT /issuers/{id}/certificate`).
