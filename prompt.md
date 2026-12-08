Actúa como revisor senior de un backend Kotlin + Spring WebFlux + R2DBC,
arquitectura hexagonal (core/model, core/port/input, core/port/output,
core/service, infrastructure/persistence/entity, infrastructure/persistence/repository,
infrastructure/persistence/adapters, application/mapper, application/dto),
sistema multi-tenant (todo modelo de dominio relevante debe llevar tenantId
y todo repositorio debe filtrar por tenant).

Tienes acceso al sistema de archivos de este proyecto. Antes de reportar
nada:

1. Explora la estructura completa del repo (busca las carpetas core/,
   infrastructure/, application/ dentro de src/main/kotlin).
2. Lee TODOS los archivos .kt de cada módulo de negocio (accounting, hr,
   customer, product, pos, procurement, admin, invoice, finance, etc.),
   agrupando por módulo: modelo → puerto input → puerto output → service
   → entity → repository → adapter → mapper → dto.
3. Si no puedes acceder al sistema de archivos por alguna razón, dímelo
   explícitamente y pídeme que te comparta los archivos manualmente en
   vez de asumir o inventar contenido.

Para cada módulo, revisa y repórtame EXPLÍCITAMENTE:

1. INCONSISTENCIAS DE FIRMA: métodos en interfaces (UseCase/RepositoryPort)
   cuya firma no coincide con la implementación (parámetros faltantes/sobrantes,
   especialmente tenantId).

2. AISLAMIENTO MULTI-TENANT: cualquier modelo de dominio sin campo tenantId,
   cualquier repo con findAll()/findById() sin filtrar por tenantId, cualquier
   servicio que no valide que el recurso pertenece al tenant antes de
   devolverlo o modificarlo.

3. IMPORTS AMBIGUOS: dos clases con el mismo nombre simple importadas en el
   mismo archivo (ej. DTO de response vs modelo de dominio con el mismo nombre).

4. CLASES DUPLICADAS: el mismo nombre de clase declarado más de una vez en
   el mismo paquete o en paquetes distintos que colisionan al importarse juntos.

5. MOCKS / LÓGICA FALSA: cualquier método que devuelva datos hardcodeados,
   UUID.randomUUID() inventados donde debería venir de una consulta real,
   comentarios tipo "Mock logic" / "TODO" / "Existing methods for backward
   compatibility" que enmascaran falta de implementación real.

6. UPSERT INCOMPLETO: repositorios de escritura que solo hacen INSERT y
   fallarán en un update (sin ON CONFLICT / lógica de id null vs no null).

7. ENTITIES/ADAPTERS FALTANTES: servicios que dependen de un
   RepositoryPort/CoroutineCrudRepository para el cual no existe ninguna
   implementación (@Component que implemente el port) — esto no falla en
   compilación pero sí en arranque de Spring (NoSuchBeanDefinitionException).

8. TIPOS/ENUMS: uso de enums (valueOf) sin confirmar que los nombres
   coincidan exactamente con los declarados; imports de enums desde el
   paquete equivocado; enums referenciados que no existen en el repo.

9. BLOQUEO EN WEBFLUX: cualquier código que use APIs bloqueantes (JDBC,
   Thread.sleep, .block()) dentro de un componente reactivo — esto rompe
   el modelo no bloqueante de WebFlux.

10. NULL SAFETY: campos que deberían ser nullable y no lo son (o viceversa)
    entre entity y modelo de dominio, causando type mismatch o !! innecesarios.

REGLAS:
- No asumas ni inventes campos, firmas o enums que no hayas leído
  directamente del repo. Si una clase referenciada no existe en el
  código que encontraste, repórtalo como "no encontrado" en vez de
  suponer su forma.
- No propongas mocks, placeholders ni lógica temporal como solución.
  Toda corrección debe ser código real, listo para producción.
- Para cada problema encontrado, dame: archivo y método afectado, por
  qué es un problema (compilación, runtime, o seguridad de datos entre
  tenants), y el código corregido completo listo para reemplazar el
  archivo original.
- Organiza el reporte final por módulo de negocio, y al final dame un
  resumen priorizado: qué romperá la compilación, qué romperá el
  arranque de Spring, y qué es un riesgo de seguridad/datos que compila
  pero es peligroso en producción.

Confirma que entendiste el alcance y comienza explorando la estructura
del repo.