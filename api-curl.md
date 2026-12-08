# 📘 Guía Universal de API: ERP Súper Suite 2025 (Singular Standard)

Esta guía documenta los puntos de entrada oficiales unificados por namespace funcional. 
**Base URL:** `http://localhost:8080/api/v1`
**Header Global Requerido:** `X-Tenant-ID: $ID` (UUID del Tenant)

---

## 🔐 1. Autenticación e IAM (/api/v1/auth)
Gestión de identidad, accesos y seguridad.

```bash
# Iniciar Sesión (Sign In)
curl -X POST http://localhost:8080/api/v1/auth/signin \
  -H "Content-Type: application/json" \
  -d '{"email": "admin@empresa.com", "password": "password123"}'

# Registrar Usuario (SaaS Admin)
curl -X POST http://localhost:8080/api/v1/auth/signup \
  -H "Content-Type: application/json" \
  -d '{"email": "nuevo@empresa.com", "password": "password123", "tenantId": "UUID"}'

# Gestión de ROLES
curl -X GET http://localhost:8080/api/v1/auth/roles -H "X-Tenant-ID: $ID"
curl -X POST http://localhost:8080/api/v1/auth/roles \
  -H "X-Tenant-ID: $ID" -H "Content-Type: application/json" \
  -d '{"name": "CONTADOR", "description": "Acceso total a finanzas"}'

# Gestión de PERMISOS
curl -X GET http://localhost:8080/api/v1/auth/permissions -H "X-Tenant-ID: $ID"

# Desactivar Usuario
curl -X POST http://localhost:8080/api/v1/auth/users/USER_UUID/deactivate -H "X-Tenant-ID: $ID"
```

---

## 🏛️ 2. Maestros Core (/api/v1/...)
Entidades maestras del sistema multi-tenant.

```bash
# 🏢 EMPRESAS (Companies)
curl -X POST http://localhost:8080/api/v1/companies \
  -H "X-Tenant-ID: $ID" -H "Content-Type: application/json" \
  -d '{"ruc": "1792345678001", "name": "Empresa S.A.", "address": "Quito, Ecuador"}'

# 👥 CLIENTES (Customers)
curl -X POST http://localhost:8080/api/v1/customers \
  -H "X-Tenant-ID: $ID" -H "Content-Type: application/json" \
  -d '{"taxId": "1712345678", "name": "Juan Perez", "email": "juan@perez.com"}'

# 📦 PRODUCTOS (Products)
curl -X POST http://localhost:8080/api/v1/products \
  -H "X-Tenant-ID: $ID" -H "Content-Type: application/json" \
  -d '{"code": "P001", "name": "Servicio de Consultoria", "price": 100.0, "taxCode": "2"}'

# 🚚 PROVEEDORES (Providers)
curl -X POST http://localhost:8080/api/v1/providers \
  -H "X-Tenant-ID: $ID" -H "Content-Type: application/json" \
  -d '{"ruc": "0998765432001", "name": "Distribuidora Nacional"}'
```

---

## 🧾 3. Ventas y Facturación (/api/v1/invoices)
Ciclo de ingresos y cuentas por cobrar.

```bash
# Crear Factura (Invoice)
curl -X POST http://localhost:8080/api/v1/invoices \
  -H "X-Tenant-ID: $ID" -H "Content-Type: application/json" \
  -d '{"customerId": "UUID", "items": [{"productId": "UUID", "quantity": 1, "price": 100.0}]}'

# Registrar Pago (Payment)
curl -X POST http://localhost:8080/api/v1/payments \
  -H "X-Tenant-ID: $ID" -H "Content-Type: application/json" \
  -d '{"invoiceId": "UUID", "amount": 100.0, "method": "TRANSFERENCIA"}'

# Consultar Cobranzas (Collection)
curl -X GET http://localhost:8080/api/v1/collection/status \
  -H "X-Tenant-ID: $ID"
```

---

## 🇪🇨 4. Fiscal y SRI (/api/v1/fiscal/sri)
Firma electrónica, cumplimiento tributario e inteligencia fiscal.

