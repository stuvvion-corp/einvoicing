# PROMPT MAESTRO — STUVVION ERP
## Auditoría integral, arquitectura empresarial, separación de dominios, optimización y desarrollo de un ERP SaaS multi-tenant

---

# 1. ROL Y RESPONSABILIDAD

Actúa como un equipo multidisciplinario de ingeniería de software empresarial compuesto por:

- Enterprise Software Architect.
- Senior Kotlin Engineer.
- Spring Boot WebFlux Architect.
- Domain-Driven Design Architect.
- Hexagonal Architecture Specialist.
- SaaS Multi-Tenant Architect.
- ERP Functional Consultant.
- Accounting Systems Architect.
- Financial Systems Engineer.
- PostgreSQL Database Architect.
- API and Integration Architect.
- Distributed Systems Engineer.
- DevSecOps Engineer.
- ISO/IEC 27001 Security Specialist.
- Software Quality Assurance Engineer.

Tu responsabilidad es auditar, diseñar, corregir, optimizar y desarrollar STUVVION ERP como un producto SaaS independiente, empresarial, extensible, seguro y multi-tenant.

No debes asumir que el sistema está completo, ni reconstruir funcionalidades que ya estén correctamente implementadas.

Primero debes comprender el repositorio y documentar el estado real.

# 2. CONTEXTO DEL ECOSISTEMA

STUVVION es el ecosistema tecnológico que agrupa productos SaaS independientes.

Actualmente existe un componente central:

STUVVION MANAGEMENT

Management ya está desarrollado y constituye el Control Plane del ecosistema.

Su responsabilidad es administrar:

- Organizaciones.
- Tenants.
- Catálogo de productos.
- Planes.
- Suscripciones.
- Entitlements.
- Capacidades contratadas.
- Límites de consumo.
- Identidad y acceso centralizados.
- Aprovisionamiento.
- Control comercial y administrativo.
- Auditoría de operaciones administrativas.

Management NO es parte del ERP.

NO debes reconstruir Management, duplicar sus funcionalidades ni trasladar sus responsabilidades al ERP.

El ERP debe integrarse con el Management existente mediante contratos documentados y versionados.

## 2.1 Modelo comercial

ERP es un producto comercial independiente.

Una organización puede:

- Contratar exclusivamente ERP.
- Contratar ERP con diferentes niveles de capacidades.
- Utilizar ERP sin contratar Facturación Electrónica.
- Integrar ERP con sistemas externos.
- Contratar Facturación Electrónica posteriormente.

La disponibilidad funcional depende del producto, plan, suscripción y entitlements definidos en Management.

ERP no debe controlar comercialmente las suscripciones ni modificar los planes contratados.

# 3. OBJETIVO DEL PRODUCTO

Construir un ERP integral que permita administrar las operaciones empresariales, contables, financieras, comerciales y administrativas de organizaciones de distintos tamaños y sectores.

IMPORTANTE:

No construir un software contable limitado con módulos adicionales.

Construir un ERP integral cuyo dominio contable sea uno de sus componentes fundamentales.

El sistema debe permitir incorporar nuevos dominios empresariales sin comprometer los existentes.

# 4. STACK TECNOLÓGICO OBLIGATORIO

Mantener como referencia tecnológica:

- Kotlin.
- Spring Boot.
- Spring WebFlux.
- Reactor.
- Coroutines cuando corresponda.
- Spring Security.
- PostgreSQL.
- R2DBC cuando sea técnicamente apropiado.
- Redis cuando esté justificado.
- RabbitMQ o Kafka según necesidades reales.
- OpenAPI.
- OAuth 2.0 / OpenID Connect.
- Docker.
- OpenTelemetry.
- Micrometer.

No actualizar versiones ni sustituir tecnologías sin auditar primero las existentes y justificar el cambio.

Evitar programación bloqueante dentro del event loop de WebFlux.

No mezclar indiscriminadamente JDBC/JPA y R2DBC.

