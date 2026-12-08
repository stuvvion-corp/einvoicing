🏗️ Arquitectura de Datos: ERP de Facturación y Restaurantes
Este documento detalla la infraestructura de base de datos basada en PostgreSQL 16, diseñada para alta disponibilidad y escalabilidad de lectura mediante una arquitectura de Replicación por Streaming.
1. Diagrama de Infraestructura (Mermaid)
   mermaid
   graph TD
   App[Spring Boot Kotlin API] -- Escritura / Transacciones --> Primary[Postgres Primary :5433]
   App -- Consultas / Reportes --> Replica[Postgres Replica :5434]
   Grafana[Grafana Dashboard] -- Análisis / Métricas --> Replica
   Primary -- Streaming Replication WAL --> Replica

   subgraph "Monitoreo de Salud"
   Replica -- Check Lag --> LagStatus{¿Retraso > 10s?}
   LagStatus -- Sí --> Alert[Alerta en Grafana]
   end
   Usa el código con precaución.

2. Configuración de Servicios (Docker Compose)
   La arquitectura separa el tráfico para optimizar el "Rush Hour" de los restaurantes:
   Servicio	Imagen	Puerto Host	Rol
   postgres-primary	pgvector/pgvector:pg16	5433	Escritura, Facturación, Gestión de Mesas.
   postgres-replica	pgvector/pgvector:pg16	5434	Lectura, Reportes de Cierre, Spring AI, Grafana.
3. Estrategia de Conexión en Spring Boot (Kotlin + R2DBC)
   Para que el ERP sea eficiente, se deben configurar dos fábricas de conexiones en el application.properties:
   properties
# CONFIGURACIÓN DE ESCRITURA (PRIMARY)
spring.r2dbc.url=r2dbc:postgresql://127.0.0.1:5433/kuaipiao
spring.r2dbc.username=postgres
spring.r2dbc.password=nimda

# CONFIGURACIÓN DE LECTURA (REPLICA)
app.r2dbc.read.url=r2dbc:postgresql://127.0.0.1:5434/kuaipiao
app.r2dbc.read.username=postgres
app.r2dbc.read.password=nimda
Usa el código con precaución.

4. Monitoreo de Salud y Replication Lag (NUEVO)
   En un ERP, es crítico saber si la réplica está al día. Si el "Lag" es muy alto, un reporte de ventas podría dar datos falsos.
   A. Consulta de Verificación (Ejecutar en el Primario)
   Para ver el estado de la conexión de la réplica desde el servidor principal:
   sql
   SELECT
   client_addr,
   state,
   sent_lsn,
   write_lsn,
   flush_lsn,
   replay_lsn,
   (sent_lsn - replay_lsn) AS byte_lag
   FROM pg_stat_replication;
   Usa el código con precaución.

B. Health Check en el archivo docker-compose.yml
Se recomienda añadir esta validación para que Docker sepa si la base de datos está lista para recibir tráfico:
yaml
healthcheck:
test: ["CMD-SHELL", "pg_isready -U postgres -d kuaipiao"]
interval: 10s
timeout: 5s
retries: 5
Usa el código con precaución.

C. Alerta de Retraso (Replication Lag)
Si el byte_lag es mayor a 0 por mucho tiempo, significa que la red entre contenedores está lenta o el primario tiene demasiada carga.
5. Mantenimiento y Migraciones
   Inicialización Automática
   El esquema se sincroniza mediante volúmenes en el Primario:
   El archivo schema.sql se monta en /docker-entrypoint-initdb.d/.
   El Primario lo ejecuta al primer arranque.
   La Réplica lo clona mediante pg_basebackup.
   Comandos de Emergencia
   Limpiar y reiniciar todo (CUIDADO: Borra datos):
   bash
   docker compose down -v && docker compose up -d
   Usa el código con precaución.

Ver por qué la réplica no conecta:
bash
docker logs facturacion-dev-postgres-replica
Usa el código con precaución.

6. Ventajas para el Futuro del ERP
   Facturación Electrónica Prioritaria: Los procesos legales (firmado y envío de facturas) nunca competirán por recursos con los reportes de ventas.
   IA sin Bloqueos: Las consultas de Spring AI para predecir ventas en el restaurante se ejecutan al 100% en la réplica.
   Escalabilidad Horizontal: Si el sistema de restaurantes crece, puedes añadir una segunda réplica solo para el área de cocina/pedidos.
