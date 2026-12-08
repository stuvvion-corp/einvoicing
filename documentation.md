Perfecto.
Te dejo documentación técnica clara para aplicar Primary/Replica (Write/Read split) correctamente en tus Repositories y Services usando:

Java 24

Spring Boot WebFlux

R2DBC

PostgreSQL Primary + Replica

📘 Arquitectura: Read / Write Split en WebFlux
🎯 Objetivo

Separar:

WRITE traffic → postgres-primary

READ traffic → postgres-replica

Para:

Reducir carga en primary

Escalar lectura

Mejorar throughput ERP (facturación + reportes + ecommerce)

1️⃣ DIAGRAMA LÓGICO
API (WebFlux)
│
├── writeDatabaseClient  ───► postgres-primary
│
└── readDatabaseClient   ───► postgres-replica
2️⃣ Estructura recomendada por capa
infrastructure/
config/
DatabaseConfig.kt

domain/
repository/
UserRepository.kt (interface)

infrastructure/
repository/
UserWriteRepository.kt
UserReadRepository.kt

application/
service/
UserService.kt

Separar lectura y escritura es arquitectura enterprise correcta.

3️⃣ Repositorios
✅ 3.1 Write Repository

Ubicación:

infrastructure/repository/UserWriteRepository.kt
@Repository
class UserWriteRepository(
private val writeDatabaseClient: DatabaseClient
) {

    fun save(user: User): Mono<Void> =
        writeDatabaseClient.sql(
            """
            INSERT INTO users(id, name, email)
            VALUES (:id, :name, :email)
            """
        )
            .bind("id", user.id)
            .bind("name", user.name)
            .bind("email", user.email)
            .then()

    fun updateEmail(id: UUID, email: String): Mono<Void> =
        writeDatabaseClient.sql(
            """
            UPDATE users SET email = :email
            WHERE id = :id
            """
        )
            .bind("id", id)
            .bind("email", email)
            .then()
}
✅ 3.2 Read Repository

Ubicación:

infrastructure/repository/UserReadRepository.kt
@Repository
class UserReadRepository(
@Qualifier("readDatabaseClient")
private val readDatabaseClient: DatabaseClient
) {

    fun findById(id: UUID): Mono<User> =
        readDatabaseClient.sql(
            """
            SELECT id, name, email
            FROM users
            WHERE id = :id
            """
        )
            .bind("id", id)
            .map { row, _ ->
                User(
                    id = row.get("id", UUID::class.java)!!,
                    name = row.get("name", String::class.java)!!,
                    email = row.get("email", String::class.java)!!
                )
            }
            .one()

    fun findAll(): Flux<User> =
        readDatabaseClient.sql(
            """
            SELECT id, name, email
            FROM users
            """
        )
            .map { row, _ ->
                User(
                    id = row.get("id", UUID::class.java)!!,
                    name = row.get("name", String::class.java)!!,
                    email = row.get("email", String::class.java)!!
                )
            }
            .all()
}
4️⃣ Service Layer (Correcto en ERP)

Nunca mezcles SQL en el Service.

Ubicación:

application/service/UserService.kt
@Service
class UserService(
private val userWriteRepository: UserWriteRepository,
private val userReadRepository: UserReadRepository
) {

    fun createUser(user: User): Mono<Void> =
        userWriteRepository.save(user)

    fun getUser(id: UUID): Mono<User> =
        userReadRepository.findById(id)

    fun listUsers(): Flux<User> =
        userReadRepository.findAll()

    fun updateEmail(id: UUID, email: String): Mono<Void> =
        userWriteRepository.updateEmail(id, email)
}
5️⃣ Regla Arquitectónica
Operación	Usa
INSERT	writeDatabaseClient
UPDATE	writeDatabaseClient
DELETE	writeDatabaseClient
SELECT simple	readDatabaseClient
SELECT pesado (reportes)	readDatabaseClient
SELECT inmediatamente después de WRITE	primary (consistencia fuerte)
6️⃣ Caso crítico ERP: Read-after-Write

Problema:

INSERT factura
→ inmediatamente SELECT factura

La replica puede no estar sincronizada aún.

Solución:

Para lecturas críticas inmediatas, usa el writeDatabaseClient.

Ejemplo:

fun getFacturaAfterInsert(id: UUID): Mono<Factura> =
writeDatabaseClient.sql("SELECT * FROM facturas WHERE id = :id")
.bind("id", id)
.map { row, _ -> ... }
.one()
7️⃣ Patrón Enterprise Mejorado

En sistemas grandes (ERP + ecommerce) se usa:

CommandRepository → Primary
QueryRepository   → Replica

Eso es básicamente CQRS simplificado.

8️⃣ ¿Y si quiero algo más avanzado?

Puedes hacer:

Routing automático por contexto transaccional

Routing por anotación custom

Fallback automático a primary si replica falla

Pool separado con límites distintos

Circuit breaker solo para replica

9️⃣ Buenas prácticas en producción
✔ Replica solo lectura

Configurar en Postgres:

default_transaction_read_only = on
✔ Indexación correcta

Si no indexas, replica no te salva.

✔ Monitorear replication lag

Si el lag es alto → problemas de reporting.

🔥 Impacto en tu ERP

Con esto:

Facturación (writes) → Primary

Dashboard, reportes, búsquedas → Replica

Ecommerce catálogo → Replica

Pagos y transacciones → Primary

Te queda una arquitectura enterprise real.

Si quieres ahora podemos:

Implementar routing automático por anotación (@ReadOnly)

Agregar fallback si replica cae

Integrar Resilience4j reactive

Diseñar multi-tenant por schema dinámico

¿Cuál quieres que bajemos a nivel código real


# 1. Limpieza total si vienes de un estado roto (opcional, solo si sospechas de datos corruptos)
docker compose down -v

# 2. Levanta SOLO la infraestructura base primero, espera a que estén healthy
docker compose --env-file .env.dev up -d postgres-primary redis

# 3. Verifica que ambos estén "healthy" antes de continuar (no solo "running")
docker compose ps
# Debes ver "healthy" en la columna STATUS de postgres-primary y redis, no solo "Up"

# 4. Si migras el schema manualmente en vez de dejarlo a spring.sql.init:
#    aquí es el momento — antes de levantar la réplica o el api

# 5. Levanta el resto (build incluido)
export COMPOSE_BAKE=true && docker compose --env-file .env.dev up --build
docker compose --env-file .env.dev up --build

# 6. Si el build ya se hizo antes y solo cambiaste código Kotlin, evita rebuildear todo:
docker compose --env-file .env.dev up --build api

# logs
docker compose --env-file .env.dev logs api --tail=200