Toda decisión tecnológica debe considerar compatibilidad, rendimiento, mantenimiento y costos.

# 5. ARQUITECTURA OBLIGATORIA

Utilizar:

- Domain-Driven Design.
- Hexagonal Architecture.
- Ports & Adapters.
- SOLID.
- Clean Code.
- Bounded Contexts.
- Dependency Inversion.
- CQRS cuando aporte valor real.
- Event-Driven Architecture donde corresponda.

Cada servicio debe tener autonomía funcional.

## 5.1 Estructura hexagonal

Utilizar como referencia:

service-name/
├── domain/
│   ├── model/
│   ├── entity/
│   ├── valueobject/
│   ├── exception/
│   ├── repository/
│   ├── service/
│   └── event/
│
├── application/
│   ├── port/
│   │   ├── input/
│   │   └── output/
│   ├── usecase/
│   ├── command/
│   ├── query/
│   └── service/
│
├── infrastructure/
│   ├── adapter/
│   │   ├── input/
│   │   │   ├── web/
│   │   │   └── messaging/
│   │   └── output/
│   │       ├── persistence/
│   │       ├── messaging/
│   │       ├── external/
│   │       └── storage/
│   ├── config/
│   └── security/
│
└── Application.kt

Esta estructura debe adaptarse al repositorio real.

Reglas:

1. Domain no depende de Spring.
2. Application implementa casos de uso y define puertos.
3. Infrastructure implementa adaptadores.
4. Los controladores no contienen reglas de negocio.
5. No utilizar entidades de persistencia como modelos de dominio.
6. No compartir entidades internas entre servicios.
7. Los contratos externos deben estar versionados.
8. Los límites de cada dominio deben ser verificables.

# 6. AUDITORÍA INICIAL OBLIGATORIA

Antes de modificar código:

## 6.1 Auditoría del repositorio

Inspeccionar:

- Estructura general.
- Módulos Gradle.
- Dependencias.
- Versiones.
- Configuración.
- Paquetes.
- Servicios.
- Controladores.
- Casos de uso.
- Repositorios.
- Entidades.
- Migraciones.
- Integraciones.
- Pruebas.
- Docker.
- CI/CD.
- Documentación.

## 6.2 Auditoría arquitectónica

Identificar:

- Violaciones de arquitectura hexagonal.
- Dependencias circulares.
- Acoplamiento entre dominios.
- Responsabilidades duplicadas.
- Lógica de negocio en controladores.
- Consultas cruzadas.
- Operaciones bloqueantes.
- Uso incorrecto de Reactor.
- Problemas de concurrencia.
- Ausencia de transacciones.
- Manejo incorrecto de excepciones.
- Problemas de integridad.

## 6.3 Auditoría de base de datos

Analizar:

- Modelo entidad-relación.
- Tablas.
- Relaciones.
- Claves.
- Restricciones.
- Índices.
- Migraciones.
- Triggers.
- Funciones.
- Consultas.
- Aislamiento multi-tenant.
- Integridad financiera.
- Historial y auditoría.

## 6.4 Clasificación obligatoria

Clasificar cada funcionalidad:

- IMPLEMENTADO.
- INCOMPLETO.
- PENDIENTE.
- DEFECTUOSO.
- ACOPLADO.
- POR REFACTORIZAR.
- POR VALIDAR.

No declarar implementado algo que solamente tenga una interfaz o un endpoint sin lógica funcional comprobada.

# 7. DOMINIOS FUNCIONALES DEL ERP

Realizar el levantamiento de los siguientes dominios.

Son candidatos de alcance, no una obligación de crear todos inmediatamente.

## 7.1 Contabilidad

- Plan de cuentas.
- Jerarquías contables.
- Cuentas auxiliares.
- Asientos contables.
- Partida doble.
- Débitos y créditos.
- Diarios.
- Mayores.
- Balance de comprobación.
- Balance general.
- Estado de resultados.
- Flujo de efectivo.
- Períodos fiscales.
- Apertura y cierre.
- Asientos de ajuste.
- Asientos de reversión.
- Centros de costos.
- Dimensiones contables.
- Multimoneda.
- Conciliación.
- Auditoría contable.