```bash
# 🖊️ FIRMAR DOCUMENTO (XAdES-BES)
curl -X POST http://localhost:8080/api/v1/fiscal/sri/sign \
  -H "X-Tenant-ID: $ID" -H "Content-Type: application/xml" \
  -d '<?xml version="1.0" encoding="UTF-8"?><datos>XML_BASE</datos>'

# 📥 INGESTA SMART BRIDGE (Juan's Purchase)
curl -X POST http://localhost:8080/api/v1/fiscal/sri/ingest \
  -H "X-Tenant-ID: $ID" -H "Content-Type: application/xml" \
  -d "...xml_autorizado_sri..."

# 📑 GENERAR ANEXO TRANSACCIONAL (ATS)
curl -X POST http://localhost:8080/api/v1/tax/ats/generate?period=2025-10 \
  -H "X-Tenant-ID: $ID"

# 🤖 IA FISCAL - Detección de Fantasmas
curl -X GET http://localhost:8080/api/v1/ai/fiscal/ghost-check/1792345678001 \
  -H "X-Tenant-ID: $ID"
```

---

## 💰 5. Finanzas y Banca (/api/v1/accounting)
Contabilidad NIIF, Presupuestos y Conciliación.

```bash
# Crear Patrón Contable (IA Suggestion)
curl -X POST http://localhost:8080/api/v1/accounting/patterns \
  -H "X-Tenant-ID: $ID" -H "Content-Type: application/json" \
  -d '{"vendorName": "Supermaxi", "accountCode": "5.1.01", "description": "Suministros"}'

# Crear Presupuesto (Budget)
curl -X POST http://localhost:8080/api/v1/accounting/budgets \
  -H "X-Tenant-ID: $ID" -H "Content-Type: application/json" \
  -d '{"costCenterId": "UUID", "amount": 5000.0, "period": "2025-Q4"}'

# BANCA: Registrar Cuenta
curl -X POST http://localhost:8080/api/v1/banking/accounts \
  -H "X-Tenant-ID: $ID" -H "Content-Type: application/json" \
  -d '{"bankName": "Pichincha", "accountNumber": "2100...9", "type": "AHORRO"}'

# BANCA: Confirmar Conciliación
curl -X POST http://localhost:8080/api/v1/banking/reconciliation/confirm \
  -H "X-Tenant-ID: $ID" -H "Content-Type: application/json" \
  -d '{"transactionId": "UUID"}'
```

---

## ⚙️ 6. Operaciones y RRHH (/api/v1/operations | /api/v1/hr)
Producción, Compras y Nómina.

```bash
# 🏭 MRP: Iniciar Producción
curl -X POST http://localhost:8080/api/v1/operations/mrp/orders/ORDER_ID/start \
  -H "X-Tenant-ID: $ID"

# 🛒 PROCUREMENT: Aprobar Compra
curl -X POST http://localhost:8080/api/v1/operations/procurement/orders/PO_ID/approve \
  -H "X-Tenant-ID: $ID"

# 👥 HR: Calcular Nómina
curl -X POST http://localhost:8080/api/v1/hr/payroll/calculate \
  -H "X-Tenant-ID: $ID" -H "Content-Type: application/json" \
  -d '{"employeeId": "UUID", "period": "2025-10"}'

# 👥 HR: Registrar Asistencia
curl -X POST http://localhost:8080/api/v1/hr/attendance/punch-in \
  -H "X-Tenant-ID: $ID" -H "Content-Type: application/json" \
  -d '{"employeeId": "UUID"}'
```

---

## 📊 7. Management e IA (/api/v1/management)
Coaching empresarial y automatización AI.

```bash
# 🤖 IA COACH: Consultar Estado
curl -X GET http://localhost:8080/api/v1/management/analytics/ai/summary \
  -H "X-Tenant-ID: $ID"

# 📤 IMPORTACIÓN MASIVA (Bulk Import)
curl -X POST http://localhost:8080/api/v1/management/import/bulk \
  -H "X-Tenant-ID: $ID" -H "Content-Type: application/json" \
  -d '{"module": "PRODUCT", "data": "csv_base64_content"}'

# 🤖 WHATSAPP: Consultar Estado de Bot
curl -X GET http://localhost:8080/api/v1/whatsapp/status \
  -H "X-Tenant-ID: $ID"
```

---

**Arquitectura Singular y Global finalizada al 100%. Todos los endpoints utilizan el estándar Hexagonal Reactivo.**