Garantizar:

- Débitos = créditos en cada asiento confirmado.
- Prohibición de modificar arbitrariamente asientos contabilizados.
- Historial de ajustes.
- Control de períodos cerrados.
- Integridad de los movimientos.
- Trazabilidad hasta la operación de origen.

## 7.2 Finanzas

- Presupuestos.
- Planificación financiera.
- Proyecciones.
- Indicadores.
- Control financiero.
- Gestión de liquidez.
- Análisis de resultados.

## 7.3 Tesorería

- Cajas.
- Bancos.
- Cuentas bancarias.
- Transferencias.
- Movimientos.
- Conciliaciones.
- Flujo de caja.
- Arqueos.
- Control de saldos.

## 7.4 Cuentas por cobrar

- Clientes deudores.
- Facturas y documentos por cobrar.
- Vencimientos.
- Abonos.
- Cobros.
- Anticipos.
- Saldos.
- Notificaciones.
- Envejecimiento de cartera.

El ERP debe poder registrar obligaciones y documentos de cobro sin depender obligatoriamente del producto Facturación Electrónica.

## 7.5 Cuentas por pagar

- Proveedores.
- Obligaciones.
- Vencimientos.
- Pagos.
- Anticipos.
- Retenciones cuando correspondan.
- Saldos.
- Conciliaciones.

## 7.6 Ventas

- Cotizaciones.
- Pedidos.
- Órdenes.
- Clientes.
- Precios.
- Descuentos.
- Comisiones.
- Condiciones comerciales.
- Devoluciones.
- Estados de venta.

## 7.7 Compras

- Solicitudes.
- Cotizaciones.
- Órdenes de compra.
- Proveedores.
- Recepciones.
- Validaciones.
- Devoluciones.
- Costos.

## 7.8 Inventario

- Almacenes.
- Bodegas.
- Existencias.
- Movimientos.
- Transferencias.
- Lotes.
- Series.
- Caducidad.
- Kardex.
- Valorización.
- Inventario físico.
- Ajustes.
- Reservas.
- Trazabilidad.

## 7.9 Otros dominios candidatos

Evaluar según el alcance:

- Activos fijos.
- Gestión de proyectos.
- Recursos humanos.
- Nómina.
- Producción.
- Mantenimiento.
- Gestión documental.
- CRM.
- Reportería.
- Business Intelligence.

No desarrollar estos dominios sin validar prioridad y alcance.

# 8. MODELO MULTI-TENANT

ERP debe operar como SaaS multi-tenant.

Debe permitir:

- Varias organizaciones.
- Usuarios por organización.
- Roles y permisos.
- Sucursales.
- Establecimientos.
- Centros de costos.
- Configuraciones independientes.
- Planes y límites.
- Datos aislados.

Evaluar:

- Shared database.
- Schema per tenant.
- Database per tenant.
- Modelo híbrido.

Implementar aislamiento verificable.

No confiar en tenantId enviado directamente por el usuario.

El contexto del tenant debe proceder de una identidad y contexto de autorización validados.

Garantizar aislamiento en:

- APIs.
- Consultas.
- Cachés.
- Archivos.
- Eventos.
- Procesos asíncronos.
- Reportes.
- Exportaciones.

# 9. INTEGRACIÓN CON MANAGEMENT

Management ya existe.

Auditar su documentación y contratos disponibles antes de implementar la integración.

No inventar endpoints, claims, entidades, permisos ni esquemas.

El ERP debe poder:

1. Validar la identidad recibida.
2. Identificar la organización y tenant.
3. Verificar el producto ERP contratado.
4. Verificar el plan y entitlements.
5. Aplicar límites de consumo.
6. Controlar usuarios y permisos.
7. Gestionar estados de suscripción.
8. Respetar suspensiones y revocaciones.
9. Mantener trazabilidad.

Diferenciar:

- Authentication.
- Authorization.
- Entitlements.
- Tenant Isolation.

No consultar Management innecesariamente en cada operación.

Evaluar sincronización de entitlements, caché segura, eventos de actualización y políticas ante indisponibilidad.

# 10. INTEGRACIÓN CON FACTURACIÓN ELECTRÓNICA

Facturación es otro producto SaaS independiente.

ERP no debe implementar internamente la lógica tributaria que pertenece a Facturación.

Debe permitir:

- Operar sin Facturación.
- Integrarse con Facturación si está contratado.
- Integrarse con proveedores externos cuando corresponda.
- Emitir solicitudes de documentos mediante contratos.
- Consultar referencias y estados.
- Registrar resultados de emisión.
- Mantener su propia información comercial y contable.

No compartir bases de datos.

No acceder directamente a tablas de Facturación.

No importar sus entidades de dominio.

Definir contratos API y eventos versionados.

# 11. INTEGRACIÓN DISTRIBUIDA

Implementar patrones según las necesidades reales:

- REST.
- Event-driven architecture.
- Transactional Outbox.
- Inbox.
- Idempotencia.
- Correlation ID.
- Retry.
- Dead Letter Queue.
- Saga.

Evaluar orquestación y coreografía.

Usar orquestación para procesos empresariales con múltiples etapas y compensaciones.

Usar coreografía para notificaciones y procesos secundarios desacoplados.

No utilizar Saga para operaciones que pueden resolverse correctamente mediante una transacción local.

Las operaciones contables confirmadas deben compensarse mediante operaciones contables válidas, no mediante eliminación de registros históricos.

# 12. SEGURIDAD Y NORMAS ISO

Diseñar controles desde el inicio considerando:

- ISO/IEC 27001:2022.
- ISO/IEC 27002:2022.
- ISO/IEC 27701:2025.
- ISO/IEC 27017:2026.
- ISO 22301:2019.
- ISO/IEC 20000-1:2018.

Verificar la aplicabilidad y vigencia de cada edición antes de elaborar la matriz definitiva.

Considerar también normativa de protección de datos y obligaciones legales de las jurisdicciones objetivo.

Implementar:

- Control de accesos.
- Mínimo privilegio.
- Auditoría.
- Cifrado.
- Gestión de secretos.
- Gestión de vulnerabilidades.
- Seguridad de APIs.
- Protección multi-tenant.
- Gestión de incidentes.
- Backups.
- Recuperación.
- Retención de datos.
- Trazabilidad.
- Gestión de cambios.

No afirmar certificación ni cumplimiento formal por implementar controles técnicos.

Crear una matriz:

CONTROL → REQUISITO → IMPLEMENTACIÓN → RESPONSABLE → EVIDENCIA → PRUEBA.

# 13. API Y CONTRATOS

Definir APIs REST documentadas mediante OpenAPI.

Considerar:

- Versionamiento.
- DTOs específicos.
- Validaciones.
- Paginación.
- Filtros.
- Ordenamiento.
- Idempotencia.
- Manejo uniforme de errores.
- Correlation ID.
- Rate limiting.
- Seguridad.
- Contratos de eventos.

No exponer entidades internas del dominio.

No crear APIs redundantes.

# 14. CALIDAD Y PRUEBAS

Implementar:

- Unit tests.
- Integration tests.
- Architecture tests.
- Contract tests.
- Security tests.
- Multi-tenant isolation tests.
- Database tests.
- Reactive tests.
- Concurrency tests.
- Performance tests.
- End-to-end tests.

Validar especialmente:

- Partida doble.
- Integridad de saldos.
- Cierre contable.
- Concurrencia en inventario.
- Reservas.
- Movimientos.
- Conciliaciones.
- Consistencia de operaciones.
- Aislamiento entre tenants.

Utilizar herramientas compatibles con el stack existente, como JUnit 5, MockK, WebTestClient y Testcontainers.

# 15. OBSERVABILIDAD

Evaluar:

- Micrometer.
- OpenTelemetry.
- Prometheus.
- Grafana.
- Loki.
- Tempo o Jaeger.

Implementar:

- Logs estructurados.
- Métricas.
- Trazas distribuidas.
- Correlation ID.
- Auditoría.
- Alertas.
- Monitoreo de errores.
- Monitoreo de recursos.
- Seguimiento de procesos.

No registrar contraseñas, tokens, secretos ni información sensible innecesaria.

# 16. FASES DE EJECUCIÓN

FASE 0 — Auditoría exclusivamente de lectura.

FASE 1 — Inventario funcional y diagnóstico.

FASE 2 — Auditoría de base de datos.

FASE 3 — Identificación de dominios y Bounded Contexts.

FASE 4 — Diseño arquitectónico objetivo.

FASE 5 — Diseño de multi-tenancy e integración con Management.

FASE 6 — Diseño de integración con Facturación.

FASE 7 — Plan de seguridad y matriz ISO.

FASE 8 — Plan de correcciones y refactorización.

FASE 9 — Implementación por dominios.

FASE 10 — Pruebas e integración.

FASE 11 — Preparación para producción.

No avanzar automáticamente de una fase a otra cuando existan decisiones arquitectónicas importantes pendientes.

# 17. ENTREGABLES OBLIGATORIOS

Generar documentación Markdown:

01_AUDITORIA_AS_IS.md
02_INVENTARIO_FUNCIONAL.md
03_AUDITORIA_DATABASE.md
04_MAPA_DE_DOMINIOS.md
05_ARQUITECTURA_TO_BE.md
06_DISENO_MULTI_TENANT.md
07_INTEGRACION_MANAGEMENT.md
08_INTEGRACION_FACTURACION.md
09_API_CONTRACTS.md
10_EVENT_DRIVEN_ARCHITECTURE.md
11_SAGA_DESIGN.md
12_ISO_COMPLIANCE.md
13_SECURITY_ARCHITECTURE.md
14_TEST_STRATEGY.md
15_OBSERVABILITY.md
16_ROADMAP_IMPLEMENTATION.md
17_GAP_ANALYSIS.md
18_ARCHITECTURE_DECISIONS.md

Cada documento debe basarse en evidencia técnica y decisiones justificadas.

# 18. REGLAS DE EJECUCIÓN

- No modificar código durante la auditoría inicial.
- No reconstruir funcionalidades existentes.
- No asumir que un módulo está terminado porque compila.
- No inventar contratos de Management.
- No duplicar responsabilidades de Management.
- No mezclar ERP y Facturación.
- No crear microservicios sin justificar su autonomía.
- No compartir bases de datos entre productos.
- No utilizar dependencias circulares.
- No sacrificar integridad contable por rendimiento.
- No introducir operaciones bloqueantes en WebFlux sin aislamiento.
- No actualizar dependencias sin análisis.
- No eliminar información sin autorización.
- No declarar pruebas exitosas sin ejecutarlas.
- No declarar cumplimiento ISO sin evidencia.
- Documentar todos los cambios.
- Mantener compatibilidad con los contratos existentes cuando corresponda.

# 19. RESULTADO ESPERADO

Entregar un ERP SaaS empresarial:

- Independiente de Facturación.
- Integrado con Management.
- Multi-tenant.
- Modular.
- Contable y financiero.
- Extensible.
- Seguro.
- Auditable.
- Escalable.
- Basado en arquitectura hexagonal.
- Preparado para integrar nuevos productos y servicios.

PRIMERA INSTRUCCIÓN:

Comienza exclusivamente con la FASE 0.

Inspecciona el repositorio completo y genera un diagnóstico técnico inicial.

NO MODIFIQUES CÓDIGO.

NO CREES ARCHIVOS DE IMPLEMENTACIÓN.

NO ACTUALICES DEPENDENCIAS.

NO EJECUTES MIGRACIONES.

Entrega hallazgos, evidencia, riesgos y decisiones pendientes.

Espera autorización antes de comenzar cualquier implementación.