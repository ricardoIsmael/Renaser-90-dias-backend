# Consultas a la base por endpoint — medición del 2026-12-03

Medición **dinámica**: cuántas sentencias SQL llegan a la base en cada petición HTTP que hace la suite de integración (`*IT.java`, Testcontainers con Postgres real). La complementa el análisis estático del código, que se hizo aparte.

> **Atención.** Medición PARCIAL. La corrida de la suite de integración se cortó por falta de memoria en la máquina compartida después de ~113 de las 204 clases `*IT` (en orden alfabético de paquete: academy, calendar, chat, community, cuenta, evidence y parte de habits). Quedaron sin correr leadership, mentoring, moderacion, notifications, onboarding, phasecontracts, plataforma, points, rag, rocks, shared, support, users y el resto de habits: sus endpoints figuran como «no cubiertos» aunque tengan IT. Además, con la medición prendida falla `BienvenidaEnGrupoIT.laMigracionMarcaLasExistentes` (castea el DataSource a HikariDataSource) y, como la JVM murió sin apagarse, no quedaron las cifras de sentencias fuera de petición ni las asíncronas. Para completarla: correr las partes integracion-a e integracion-b por separado (comando abajo, con `-Dit.test=...` de scripts/verificar.sh) y juntar los .jsonl con este script.

## Cómo se midió

- `ConsultasPorEndpoint` (solo en `src/test`, apagado por defecto) envuelve el `DataSource` a nivel JDBC: cuenta JPA/Hibernate, `JdbcClient` y `JdbcTemplate` por igual. Cada `execute*` es una sentencia; un `executeBatch` cuenta como **una** (un viaje a la base).
- Un filtro de servlet, primero en la cadena (antes de Spring Security), asocia las sentencias del hilo con la petición y guarda método, **patrón** del mapping, estado HTTP y lo contado. Por eso las cifras **incluyen** lo que cuesta la sesión y los permisos.
- Las peticiones que Security corta (401/403) no llegan al controlador; su patrón se resuelve con el mismo mapping y se cuentan aparte.
- Las cifras de cada endpoint se toman de sus llamadas **exitosas** (2xx/3xx que llegaron al controlador); si no tuvo ninguna, de todas.
- **Posible N+1**: la misma sentencia (normalizada: sin literales y con las listas `IN` colapsadas) se repite ≥ 3 veces en una sola petición, o la llamada exitosa más cara supera a la más barata en ≥ 10 sentencias repitiendo SQL.
- Lo que corre en un hilo virtual lanzado por la petición (`@Async`, cuerpo de un streaming) va en la columna «asínc.»; lo de otros hilos (tareas programadas, preparación de datos de la prueba, Flyway) no se atribuye a ningún endpoint.
- Reproducir: `pesado.sh ./mvnw -B -ntp verify -Dtest=NingunaPruebaUnitaria -Dsurefire.failIfNoSpecifiedTests=false -Dconsultas.medir=true -Djacoco.skip=true` y `python3 scripts/consultas-por-endpoint.py --md <este archivo> target/consultas-por-peticion.jsonl`.

**Límite importante**: los datos son los que arma cada prueba (pocos registros). Un endpoint que en la medición cuesta poco puede crecer en producción con más filas; por eso la bandera de N+1 por repetición importa más que el número absoluto.

## Resumen

- Peticiones medidas: **1422** (2 sin patrón de controlador).
- Endpoints medidos: **135** de **559** mappings de `src/main`; sin cubrir por ninguna IT: **428**.
- Endpoints con posible N+1: **47**.
- Sentencias fuera de una petición (no atribuibles): 0; asíncronas atribuidas a un endpoint: 0.

## Top 30 más caros

| # | Método | Patrón | Llamadas | Mín | Mediana | Máx | SELECT/INSERT/UPDATE/DELETE (prom.) | N+1 |
|---|---|---|---|---|---|---|---|---|
| 1 | PUT | `/api/v1/soporte-ti/roles/{id}` | 14 | 23 | 23 | 67 | 16/14/3/1 | sí |
| 2 | POST | `/api/v1/soporte-ti/roles` | 40 | 15 | 15 | 60 | 10/8.3/2/0 | sí |
| 3 | POST | `/api/v1/soporte-ti/ver-como` | 22 | 6 | 25 | 49 | 15.7/4.9/1.9/0 | sí |
| 4 | GET | `/api/v1/chat/conversations` | 13 | 15 | 27 | 41 | 26.2/1.4/0/0 | sí |
| 5 | GET | `/api/v1/leadership/groups/{groupId}/people/{personId}/radar` | 4 | 37 | 37 | 37 | 37/0/0/0 | sí |
| 6 | GET | `/api/v1/leadership/people/{personId}/radar` | 7 | 33 | 33 | 34 | 33.2/0/0/0 | sí |
| 7 | POST | `/api/v1/account-requests/{id}/approve` | 43 | 15 | 15 | 34 | 11.8/3.8/2.8/0.4 | sí |
| 8 | GET | `/api/v1/mentor/groups/{groupId}/learners/{userId}/radar` | 11 | 29 | 29 | 29 | 29/0/0/0 | sí |
| 9 | GET | `/api/v1/radar/history` | 1 | 24 | 24 | 24 | 24/0/0/0 | sí |
| 10 | PUT | `/api/v1/calendar/events/{id}/attendance/{userId}` | 22 | 15 | 23 | 24 | 19.3/0.6/0/0.1 |  |
| 11 | POST | `/api/v1/carreras` | 24 | 3 | 9 | 24 | 9.7/2.2/1.7/0 | sí |
| 12 | POST | `/api/v1/calendar/events/{id}/attendance/close` | 6 | 23 | 23 | 23 | 22.3/0.7/0/0 |  |
| 13 | POST | `/api/v1/calendar/events/{id}/attendance/reopen` | 4 | 22 | 22 | 22 | 21/0/0/1 |  |
| 14 | GET | `/api/v1/calendar/events/{id}/attendance` | 11 | 21 | 21 | 22 | 21.3/0/0/0 |  |
| 15 | GET | `/api/v1/calendar/events/{id}/responses` | 8 | 20 | 20 | 21 | 20.4/0/0/0 |  |
| 16 | GET | `/api/v1/chat/conversations/{id}/miembros/{usuarioId}/foto` | 17 | 16 | 19 | 21 | 19.4/0/0/0 | sí |
| 17 | POST | `/api/v1/habit-tracks/{id}/auto-measurement` | 2 | 6 | 13.5 | 21 | 10.5/1.5/1.5/0 | sí |
| 18 | DELETE | `/api/v1/soporte-ti/roles/{id}` | 13 | 19 | 19 | 19 | 13/2/3/1 |  |
| 19 | GET | `/api/v1/chat/conversations/{id}/participants` | 30 | 11 | 17 | 19 | 14.9/0/0/0 | sí |
| 20 | POST | `/api/v1/soporte-ti/roles/{id}/reemplazar` | 11 | 18 | 18 | 18 | 13/2/3/0 |  |
| 21 | PUT | `/api/v1/soporte-ti/funcionalidades/{clave}/despliegue` | 22 | 14 | 16 | 16 | 8.5/2.8/4/0.2 |  |
| 22 | PATCH | `/api/v1/users/{id}/role` | 18 | 8 | 16 | 16 | 9.9/1.8/2.8/0 | sí |
| 23 | GET | `/api/v1/chat/conversations/{conversationId}/messages` | 27 | 9 | 14 | 16 | 13.5/0/0/0 | sí |
| 24 | PUT | `/api/v1/soporte-ti/funcionalidades/{clave}` | 25 | 14 | 15 | 15 | 8/3.5/2.2/1 | sí |
| 25 | POST | `/api/v1/chat/conversations/{conversationId}/messages` | 35 | 10 | 14 | 15 | 10.5/2/1/0 |  |
| 26 | PUT | `/api/v1/soporte-ti/funcionalidades/{clave}/despliegue/probadores/{usuarioId}` | 13 | 14 | 14 | 14 | 9/3/2/0 | sí |
| 27 | PUT | `/api/v1/calendar/events/{id}/rsvp` | 4 | 10 | 13 | 14 | 11/1.2/0.2/0 | sí |
| 28 | POST | `/api/v1/chat/conversations/{id}/read` | 7 | 7 | 12 | 14 | 10/0/1/0 | sí |
| 29 | PUT | `/api/v1/admin/codigo-renaser-en-fichas` | 14 | 3 | 11 | 14 | 4.7/3/2.1/0.9 | sí |
| 30 | GET | `/api/v1/me/cells` | 18 | 5 | 5 | 14 | 6.8/0/0/0 | sí |

## Sospechas de N+1

### PUT `/api/v1/soporte-ti/roles/{id}`

Controlador: `RolesPersonalizadosSoporteTiController#editar` · sentencias mín/mediana/máx: 23/23/67 · IT: AvisoDeRolConPersonasIT, RolPersonalizadoDePuntaAPuntaIT, RolesPersonalizadosConsolaIT

- Crece entre llamadas: de 23 a 67 sentencias (la más cara con 17 distintas, en `RolPersonalizadoDePuntaAPuntaIT`).
- **45 veces** en una petición (`RolPersonalizadoDePuntaAPuntaIT`):

  ```sql
  insert into renaser.roles_personalizados_funcionalidades (rol_id, clave) values (?…)
  ```

### POST `/api/v1/soporte-ti/roles`

Controlador: `RolesPersonalizadosSoporteTiController#crear` · sentencias mín/mediana/máx: 15/15/60 · IT: AvisoDeRolConPersonasIT, RolPersonalizadoDePuntaAPuntaIT, RolesPersonalizadosConsolaIT, VerComoDePuntaAPuntaIT

- Crece entre llamadas: de 15 a 60 sentencias (la más cara con 13 distintas, en `RolPersonalizadoDePuntaAPuntaIT`).
- **45 veces** en una petición (`RolPersonalizadoDePuntaAPuntaIT`):

  ```sql
  insert into renaser.roles_personalizados_funcionalidades (rol_id, clave) values (?…)
  ```

### DELETE `/api/v1/admin/formaciones/{codigo}/imagen`

Controlador: `ImagenDeLaFormacionAdminController#volverALaOriginal` · sentencias mín/mediana/máx: 10/10/10 · IT: IdentidadPorFormacionIT

- **6 veces** en una petición (`IdentidadPorFormacionIT`):

  ```sql
  select formacion, pieza, texto, portada_ruta, cambiado_por, cambiado_en from renaser.cambios_bienvenida where formacion = ? and pieza = ? order by id desc limit ?
  ```
- **3 veces** en una petición (`IdentidadPorFormacionIT`):

  ```sql
  select uje1_0.id,uje1_0.avatar_url,uje1_0.baja_solicitada_en,uje1_0.bio,uje1_0.departamento,uje1_0.email,uje1_0.es_cuenta_de_prueba,uje1_0.estado,uje1_0.nombre_completo,(select rp.nombre from renaser.roles_personalizados rp where rp.id = uje1_0.rol_personalizado_id and rp.activo and rp.rol_base = uje1_0.rol),uje1_0.rol,uje1_0.rol_personalizado_id,uje1_0.ultima_actividad_en from renaser.usuarios uj…
  ```

### POST `/api/v1/soporte-ti/ver-como`

Controlador: `VerComoSoporteTiController#abrir` · sentencias mín/mediana/máx: 6/25/49 · IT: VerComoDePuntaAPuntaIT

- Crece entre llamadas: de 6 a 49 sentencias (la más cara con 24 distintas, en `VerComoDePuntaAPuntaIT`).
- **5 veces** en una petición (`VerComoDePuntaAPuntaIT`):

  ```sql
  select uje1_0.id,uje1_0.avatar_url,uje1_0.baja_solicitada_en,uje1_0.bio,uje1_0.departamento,uje1_0.email,uje1_0.es_cuenta_de_prueba,uje1_0.estado,uje1_0.nombre_completo,(select rp.nombre from renaser.roles_personalizados rp where rp.id = uje1_0.rol_personalizado_id and rp.activo and rp.rol_base = uje1_0.rol),uje1_0.rol,uje1_0.rol_personalizado_id,uje1_0.ultima_actividad_en from renaser.usuarios uj…
  ```
- **4 veces** en una petición (`VerComoDePuntaAPuntaIT`):

  ```sql
  select mpje1_0.usuario_id,mpje1_0.actualizado_en,mpje1_0.bio,mpje1_0.creado_en,mpje1_0.especialidad,mpje1_0.estado_operativo,mpje1_0.nivel from renaser.perfiles_mentor mpje1_0 where mpje1_0.usuario_id=?
  ```
- **4 veces** en una petición (`VerComoDePuntaAPuntaIT`):

  ```sql
  select ? from (select pg_advisory_xact_lock(?…)) as candado
  ```

### GET `/api/v1/chat/conversations`

Controlador: `ConversacionController#listar` · sentencias mín/mediana/máx: 15/27/41 · IT: AdminVeTodosLosGruposIT, ChatDeGrupoTerminadoIT, FotoDelGrupoIT, IdentidadPorFormacionIT

- Crece entre llamadas: de 15 a 41 sentencias (la más cara con 23 distintas, en `AdminVeTodosLosGruposIT`).
- **5 veces** en una petición (`AdminVeTodosLosGruposIT`):

  ```sql
  select formacion, pieza, texto, portada_ruta, cambiado_por, cambiado_en from renaser.cambios_bienvenida where formacion = ? and pieza = ? order by id desc limit ?
  ```
- **3 veces** en una petición (`IdentidadPorFormacionIT`):

  ```sql
  select uje1_0.id,uje1_0.avatar_url,uje1_0.baja_solicitada_en,uje1_0.bio,uje1_0.departamento,uje1_0.email,uje1_0.es_cuenta_de_prueba,uje1_0.estado,uje1_0.nombre_completo,(select rp.nombre from renaser.roles_personalizados rp where rp.id = uje1_0.rol_personalizado_id and rp.activo and rp.rol_base = uje1_0.rol),uje1_0.rol,uje1_0.rol_personalizado_id,uje1_0.ultima_actividad_en from renaser.usuarios uj…
  ```
- **3 veces** en una petición (`IdentidadPorFormacionIT`):

  ```sql
  select u.rol::text as rol, pp.formacion, coalesce(pp.duracion_dias, ?) as duracion_dias, (pp.programa_activado_en is not null) as activado from renaser.usuarios u left join renaser.participantes_programa pp on pp.usuario_id = u.id where u.id = ?
  ```

### GET `/api/v1/admin/onboarding/dashboard`

Controlador: `OnboardingDashboardController#dashboard` · sentencias mín/mediana/máx: 12/12/12 · IT: VerComoDePuntaAPuntaIT

- **5 veces** en una petición (`VerComoDePuntaAPuntaIT`):

  ```sql
  select count(gvje1_0.id) from renaser.grabaciones_v90 gvje1_0 where gvje1_0.estado_ia=?
  ```

### POST `/api/v1/admin/ranking/snapshots`

Controlador: `RegeneracionRankingAdminController#regenerar` · sentencias mín/mediana/máx: 12/12/12 · IT: VerComoDePuntaAPuntaIT

- **5 veces** en una petición (`VerComoDePuntaAPuntaIT`):

  ```sql
  select uje1_0.id,uje1_0.avatar_url,uje1_0.baja_solicitada_en,uje1_0.bio,uje1_0.departamento,uje1_0.email,uje1_0.es_cuenta_de_prueba,uje1_0.estado,uje1_0.nombre_completo,(select rp.nombre from renaser.roles_personalizados rp where rp.id = uje1_0.rol_personalizado_id and rp.activo and rp.rol_base = uje1_0.rol),uje1_0.rol,uje1_0.rol_personalizado_id,uje1_0.ultima_actividad_en from renaser.usuarios uj…
  ```
- **5 veces** en una petición (`VerComoDePuntaAPuntaIT`):

  ```sql
  delete from renaser.ranking_aprendices raje1_0 where raje1_0.tipo=? and raje1_0.fecha=?
  ```

### GET `/api/v1/admin/trainees/{id}`

Controlador: `TraineeAdminController#detalle` · sentencias mín/mediana/máx: 8/9/9 · IT: AceptarConFormacionIT, WhatsappEnAdminTraineesIT

- **5 veces** en una petición (`AceptarConFormacionIT`):

  ```sql
  select uje1_0.id,uje1_0.avatar_url,uje1_0.baja_solicitada_en,uje1_0.bio,uje1_0.departamento,uje1_0.email,uje1_0.es_cuenta_de_prueba,uje1_0.estado,uje1_0.nombre_completo,(select rp.nombre from renaser.roles_personalizados rp where rp.id = uje1_0.rol_personalizado_id and rp.activo and rp.rol_base = uje1_0.rol),uje1_0.rol,uje1_0.rol_personalizado_id,uje1_0.ultima_actividad_en from renaser.usuarios uj…
  ```

### GET `/api/v1/leadership/groups/{groupId}/people/{personId}/radar`

Controlador: `CumplimientoDelLiderController#radar` · sentencias mín/mediana/máx: 37/37/37 · IT: CodigoRenaserEnFichasIT

- **4 veces** en una petición (`CodigoRenaserEnFichasIT`):

  ```sql
  select uje1_0.id,uje1_0.avatar_url,uje1_0.baja_solicitada_en,uje1_0.bio,uje1_0.departamento,uje1_0.email,uje1_0.es_cuenta_de_prueba,uje1_0.estado,uje1_0.nombre_completo,(select rp.nombre from renaser.roles_personalizados rp where rp.id = uje1_0.rol_personalizado_id and rp.activo and rp.rol_base = uje1_0.rol),uje1_0.rol,uje1_0.rol_personalizado_id,uje1_0.ultima_actividad_en from renaser.usuarios uj…
  ```
- **4 veces** en una petición (`CodigoRenaserEnFichasIT`):

  ```sql
  select (pp.usuario_id is not null) as inscrito, coalesce(pp.dia_programa, ?) as dia_programa, pp.fecha_inicio, coalesce(pp.timezone, ?) as timezone, pp.celula_id, pp.mentor_id, u.rol, u.estado, pp.programa_activado_en, coalesce(pp.dias_ajuste_programa, ?) as dias_ajuste_programa, coalesce(pp.formacion, ?) as formacion, coalesce(pp.duracion_dias, ?) as duracion_dias from renaser.usuarios u left joi…
  ```
- **4 veces** en una petición (`CodigoRenaserEnFichasIT`):

  ```sql
  select pmje1_0.cohorte_id,pmje1_0.actualizado_en,pmje1_0.cadencia_rotacion,pmje1_0.capacidad_celula,pmje1_0.celula_recepcion_id,pmje1_0.creado_en,pmje1_0.dia_traslado,pmje1_0.dias_sin_actividad_alerta,pmje1_0.version,pmje1_0.zona_horaria from renaser.politicas_mentoria pmje1_0 where pmje1_0.cohorte_id=?
  ```

### GET `/api/v1/leadership/people/{personId}/radar`

Controlador: `PersonasDelProgramaController#radar` · sentencias mín/mediana/máx: 33/33/34 · IT: CodigoRenaserEnFichasIT

- **4 veces** en una petición (`CodigoRenaserEnFichasIT`):

  ```sql
  select (pp.usuario_id is not null) as inscrito, coalesce(pp.dia_programa, ?) as dia_programa, pp.fecha_inicio, coalesce(pp.timezone, ?) as timezone, pp.celula_id, pp.mentor_id, u.rol, u.estado, pp.programa_activado_en, coalesce(pp.dias_ajuste_programa, ?) as dias_ajuste_programa, coalesce(pp.formacion, ?) as formacion, coalesce(pp.duracion_dias, ?) as duracion_dias from renaser.usuarios u left joi…
  ```
- **4 veces** en una petición (`CodigoRenaserEnFichasIT`):

  ```sql
  select uje1_0.id,uje1_0.avatar_url,uje1_0.baja_solicitada_en,uje1_0.bio,uje1_0.departamento,uje1_0.email,uje1_0.es_cuenta_de_prueba,uje1_0.estado,uje1_0.nombre_completo,(select rp.nombre from renaser.roles_personalizados rp where rp.id = uje1_0.rol_personalizado_id and rp.activo and rp.rol_base = uje1_0.rol),uje1_0.rol,uje1_0.rol_personalizado_id,uje1_0.ultima_actividad_en from renaser.usuarios uj…
  ```

### GET `/api/v1/radar/history`

Controlador: `RadarController#historial` · sentencias mín/mediana/máx: 24/24/24 · IT: CodigoRenaserEnFichasIT

- **4 veces** en una petición (`CodigoRenaserEnFichasIT`):

  ```sql
  select (pp.usuario_id is not null) as inscrito, coalesce(pp.dia_programa, ?) as dia_programa, pp.fecha_inicio, coalesce(pp.timezone, ?) as timezone, pp.celula_id, pp.mentor_id, u.rol, u.estado, pp.programa_activado_en, coalesce(pp.dias_ajuste_programa, ?) as dias_ajuste_programa, coalesce(pp.formacion, ?) as formacion, coalesce(pp.duracion_dias, ?) as duracion_dias from renaser.usuarios u left joi…
  ```

### POST `/api/v1/carreras`

Controlador: `CarreraController#registrar` · sentencias mín/mediana/máx: 3/9/24 · IT: CarrerasIT

- **4 veces** en una petición (`CarrerasIT`):

  ```sql
  select (pp.usuario_id is not null) as inscrito, coalesce(pp.dia_programa, ?) as dia_programa, pp.fecha_inicio, coalesce(pp.timezone, ?) as timezone, pp.celula_id, pp.mentor_id, u.rol, u.estado, pp.programa_activado_en, coalesce(pp.dias_ajuste_programa, ?) as dias_ajuste_programa, coalesce(pp.formacion, ?) as formacion, coalesce(pp.duracion_dias, ?) as duracion_dias from renaser.usuarios u left joi…
  ```

### GET `/api/v1/chat/conversations/{id}/miembros/{usuarioId}/foto`

Controlador: `FotosDelChatController#fotoDeIntegrante` · sentencias mín/mediana/máx: 16/19/21 · IT: FotosDelChatIT, ParticipantesDelChatIT

- **4 veces** en una petición (`FotosDelChatIT`):

  ```sql
  select uje1_0.id,uje1_0.avatar_url,uje1_0.baja_solicitada_en,uje1_0.bio,uje1_0.departamento,uje1_0.email,uje1_0.es_cuenta_de_prueba,uje1_0.estado,uje1_0.nombre_completo,(select rp.nombre from renaser.roles_personalizados rp where rp.id = uje1_0.rol_personalizado_id and rp.activo and rp.rol_base = uje1_0.rol),uje1_0.rol,uje1_0.rol_personalizado_id,uje1_0.ultima_actividad_en from renaser.usuarios uj…
  ```
- **3 veces** en una petición (`FotosDelChatIT`):

  ```sql
  select tipos_de_comunidad from renaser.formaciones where codigo = ?
  ```
- **3 veces** en una petición (`FotosDelChatIT`):

  ```sql
  select cje1_0.id,cje1_0.celula_id,cje1_0.clave_directa,cje1_0.creado_en,cje1_0.formacion,cje1_0.nombre,cje1_0.tipo from renaser.conversaciones cje1_0 where cje1_0.id=?
  ```

### POST `/api/v1/habit-tracks/{id}/auto-measurement`

Controlador: `MedicionAutomaticaController#registrar` · sentencias mín/mediana/máx: 6/13.5/21 · IT: CarrerasIT

- Crece entre llamadas: de 6 a 21 sentencias (la más cara con 16 distintas, en `CarrerasIT`).
- **4 veces** en una petición (`CarrerasIT`):

  ```sql
  select (pp.usuario_id is not null) as inscrito, coalesce(pp.dia_programa, ?) as dia_programa, pp.fecha_inicio, coalesce(pp.timezone, ?) as timezone, pp.celula_id, pp.mentor_id, u.rol, u.estado, pp.programa_activado_en, coalesce(pp.dias_ajuste_programa, ?) as dias_ajuste_programa, coalesce(pp.formacion, ?) as formacion, coalesce(pp.duracion_dias, ?) as duracion_dias from renaser.usuarios u left joi…
  ```

### GET `/api/v1/ranking/groups`

Controlador: `RankingDeGruposController#ranking` · sentencias mín/mediana/máx: 13/13/13 · IT: CuentaSuspendidaConSesionVivaIT

- **4 veces** en una petición (`CuentaSuspendidaConSesionVivaIT`):

  ```sql
  select pmje1_0.cohorte_id,pmje1_0.actualizado_en,pmje1_0.cadencia_rotacion,pmje1_0.capacidad_celula,pmje1_0.celula_recepcion_id,pmje1_0.creado_en,pmje1_0.dia_traslado,pmje1_0.dias_sin_actividad_alerta,pmje1_0.version,pmje1_0.zona_horaria from renaser.politicas_mentoria pmje1_0 where pmje1_0.cohorte_id=?
  ```
- **3 veces** en una petición (`CuentaSuspendidaConSesionVivaIT`):

  ```sql
  select acje1_0.id,acje1_0.actor_id,acje1_0.celula_id,acje1_0.clave_operacion,acje1_0.creado_en,acje1_0.fin,acje1_0.funcion,acje1_0.inicio,acje1_0.motivo,acje1_0.usuario_id from renaser.asignaciones_celula acje1_0 where acje1_0.celula_id=? order by acje1_0.inicio desc
  ```

### GET `/api/v1/chat/conversations/{id}/foto`

Controlador: `FotosDelChatController#fotoDeLaConversacion` · sentencias mín/mediana/máx: 11/11/12 · IT: FotoDelGrupoIT, FotosDelChatIT, IdentidadPorFormacionIT, PortadaDeBienvenidaIT

- **4 veces** en una petición (`FotosDelChatIT`):

  ```sql
  select uje1_0.id,uje1_0.avatar_url,uje1_0.baja_solicitada_en,uje1_0.bio,uje1_0.departamento,uje1_0.email,uje1_0.es_cuenta_de_prueba,uje1_0.estado,uje1_0.nombre_completo,(select rp.nombre from renaser.roles_personalizados rp where rp.id = uje1_0.rol_personalizado_id and rp.activo and rp.rol_base = uje1_0.rol),uje1_0.rol,uje1_0.rol_personalizado_id,uje1_0.ultima_actividad_en from renaser.usuarios uj…
  ```

### GET `/api/v1/admin/formaciones/{codigo}/imagen`

Controlador: `ImagenDeLaFormacionAdminController#ver` · sentencias mín/mediana/máx: 4/6/7 · IT: IdentidadPorFormacionIT

- **4 veces** en una petición (`IdentidadPorFormacionIT`):

  ```sql
  select formacion, pieza, texto, portada_ruta, cambiado_por, cambiado_en from renaser.cambios_bienvenida where formacion = ? and pieza = ? order by id desc limit ?
  ```
- **3 veces** en una petición (`IdentidadPorFormacionIT`):

  ```sql
  select uje1_0.id,uje1_0.avatar_url,uje1_0.baja_solicitada_en,uje1_0.bio,uje1_0.departamento,uje1_0.email,uje1_0.es_cuenta_de_prueba,uje1_0.estado,uje1_0.nombre_completo,(select rp.nombre from renaser.roles_personalizados rp where rp.id = uje1_0.rol_personalizado_id and rp.activo and rp.rol_base = uje1_0.rol),uje1_0.rol,uje1_0.rol_personalizado_id,uje1_0.ultima_actividad_en from renaser.usuarios uj…
  ```

### POST `/api/v1/account-requests/{id}/approve`

Controlador: `AccountRequestController#approve` · sentencias mín/mediana/máx: 15/15/34 · IT: AceptarConFormacionIT, AprobarConRolIT, SoporteTiNoSeAsignaIT

- Crece entre llamadas: de 15 a 34 sentencias (la más cara con 26 distintas, en `AceptarConFormacionIT`).
- **3 veces** en una petición (`AceptarConFormacionIT`):

  ```sql
  select uje1_0.id,uje1_0.avatar_url,uje1_0.baja_solicitada_en,uje1_0.bio,uje1_0.departamento,uje1_0.email,uje1_0.es_cuenta_de_prueba,uje1_0.estado,uje1_0.nombre_completo,(select rp.nombre from renaser.roles_personalizados rp where rp.id = uje1_0.rol_personalizado_id and rp.activo and rp.rol_base = uje1_0.rol),uje1_0.rol,uje1_0.rol_personalizado_id,uje1_0.ultima_actividad_en from renaser.usuarios uj…
  ```
- **3 veces** en una petición (`AceptarConFormacionIT`):

  ```sql
  insert into renaser.cuotas_de_pago (creada_en,estado,estado_cambiado_en,estado_cambiado_por,monto,usuario_id,vence_el,id) values (?…)
  ```
- **3 veces** en una petición (`AceptarConFormacionIT`):

  ```sql
  select cdpje1_0.id,cdpje1_0.creada_en,cdpje1_0.estado,cdpje1_0.estado_cambiado_en,cdpje1_0.estado_cambiado_por,cdpje1_0.monto,cdpje1_0.usuario_id,cdpje1_0.vence_el from renaser.cuotas_de_pago cdpje1_0 where cdpje1_0.id=?
  ```

### GET `/api/v1/mentor/groups/{groupId}/learners/{userId}/radar`

Controlador: `CodigoRenaserDelAlumnoController#codigoRenaser` · sentencias mín/mediana/máx: 29/29/29 · IT: CodigoRenaserEnFichasIT, CuentaSuspendidaConSesionVivaIT

- **3 veces** en una petición (`CodigoRenaserEnFichasIT`):

  ```sql
  select (pp.usuario_id is not null) as inscrito, coalesce(pp.dia_programa, ?) as dia_programa, pp.fecha_inicio, coalesce(pp.timezone, ?) as timezone, pp.celula_id, pp.mentor_id, u.rol, u.estado, pp.programa_activado_en, coalesce(pp.dias_ajuste_programa, ?) as dias_ajuste_programa, coalesce(pp.formacion, ?) as formacion, coalesce(pp.duracion_dias, ?) as duracion_dias from renaser.usuarios u left joi…
  ```

### GET `/api/v1/chat/conversations/{id}/participants`

Controlador: `ParticipantesDelChatController#listar` · sentencias mín/mediana/máx: 11/17/19 · IT: AdminVeTodosLosGruposIT, ParticipantesDelChatIT

- **3 veces** en una petición (`AdminVeTodosLosGruposIT`):

  ```sql
  select uje1_0.id,uje1_0.avatar_url,uje1_0.baja_solicitada_en,uje1_0.bio,uje1_0.departamento,uje1_0.email,uje1_0.es_cuenta_de_prueba,uje1_0.estado,uje1_0.nombre_completo,(select rp.nombre from renaser.roles_personalizados rp where rp.id = uje1_0.rol_personalizado_id and rp.activo and rp.rol_base = uje1_0.rol),uje1_0.rol,uje1_0.rol_personalizado_id,uje1_0.ultima_actividad_en from renaser.usuarios uj…
  ```
- **3 veces** en una petición (`AdminVeTodosLosGruposIT`):

  ```sql
  select cje1_0.id,cje1_0.actualizado_en,cje1_0.capacidad_maxima,cje1_0.cohorte_id,cje1_0.creado_en,cje1_0.formacion,cje1_0.mentor_id,cje1_0.nombre,cje1_0.periodo_fin,cje1_0.periodo_inicio,cje1_0.proxima_sesion_en,cje1_0.tipo,cje1_0.url_videollamada from renaser.celulas cje1_0 where cje1_0.id=?
  ```
- **3 veces** en una petición (`AdminVeTodosLosGruposIT`):

  ```sql
  select acje1_0.id,acje1_0.actor_id,acje1_0.celula_id,acje1_0.clave_operacion,acje1_0.creado_en,acje1_0.fin,acje1_0.funcion,acje1_0.inicio,acje1_0.motivo,acje1_0.usuario_id from renaser.asignaciones_celula acje1_0 where acje1_0.celula_id=? order by acje1_0.inicio desc
  ```

### PATCH `/api/v1/users/{id}/role`

Controlador: `UserController#updateRole` · sentencias mín/mediana/máx: 8/16/16 · IT: AprobarConRolIT, AsignarRolPersonalizadoIT, AvisoDeRolConPersonasIT, RolPersonalizadoDePuntaAPuntaIT

- **3 veces** en una petición (`AvisoDeRolConPersonasIT`):

  ```sql
  select uje1_0.id,uje1_0.avatar_url,uje1_0.baja_solicitada_en,uje1_0.bio,uje1_0.departamento,uje1_0.email,uje1_0.es_cuenta_de_prueba,uje1_0.estado,uje1_0.nombre_completo,(select rp.nombre from renaser.roles_personalizados rp where rp.id = uje1_0.rol_personalizado_id and rp.activo and rp.rol_base = uje1_0.rol),uje1_0.rol,uje1_0.rol_personalizado_id,uje1_0.ultima_actividad_en from renaser.usuarios uj…
  ```

### GET `/api/v1/chat/conversations/{conversationId}/messages`

Controlador: `MensajeController#listar` · sentencias mín/mediana/máx: 9/14/16 · IT: AdminVeTodosLosGruposIT, ApagarUnaFuncionalidadIT, ChatDeGrupoTerminadoIT, LecturaEnVivoIT

- **3 veces** en una petición (`ApagarUnaFuncionalidadIT`):

  ```sql
  select uje1_0.id,uje1_0.avatar_url,uje1_0.baja_solicitada_en,uje1_0.bio,uje1_0.departamento,uje1_0.email,uje1_0.es_cuenta_de_prueba,uje1_0.estado,uje1_0.nombre_completo,(select rp.nombre from renaser.roles_personalizados rp where rp.id = uje1_0.rol_personalizado_id and rp.activo and rp.rol_base = uje1_0.rol),uje1_0.rol,uje1_0.rol_personalizado_id,uje1_0.ultima_actividad_en from renaser.usuarios uj…
  ```
- **3 veces** en una petición (`ResponderMensajesIT`):

  ```sql
  select uje1_0.id,uje1_0.avatar_url,uje1_0.baja_solicitada_en,uje1_0.bio,uje1_0.departamento,uje1_0.email,uje1_0.es_cuenta_de_prueba,uje1_0.estado,uje1_0.nombre_completo,(select rp.nombre from renaser.roles_personalizados rp where rp.id = uje1_0.rol_personalizado_id and rp.activo and rp.rol_base = uje1_0.rol),uje1_0.rol,uje1_0.rol_personalizado_id,uje1_0.ultima_actividad_en from renaser.usuarios uj…
  ```

### PUT `/api/v1/soporte-ti/funcionalidades/{clave}`

Controlador: `FuncionalidadesSoporteTiController#cambiar` · sentencias mín/mediana/máx: 14/15/15 · IT: ApagarUnaFuncionalidadIT, CodigoRenaserEnFichasIT, ConsolaSoporteTiIT, PropagacionEntreInstanciasIT

- **3 veces** en una petición (`PropagacionEntreInstanciasIT`):

  ```sql
  select e.clave, e.prendida_global, e.aviso, e.version, e.actualizado_por, e.actualizado_en, r.rol::text as rol from renaser.funcionalidades_estado e left join renaser.funcionalidades_estado_rol r on r.clave = e.clave and not r.prendida order by e.clave
  ```

### PUT `/api/v1/soporte-ti/funcionalidades/{clave}/despliegue/probadores/{usuarioId}`

Controlador: `DespliegueSoporteTiController#sumarProbadora` · sentencias mín/mediana/máx: 14/14/14 · IT: DespliegueProgresivoIT, MetricasDeDespliegueIT

- **3 veces** en una petición (`DespliegueProgresivoIT`):

  ```sql
  select uje1_0.id,uje1_0.avatar_url,uje1_0.baja_solicitada_en,uje1_0.bio,uje1_0.departamento,uje1_0.email,uje1_0.es_cuenta_de_prueba,uje1_0.estado,uje1_0.nombre_completo,(select rp.nombre from renaser.roles_personalizados rp where rp.id = uje1_0.rol_personalizado_id and rp.activo and rp.rol_base = uje1_0.rol),uje1_0.rol,uje1_0.rol_personalizado_id,uje1_0.ultima_actividad_en from renaser.usuarios uj…
  ```

### PUT `/api/v1/calendar/events/{id}/rsvp`

Controlador: `EventoController#rsvp` · sentencias mín/mediana/máx: 10/13/14 · IT: AsistenciaAEventosIT

- **3 veces** en una petición (`AsistenciaAEventosIT`):

  ```sql
  select ceje1_0.evento_id,ceje1_0.inicio_ocurrencia,ceje1_0.usuario_id,ceje1_0.actualizado_en,ceje1_0.creado_en,ceje1_0.estado from renaser.confirmaciones_evento ceje1_0 where (ceje1_0.evento_id,ceje1_0.inicio_ocurrencia,ceje1_0.usuario_id) in ((?…))
  ```

### POST `/api/v1/chat/conversations/{id}/read`

Controlador: `ConversacionController#marcarLeido` · sentencias mín/mediana/máx: 7/12/14 · IT: AdminVeTodosLosGruposIT, LecturaEnVivoIT

- **3 veces** en una petición (`AdminVeTodosLosGruposIT`):

  ```sql
  select uje1_0.id,uje1_0.avatar_url,uje1_0.baja_solicitada_en,uje1_0.bio,uje1_0.departamento,uje1_0.email,uje1_0.es_cuenta_de_prueba,uje1_0.estado,uje1_0.nombre_completo,(select rp.nombre from renaser.roles_personalizados rp where rp.id = uje1_0.rol_personalizado_id and rp.activo and rp.rol_base = uje1_0.rol),uje1_0.rol,uje1_0.rol_personalizado_id,uje1_0.ultima_actividad_en from renaser.usuarios uj…
  ```

### PUT `/api/v1/admin/codigo-renaser-en-fichas`

Controlador: `CodigoRenaserEnFichasController#cambiar` · sentencias mín/mediana/máx: 3/11/14 · IT: CodigoRenaserEnFichasIT

- **3 veces** en una petición (`CodigoRenaserEnFichasIT`):

  ```sql
  insert into renaser.funcionalidades_estado_rol (clave, rol, prendida) values (?, cast(? as renaser.rol_usuario), false)
  ```

### GET `/api/v1/me/cells`

Controlador: `MisCelulasController#misCelulas` · sentencias mín/mediana/máx: 5/5/14 · IT: ApagarUnaFuncionalidadIT, DespliegueProgresivoIT, FotosDelChatIT, MetricasDeDespliegueIT

- **3 veces** en una petición (`ApagarUnaFuncionalidadIT`):

  ```sql
  select uje1_0.id,uje1_0.avatar_url,uje1_0.baja_solicitada_en,uje1_0.bio,uje1_0.departamento,uje1_0.email,uje1_0.es_cuenta_de_prueba,uje1_0.estado,uje1_0.nombre_completo,(select rp.nombre from renaser.roles_personalizados rp where rp.id = uje1_0.rol_personalizado_id and rp.activo and rp.rol_base = uje1_0.rol),uje1_0.rol,uje1_0.rol_personalizado_id,uje1_0.ultima_actividad_en from renaser.usuarios uj…
  ```

### GET `/api/v1/chat/support-conversations`

Controlador: `ConversacionSoporteController#listarSoportes` · sentencias mín/mediana/máx: 3/11/13 · IT: SoportesPaginadosIT

- **3 veces** en una petición (`SoportesPaginadosIT`):

  ```sql
  select tipos_de_comunidad from renaser.formaciones where codigo = ?
  ```

### GET `/api/v1/leadership/mentors`

Controlador: `LeadershipMentorsController#padron` · sentencias mín/mediana/máx: 11/11/11 · IT: VerComoDePuntaAPuntaIT

- **3 veces** en una petición (`VerComoDePuntaAPuntaIT`):

  ```sql
  select formacion, activa from renaser.formaciones_personal where usuario_id = ? order by formacion
  ```
- **3 veces** en una petición (`VerComoDePuntaAPuntaIT`):

  ```sql
  select u.rol::text as rol, pp.formacion, coalesce(pp.duracion_dias, ?) as duracion_dias, (pp.programa_activado_en is not null) as activado from renaser.usuarios u left join renaser.participantes_programa pp on pp.usuario_id = u.id where u.id = ?
  ```

### GET `/api/v1/me/cells/{cellId}/members`

Controlador: `MisCelulasController#integrantes` · sentencias mín/mediana/máx: 11/11/11 · IT: FotosDelChatIT

- **3 veces** en una petición (`FotosDelChatIT`):

  ```sql
  select uje1_0.id,uje1_0.avatar_url,uje1_0.baja_solicitada_en,uje1_0.bio,uje1_0.departamento,uje1_0.email,uje1_0.es_cuenta_de_prueba,uje1_0.estado,uje1_0.nombre_completo,(select rp.nombre from renaser.roles_personalizados rp where rp.id = uje1_0.rol_personalizado_id and rp.activo and rp.rol_base = uje1_0.rol),uje1_0.rol,uje1_0.rol_personalizado_id,uje1_0.ultima_actividad_en from renaser.usuarios uj…
  ```

### DELETE `/api/v1/soporte-ti/funcionalidades/{clave}/despliegue/probadores/{usuarioId}`

Controlador: `DespliegueSoporteTiController#quitarProbadora` · sentencias mín/mediana/máx: 10/10/10 · IT: DespliegueProgresivoIT

- **3 veces** en una petición (`DespliegueProgresivoIT`):

  ```sql
  select uje1_0.id,uje1_0.avatar_url,uje1_0.baja_solicitada_en,uje1_0.bio,uje1_0.departamento,uje1_0.email,uje1_0.es_cuenta_de_prueba,uje1_0.estado,uje1_0.nombre_completo,(select rp.nombre from renaser.roles_personalizados rp where rp.id = uje1_0.rol_personalizado_id and rp.activo and rp.rol_base = uje1_0.rol),uje1_0.rol,uje1_0.rol_personalizado_id,uje1_0.ultima_actividad_en from renaser.usuarios uj…
  ```

### GET `/api/v1/evidence/{id}`

Controlador: `EvidenciaController#porId` · sentencias mín/mediana/máx: 2/4/10 · IT: EvidenciaDelAcompananteIT, FotosDeEvidenciaIT

- **3 veces** en una petición (`EvidenciaDelAcompananteIT`):

  ```sql
  select uje1_0.id,uje1_0.avatar_url,uje1_0.baja_solicitada_en,uje1_0.bio,uje1_0.departamento,uje1_0.email,uje1_0.es_cuenta_de_prueba,uje1_0.estado,uje1_0.nombre_completo,(select rp.nombre from renaser.roles_personalizados rp where rp.id = uje1_0.rol_personalizado_id and rp.activo and rp.rol_base = uje1_0.rol),uje1_0.rol,uje1_0.rol_personalizado_id,uje1_0.ultima_actividad_en from renaser.usuarios uj…
  ```

### POST `/api/v1/users/invite`

Controlador: `UserController#invite` · sentencias mín/mediana/máx: 9/9/9 · IT: AltaYEstadoDeCuentasIT, SoporteTiNoSeAsignaIT

- **3 veces** en una petición (`AltaYEstadoDeCuentasIT`):

  ```sql
  select uje1_0.id,uje1_0.avatar_url,uje1_0.baja_solicitada_en,uje1_0.bio,uje1_0.departamento,uje1_0.email,uje1_0.es_cuenta_de_prueba,uje1_0.estado,uje1_0.nombre_completo,(select rp.nombre from renaser.roles_personalizados rp where rp.id = uje1_0.rol_personalizado_id and rp.activo and rp.rol_base = uje1_0.rol),uje1_0.rol,uje1_0.rol_personalizado_id,uje1_0.ultima_actividad_en from renaser.usuarios uj…
  ```

### POST `/api/v1/admin/pagos/personas/{personaId}/cuotas`

Controlador: `PagosAdminController#agregar` · sentencias mín/mediana/máx: 8/8/8 · IT: AceptarConFormacionIT

- **3 veces** en una petición (`AceptarConFormacionIT`):

  ```sql
  select uje1_0.id,uje1_0.avatar_url,uje1_0.baja_solicitada_en,uje1_0.bio,uje1_0.departamento,uje1_0.email,uje1_0.es_cuenta_de_prueba,uje1_0.estado,uje1_0.nombre_completo,(select rp.nombre from renaser.roles_personalizados rp where rp.id = uje1_0.rol_personalizado_id and rp.activo and rp.rol_base = uje1_0.rol),uje1_0.rol,uje1_0.rol_personalizado_id,uje1_0.ultima_actividad_en from renaser.usuarios uj…
  ```

### POST `/api/v1/admin/trainees/{id}/duracion`

Controlador: `FormacionesAdminController#cambiarLaDuracion` · sentencias mín/mediana/máx: 8/8/8 · IT: AceptarConFormacionIT

- **3 veces** en una petición (`AceptarConFormacionIT`):

  ```sql
  select uje1_0.id,uje1_0.avatar_url,uje1_0.baja_solicitada_en,uje1_0.bio,uje1_0.departamento,uje1_0.email,uje1_0.es_cuenta_de_prueba,uje1_0.estado,uje1_0.nombre_completo,(select rp.nombre from renaser.roles_personalizados rp where rp.id = uje1_0.rol_personalizado_id and rp.activo and rp.rol_base = uje1_0.rol),uje1_0.rol,uje1_0.rol_personalizado_id,uje1_0.ultima_actividad_en from renaser.usuarios uj…
  ```

### GET `/api/v1/mentor/me/evaluation`

Controlador: `EvaluacionPropiaController#evaluacion` · sentencias mín/mediana/máx: 8/8/8 · IT: CuentaSuspendidaConSesionVivaIT

- **3 veces** en una petición (`CuentaSuspendidaConSesionVivaIT`):

  ```sql
  select acje1_0.id,acje1_0.actor_id,acje1_0.celula_id,acje1_0.clave_operacion,acje1_0.creado_en,acje1_0.fin,acje1_0.funcion,acje1_0.inicio,acje1_0.motivo,acje1_0.usuario_id from renaser.asignaciones_celula acje1_0 where acje1_0.usuario_id=? order by acje1_0.inicio desc
  ```

### PUT `/api/v1/admin/bienvenida/textos/{clave}`

Controlador: `BienvenidaAdminController#cambiarTexto` · sentencias mín/mediana/máx: 7/7.5/8 · IT: BienvenidaEditableIT, IdentidadPorFormacionIT

- **3 veces** en una petición (`IdentidadPorFormacionIT`):

  ```sql
  select formacion, pieza, texto, portada_ruta, cambiado_por, cambiado_en from renaser.cambios_bienvenida where formacion = ? and pieza = ? order by id desc limit ?
  ```

### DELETE `/api/v1/admin/bienvenida/textos/{clave}`

Controlador: `BienvenidaAdminController#volverAlTextoOriginal` · sentencias mín/mediana/máx: 7/7.5/8 · IT: BienvenidaEditableIT, IdentidadPorFormacionIT

- **3 veces** en una petición (`IdentidadPorFormacionIT`):

  ```sql
  select formacion, pieza, texto, portada_ruta, cambiado_por, cambiado_en from renaser.cambios_bienvenida where formacion = ? and pieza = ? order by id desc limit ?
  ```

### DELETE `/api/v1/account-requests/{id}`

Controlador: `AccountRequestController#eliminar` · sentencias mín/mediana/máx: 6/7/8 · IT: AltaYEstadoDeCuentasIT

- **3 veces** en una petición (`AltaYEstadoDeCuentasIT`):

  ```sql
  select uje1_0.id,uje1_0.avatar_url,uje1_0.baja_solicitada_en,uje1_0.bio,uje1_0.departamento,uje1_0.email,uje1_0.es_cuenta_de_prueba,uje1_0.estado,uje1_0.nombre_completo,(select rp.nombre from renaser.roles_personalizados rp where rp.id = uje1_0.rol_personalizado_id and rp.activo and rp.rol_base = uje1_0.rol),uje1_0.rol,uje1_0.rol_personalizado_id,uje1_0.ultima_actividad_en from renaser.usuarios uj…
  ```

### GET `/api/v1/account-requests/acceptance-options`

Controlador: `AccountRequestController#opcionesDeAceptacion` · sentencias mín/mediana/máx: 5/5.5/6 · IT: AceptarConFormacionIT

- **3 veces** en una petición (`AceptarConFormacionIT`):

  ```sql
  select id, formacion, estado, numero, titulo, introduccion, clausulas, texto_casilla, nota, pide_nueva_aceptacion, base_numero, publicada_en, publicada_por, actualizada_en from renaser.terminos_versiones where formacion = ? and estado = ? order by numero desc limit ?
  ```

### GET `/api/v1/admin/pagos/personas/{personaId}`

Controlador: `PagosAdminController#ver` · sentencias mín/mediana/máx: 5/5/5 · IT: AceptarConFormacionIT

- **3 veces** en una petición (`AceptarConFormacionIT`):

  ```sql
  select uje1_0.id,uje1_0.avatar_url,uje1_0.baja_solicitada_en,uje1_0.bio,uje1_0.departamento,uje1_0.email,uje1_0.es_cuenta_de_prueba,uje1_0.estado,uje1_0.nombre_completo,(select rp.nombre from renaser.roles_personalizados rp where rp.id = uje1_0.rol_personalizado_id and rp.activo and rp.rol_base = uje1_0.rol),uje1_0.rol,uje1_0.rol_personalizado_id,uje1_0.ultima_actividad_en from renaser.usuarios uj…
  ```

### PATCH `/api/v1/admin/staff/{id}/status`

Controlador: `StaffAdminController#updateStatus` · sentencias mín/mediana/máx: 5/5/5 · IT: AltaYEstadoDeCuentasIT, SoporteTiNoSeAsignaIT

- **3 veces** en una petición (`SoporteTiNoSeAsignaIT`):

  ```sql
  select uje1_0.id,uje1_0.avatar_url,uje1_0.baja_solicitada_en,uje1_0.bio,uje1_0.departamento,uje1_0.email,uje1_0.es_cuenta_de_prueba,uje1_0.estado,uje1_0.nombre_completo,(select rp.nombre from renaser.roles_personalizados rp where rp.id = uje1_0.rol_personalizado_id and rp.activo and rp.rol_base = uje1_0.rol),uje1_0.rol,uje1_0.rol_personalizado_id,uje1_0.ultima_actividad_en from renaser.usuarios uj…
  ```

### POST `/api/v1/soporte-ti/desbloqueo`

Controlador: `ConsolaSoporteTiController#desbloquear` · sentencias mín/mediana/máx: 5/5/5 · IT: ApagarUnaFuncionalidadIT, AvisoDeRolConPersonasIT, CodigoRenaserEnFichasIT, ConsolaSoporteTiIT

- **3 veces** en una petición (`ListasAcotadasIT`):

  ```sql
  select uje1_0.id,uje1_0.avatar_url,uje1_0.baja_solicitada_en,uje1_0.bio,uje1_0.departamento,uje1_0.email,uje1_0.es_cuenta_de_prueba,uje1_0.estado,uje1_0.nombre_completo,(select rp.nombre from renaser.roles_personalizados rp where rp.id = uje1_0.rol_personalizado_id and rp.activo and rp.rol_base = uje1_0.rol),uje1_0.rol,uje1_0.rol_personalizado_id,uje1_0.ultima_actividad_en from renaser.usuarios uj…
  ```

### PUT `/api/v1/admin/staff/{id}`

Controlador: `StaffAdminController#updateProfile` · sentencias mín/mediana/máx: 4/4/4 · IT: SoporteTiNoSeAsignaIT, VerComoDePuntaAPuntaIT

- **3 veces** en una petición (`SoporteTiNoSeAsignaIT`):

  ```sql
  select uje1_0.id,uje1_0.avatar_url,uje1_0.baja_solicitada_en,uje1_0.bio,uje1_0.departamento,uje1_0.email,uje1_0.es_cuenta_de_prueba,uje1_0.estado,uje1_0.nombre_completo,(select rp.nombre from renaser.roles_personalizados rp where rp.id = uje1_0.rol_personalizado_id and rp.activo and rp.rol_base = uje1_0.rol),uje1_0.rol,uje1_0.rol_personalizado_id,uje1_0.ultima_actividad_en from renaser.usuarios uj…
  ```

### GET `/api/v1/admin/codigo-renaser-en-fichas`

Controlador: `CodigoRenaserEnFichasController#ver` · sentencias mín/mediana/máx: 3/3.5/4 · IT: CodigoRenaserEnFichasIT

- **3 veces** en una petición (`CodigoRenaserEnFichasIT`):

  ```sql
  select uje1_0.id,uje1_0.avatar_url,uje1_0.baja_solicitada_en,uje1_0.bio,uje1_0.departamento,uje1_0.email,uje1_0.es_cuenta_de_prueba,uje1_0.estado,uje1_0.nombre_completo,(select rp.nombre from renaser.roles_personalizados rp where rp.id = uje1_0.rol_personalizado_id and rp.activo and rp.rol_base = uje1_0.rol),uje1_0.rol,uje1_0.rol_personalizado_id,uje1_0.ultima_actividad_en from renaser.usuarios uj…
  ```

### POST `/api/v1/admin/users/{id}/account-deletion`

Controlador: `EliminacionDeCuentasAdminController#eliminar` · sentencias mín/mediana/máx: 3/3/3 · IT: SoporteTiNoSeAsignaIT

- **3 veces** en una petición (`SoporteTiNoSeAsignaIT`):

  ```sql
  select uje1_0.id,uje1_0.avatar_url,uje1_0.baja_solicitada_en,uje1_0.bio,uje1_0.departamento,uje1_0.email,uje1_0.es_cuenta_de_prueba,uje1_0.estado,uje1_0.nombre_completo,(select rp.nombre from renaser.roles_personalizados rp where rp.id = uje1_0.rol_personalizado_id and rp.activo and rp.rol_base = uje1_0.rol),uje1_0.rol,uje1_0.rol_personalizado_id,uje1_0.ultima_actividad_en from renaser.usuarios uj…
  ```

## Tabla completa por endpoint

Ordenada de más a menos sentencias (máximo, luego mediana). «Rech.» = peticiones cortadas antes del controlador.

| Método | Patrón | Llam. | Rech. | Estados | Mín | Med. | Máx | S/I/U/D prom. | Asínc. | ms med. | N+1 | Tablas |
|---|---|---|---|---|---|---|---|---|---|---|---|---|
| PUT | `/api/v1/soporte-ti/roles/{id}` | 14 | 0 | 200×4 403×7 409×2 423×1 | 23 | 23 | 67 | 16/14/3/1 | 0 | 56 | sí | event_publication, cambios_auditados, roles_personalizados, roles_personalizados_funcionalidades, usuarios |
| POST | `/api/v1/soporte-ti/roles` | 40 | 0 | 201×26 400×5 403×7 423×2 | 15 | 15 | 60 | 10/8.3/2/0 | 0 | 51 | sí | event_publication, cambios_auditados, roles_personalizados, roles_personalizados_funcionalidades, usuarios |
| POST | `/api/v1/soporte-ti/ver-como` | 22 | 1 | 200×10 400×2 403×8 404×1 423×1 | 6 | 25 | 49 | 15.7/4.9/1.9/0 | 0 | 66 | sí | event_publication, asignaciones_celula, cambios_auditados, celulas, cohortes, estado_onboarding, formaciones_personal, participantes_programa … |
| GET | `/api/v1/chat/conversations` | 13 | 0 | 200×13 | 15 | 27 | 41 | 26.2/1.4/0/0 | 0 | 69 | sí | asignaciones_celula, bloqueos_de_personas, cambios_bienvenida, celulas, conversaciones, denunciantes_de_caso, denuncias, formaciones … |
| GET | `/api/v1/leadership/groups/{groupId}/people/{personId}/radar` | 4 | 0 | 200×3 404×1 | 37 | 37 | 37 | 37/0/0/0 | 0 | 127 | sí | asignaciones_celula, audiencias_habito, cambios_horario_pendientes, celulas, desbloqueos_habito, formaciones_personal, habitos, historial_rol_participante … |
| GET | `/api/v1/leadership/people/{personId}/radar` | 7 | 0 | 200×5 404×2 | 33 | 33 | 34 | 33.2/0/0/0 | 0 | 100 | sí | asignaciones_celula, audiencias_habito, cambios_horario_pendientes, celulas, desbloqueos_habito, formaciones_personal, habitos, historial_rol_participante … |
| POST | `/api/v1/account-requests/{id}/approve` | 43 | 0 | 204×24 400×11 403×3 404×1 409×4 | 15 | 15 | 34 | 11.8/3.8/2.8/0.4 | 0 | 144 | sí | event_publication, of, cuotas_de_pago, estado_onboarding, formaciones, formaciones_personal, participantes_programa, perfiles_mentor … |
| GET | `/api/v1/mentor/groups/{groupId}/learners/{userId}/radar` | 11 | 0 | 200×5 403×1 404×5 | 29 | 29 | 29 | 29/0/0/0 | 0 | 78 | sí | asignaciones_celula, audiencias_habito, cambios_horario_pendientes, celulas, desbloqueos_habito, formaciones_personal, habitos, historial_rol_participante … |
| GET | `/api/v1/radar/history` | 1 | 0 | 200×1 | 24 | 24 | 24 | 24/0/0/0 | 0 | 76 | sí | audiencias_habito, cambios_horario_pendientes, desbloqueos_habito, habitos, historial_rol_participante, horario_semanal_habito, horarios_habito, horarios_habito_por_fecha … |
| PUT | `/api/v1/calendar/events/{id}/attendance/{userId}` | 22 | 0 | 200×14 400×2 403×3 409×3 | 15 | 23 | 24 | 19.3/0.6/0/0.1 | 0 | 91.5 |  | asignaciones_celula, asistencias_evento, celulas, confirmaciones_evento, dias_semana_recurrencia, eventos, excepciones_evento, formaciones_personal … |
| POST | `/api/v1/carreras` | 24 | 0 | 200×5 201×14 400×2 403×1 409×1 503×1 | 3 | 9 | 24 | 9.7/2.2/1.7/0 | 0 | 22516 | sí | event_publication, of, ajustes_puntos_liga, cambios_horario_pendientes, carreras, habitos, horario_semanal_habito, horarios_habito … |
| POST | `/api/v1/calendar/events/{id}/attendance/close` | 6 | 0 | 200×3 403×3 | 23 | 23 | 23 | 22.3/0.7/0/0 | 0 | 104 |  | asignaciones_celula, asistencias_evento, celulas, confirmaciones_evento, dias_semana_recurrencia, eventos, excepciones_evento, formaciones_personal … |
| POST | `/api/v1/calendar/events/{id}/attendance/reopen` | 4 | 0 | 200×1 403×3 | 22 | 22 | 22 | 21/0/0/1 | 0 | 107 |  | asignaciones_celula, asistencias_evento, celulas, confirmaciones_evento, dias_semana_recurrencia, eventos, excepciones_evento, formaciones_personal … |
| GET | `/api/v1/calendar/events/{id}/attendance` | 11 | 0 | 200×6 400×1 403×3 404×1 | 21 | 21 | 22 | 21.3/0/0/0 | 0 | 104 |  | asignaciones_celula, asistencias_evento, celulas, confirmaciones_evento, dias_semana_recurrencia, eventos, excepciones_evento, formaciones_personal … |
| GET | `/api/v1/calendar/events/{id}/responses` | 8 | 0 | 200×5 403×3 | 20 | 20 | 21 | 20.4/0/0/0 | 0 | 107 |  | asignaciones_celula, asistencias_evento, celulas, confirmaciones_evento, dias_semana_recurrencia, eventos, excepciones_evento, formaciones_personal … |
| GET | `/api/v1/chat/conversations/{id}/miembros/{usuarioId}/foto` | 17 | 1 | 200×10 304×1 403×3 404×3 | 16 | 19 | 21 | 19.4/0/0/0 | 0 | 92 | sí | asignaciones_celula, cambios_bienvenida, celulas, conversaciones, formaciones, formaciones_personal, participantes_conversacion, participantes_programa … |
| POST | `/api/v1/habit-tracks/{id}/auto-measurement` | 2 | 0 | 200×2 | 6 | 13.5 | 21 | 10.5/1.5/1.5/0 | 0 | 67069.5 | sí | event_publication, of, ajustes_puntos_liga, cambios_horario_pendientes, habitos, horario_semanal_habito, horarios_habito, horarios_habito_por_fecha … |
| DELETE | `/api/v1/soporte-ti/roles/{id}` | 13 | 0 | 204×3 403×7 409×1 423×1 428×1 | 19 | 19 | 19 | 13/2/3/1 | 0 | 40 |  | event_publication, cambios_auditados, roles_personalizados, roles_personalizados_funcionalidades, usuarios |
| GET | `/api/v1/chat/conversations/{id}/participants` | 30 | 1 | 200×14 403×15 404×1 | 11 | 17 | 19 | 14.9/0/0/0 | 0 | 30.5 | sí | asignaciones_celula, celulas, conversaciones, formaciones, formaciones_personal, participantes_conversacion, participantes_programa, politicas_mentoria … |
| POST | `/api/v1/soporte-ti/roles/{id}/reemplazar` | 11 | 0 | 200×2 403×7 423×1 428×1 | 18 | 18 | 18 | 13/2/3/0 | 0 | 57.5 |  | event_publication, cambios_auditados, roles_personalizados, roles_personalizados_funcionalidades, usuarios |
| PUT | `/api/v1/soporte-ti/funcionalidades/{clave}/despliegue` | 22 | 0 | 200×8 400×3 403×7 409×2 423×1 428×1 | 14 | 16 | 16 | 8.5/2.8/4/0.2 | 0 | 51.5 |  | event_publication, cambios_auditados, funcionalidades_despliegue, funcionalidades_estado, funcionalidades_estado_rol, funcionalidades_metricas_hora, funcionalidades_probadores, roles_personalizados … |
| PATCH | `/api/v1/users/{id}/role` | 18 | 0 | 204×10 400×5 403×3 | 8 | 16 | 16 | 9.9/1.8/2.8/0 | 0 | 41 | sí | event_publication, perfiles_mentor, roles_personalizados, roles_personalizados_funcionalidades, usuarios |
| GET | `/api/v1/chat/conversations/{conversationId}/messages` | 27 | 0 | 200×15 403×10 503×2 | 9 | 14 | 16 | 13.5/0/0/0 | 0 | 46 | sí | asignaciones_celula, bloqueos_de_personas, celulas, conversaciones, denunciantes_de_caso, denuncias, formaciones, formaciones_personal … |
| PUT | `/api/v1/soporte-ti/funcionalidades/{clave}` | 25 | 0 | 200×12 400×2 403×7 409×1 423×1 428×2 | 14 | 15 | 15 | 8/3.5/2.2/1 | 0 | 60.5 | sí | event_publication, cambios_auditados, funcionalidades_despliegue, funcionalidades_estado, funcionalidades_estado_rol, funcionalidades_probadores, roles_personalizados, usuarios |
| POST | `/api/v1/chat/conversations/{conversationId}/messages` | 35 | 1 | 201×23 400×3 403×8 503×1 | 10 | 14 | 15 | 10.5/2/1/0 | 0 | 54 |  | event_publication, asignaciones_celula, bloqueos_de_personas, celulas, conversaciones, formaciones, formaciones_personal, mensajes … |
| PUT | `/api/v1/soporte-ti/funcionalidades/{clave}/despliegue/probadores/{usuarioId}` | 13 | 0 | 200×3 403×7 404×1 409×1 423×1 | 14 | 14 | 14 | 9/3/2/0 | 0 | 52 | sí | event_publication, cambios_auditados, funcionalidades_despliegue, funcionalidades_metricas_hora, funcionalidades_probadores, roles_personalizados, usuarios |
| PUT | `/api/v1/calendar/events/{id}/rsvp` | 4 | 0 | 200×4 | 10 | 13 | 14 | 11/1.2/0.2/0 | 0 | 95.5 | sí | confirmaciones_evento, dias_semana_recurrencia, eventos, historial_confirmaciones_evento, niveles_membresia, participantes_programa, recurrencias_evento, reglas_recordatorio_evento … |
| POST | `/api/v1/chat/conversations/{id}/read` | 7 | 0 | 200×5 403×2 | 7 | 12 | 14 | 10/0/1/0 | 0 | 40 | sí | asignaciones_celula, celulas, conversaciones, formaciones, formaciones_personal, participantes_conversacion, participantes_programa, politicas_mentoria … |
| PUT | `/api/v1/admin/codigo-renaser-en-fichas` | 14 | 0 | 200×7 400×1 403×6 | 3 | 11 | 14 | 4.7/3/2.1/0.9 | 0 | 43 | sí | event_publication, cambios_auditados, funcionalidades_estado, funcionalidades_estado_rol, roles_personalizados, usuarios |
| GET | `/api/v1/me/cells` | 18 | 0 | 200×12 404×4 503×2 | 5 | 5 | 14 | 6.8/0/0/0 | 0 | 23.5 | sí | asignaciones_celula, celulas, cohortes, conversaciones, formaciones_personal, participantes_programa, politicas_mentoria, roles_personalizados … |
| GET | `/api/v1/mentor/groups/{groupId}/learners/{userId}/habits` | 2 | 0 | 200×1 403×1 | 13 | 13 | 13 | 13/0/0/0 | 0 | 40 |  | asignaciones_celula, audiencias_habito, cambios_horario_pendientes, celulas, desbloqueos_habito, dias_semanales_habito, formaciones_personal, habitos … |
| GET | `/api/v1/ranking/groups` | 2 | 0 | 200×1 403×1 | 13 | 13 | 13 | 13/0/0/0 | 0 | 26 | sí | asignaciones_celula, celulas, formaciones_personal, habitos, participantes_programa, politicas_mentoria, registros_habito, roles_personalizados … |
| GET | `/api/v1/chat/support-conversations` | 29 | 0 | 200×24 400×1 403×4 | 3 | 11 | 13 | 10.8/0/0/0 | 0 | 46.5 | sí | conversaciones, formaciones, mensajes, participantes_conversacion, participantes_programa, roles_personalizados, usuarios |
| GET | `/api/v1/admin/onboarding/dashboard` | 2 | 0 | 200×2 | 12 | 12 | 12 | 12/0/0/0 | 0 | 39 | sí | estado_onboarding, grabaciones_v90, roles_personalizados, usuarios |
| POST | `/api/v1/admin/ranking/snapshots` | 1 | 0 | 200×1 | 12 | 12 | 12 | 7/0/0/5 | 0 | 72 | sí | ranking_aprendices, roles_personalizados, usuarios |
| GET | `/api/v1/chat/conversations/{id}/foto` | 16 | 1 | 200×7 304×3 403×2 404×4 | 11 | 11 | 12 | 11.3/0/0/0 | 0 | 35 | sí | asignaciones_celula, cambios_bienvenida, celulas, conversaciones, formaciones, formaciones_personal, participantes_conversacion, participantes_programa … |
| POST | `/api/v1/calendar/events/{id}/meet/transcripciones/{fecha}/borrar` | 2 | 0 | 204×1 403×1 | 11 | 11 | 11 | 8/2/1/0 | 0 | 71 |  | dias_semana_recurrencia, eventos, eventos_meet, eventos_meet_transcripciones, eventos_meet_transcripciones_accesos, integracion_google_auditoria, participantes_programa, recurrencias_evento … |
| GET | `/api/v1/leadership/mentors` | 1 | 0 | 200×1 | 11 | 11 | 11 | 11/0/0/0 | 0 | 52 | sí | celulas, formaciones_personal, participantes_programa, roles_personalizados, usuarios |
| GET | `/api/v1/me/cells/{cellId}/members` | 1 | 0 | 200×1 | 11 | 11 | 11 | 11/0/0/0 | 0 | 59 | sí | asignaciones_celula, celulas, conversaciones, participantes_programa, politicas_mentoria, roles_personalizados, sobrenombres, usuarios |
| DELETE | `/api/v1/admin/formaciones/{codigo}/imagen` | 6 | 1 | 200×1 403×5 | 10 | 10 | 10 | 9/1/0/0 | 0 | 49 | sí | cambios_bienvenida, roles_personalizados, usuarios |
| GET | `/api/v1/calendar/events/{id}` | 1 | 0 | 200×1 | 10 | 10 | 10 | 10/0/0/0 | 0 | 79 |  | dias_semana_recurrencia, eventos, eventos_meet, participantes_programa, recurrencias_evento, reglas_recordatorio_evento, roles_destino_evento, roles_personalizados … |
| POST | `/api/v1/calendar/events/{id}/meet/transcripciones/{fecha}/descarga` | 5 | 0 | 200×1 400×1 403×2 404×1 | 10 | 10 | 10 | 8/2/0/0 | 0 | 76 |  | dias_semana_recurrencia, eventos, eventos_meet, eventos_meet_transcripciones, eventos_meet_transcripciones_accesos, integracion_google_auditoria, participantes_programa, recurrencias_evento … |
| GET | `/api/v1/evidence/{id}/url` | 4 | 0 | 200×1 204×1 403×2 | 10 | 10 | 10 | 10/0/0/0 | 0 | 14.5 |  | asignaciones_celula, celulas, evidencias, formaciones_personal, participantes_programa, politicas_mentoria, roles_personalizados, usuarios |
| GET | `/api/v1/mentor/groups/{groupId}/learners/{userId}/carreras/{carreraId}/ruta` | 1 | 0 | 200×1 | 10 | 10 | 10 | 9/1/0/0 | 0 | 28523 |  | event_publication, asignaciones_celula, carreras, celulas, formaciones_personal, participantes_programa, politicas_mentoria, roles_personalizados … |
| DELETE | `/api/v1/soporte-ti/funcionalidades/{clave}/despliegue/probadores/{usuarioId}` | 9 | 0 | 204×1 403×7 423×1 | 10 | 10 | 10 | 5/2/2/1 | 0 | 33 | sí | event_publication, cambios_auditados, funcionalidades_despliegue, funcionalidades_probadores, roles_personalizados, usuarios |
| GET | `/api/v1/evidence/{id}` | 9 | 0 | 200×7 403×2 | 2 | 4 | 10 | 5.9/0/0/0 | 0 | 12 | sí | asignaciones_celula, celulas, evidencias, formaciones_personal, participantes_programa, politicas_mentoria, roles_personalizados, usuarios |
| GET | `/api/v1/evidence` | 11 | 1 | 200×7 403×4 | 3 | 3 | 10 | 4/0/0/0 | 0 | 10 |  | asignaciones_celula, celulas, evidencias, formaciones_personal, participantes_programa, politicas_mentoria, roles_personalizados, usuarios |
| GET | `/api/v1/admin/trainees/{id}` | 9 | 0 | 200×5 403×4 | 8 | 9 | 9 | 8.6/0/0/0 | 0 | 71 | sí | ajustes_dia_programa, participantes_programa, preguntas_onboarding, respuestas_onboarding, roles_personalizados, solicitudes_cuenta, usuarios |
| GET | `/api/v1/chat/conversations/{id}/presence` | 2 | 0 | 200×1 403×1 | 9 | 9 | 9 | 9/0/0/0 | 0 | 19 |  | asignaciones_celula, celulas, conversaciones, formaciones, formaciones_personal, participantes_conversacion, participantes_programa, politicas_mentoria … |
| POST | `/api/v1/users/invite` | 6 | 0 | 201×1 400×2 409×3 | 9 | 9 | 9 | 6/3/0/0 | 0 | 28 | sí | event_publication, perfiles_mentor, roles_personalizados, usuarios |
| POST | `/api/v1/onboarding/activate-program` | 73 | 0 | 200×45 400×13 403×9 404×1 409×5 | 4 | 5 | 9 | 5.1/0.3/0.4/0 | 0 | 26 |  | formaciones, formaciones_personal, participantes_programa, roles_personalizados, usuarios |
| GET | `/api/v1/mentor/context` | 31 | 1 | 200×23 403×8 | 4 | 4 | 9 | 4.7/0/0/0 | 0 | 10 |  | asignaciones_celula, celulas, formaciones_personal, participantes_programa, politicas_mentoria, roles_personalizados, usuarios |
| POST | `/api/v1/admin/pagos/personas/{personaId}/cuotas` | 1 | 0 | 200×1 | 8 | 8 | 8 | 7/1/0/0 | 0 | 128 | sí | cuotas_de_pago, estado_onboarding, roles_personalizados, usuarios |
| POST | `/api/v1/admin/trainees/{id}/duracion` | 5 | 0 | 204×1 400×2 403×1 409×1 | 8 | 8 | 8 | 6/1/1/0 | 0 | 97 | sí | ajustes_dia_programa, formaciones, participantes_programa, roles_personalizados, usuarios |
| GET | `/api/v1/calendar/events/{id}/meet/transcripciones` | 4 | 0 | 200×1 403×2 404×1 | 8 | 8 | 8 | 8/0/0/0 | 0 | 119 |  | dias_semana_recurrencia, eventos, eventos_meet, eventos_meet_transcripciones, participantes_programa, recurrencias_evento, reglas_recordatorio_evento, roles_destino_evento … |
| GET | `/api/v1/mentor/me/evaluation` | 2 | 0 | 200×1 403×1 | 8 | 8 | 8 | 8/0/0/0 | 0 | 35 | sí | asignaciones_celula, celulas, habitos, politicas_mentoria, registros_habito, roles_personalizados, usuarios |
| PUT | `/api/v1/admin/bienvenida/textos/{clave}` | 13 | 2 | 200×2 400×1 403×10 | 7 | 7.5 | 8 | 6.5/1/0/0 | 0 | 29.5 | sí | cambios_bienvenida, roles_personalizados, usuarios |
| DELETE | `/api/v1/admin/bienvenida/textos/{clave}` | 2 | 0 | 200×2 | 7 | 7.5 | 8 | 6.5/1/0/0 | 0 | 28 | sí | cambios_bienvenida, roles_personalizados, usuarios |
| POST | `/api/v1/mentor/activate-tracking` | 13 | 0 | 200×4 403×1 409×8 | 7 | 7.5 | 8 | 6.5/1/0/0 | 0 | 7 |  | formaciones, formaciones_personal, participantes_programa, roles_personalizados, usuarios |
| DELETE | `/api/v1/account-requests/{id}` | 2 | 0 | 204×2 | 6 | 7 | 8 | 5.5/0/0/1.5 | 0 | 27.5 | sí | roles_personalizados, solicitudes_cuenta, usuarios |
| DELETE | `/api/v1/admin/bienvenida/portada` | 6 | 1 | 200×1 403×5 | 7 | 7 | 7 | 6/1/0/0 | 0 | 31 |  | cambios_bienvenida, roles_personalizados, usuarios |
| POST | `/api/v1/admin/bienvenida/portada/confirm` | 3 | 0 | 200×1 400×1 409×1 | 7 | 7 | 7 | 6/1/0/0 | 0 | 66 |  | cambios_bienvenida, roles_personalizados, usuarios |
| GET | `/api/v1/wall` | 2 | 0 | 200×2 | 6 | 6.5 | 7 | 6.5/0/0/0 | 0 | 34 |  | bloqueos_de_personas, denunciantes_de_caso, denuncias, formaciones_personal, participantes_programa, publicaciones_muro, roles_personalizados, usuarios |
| GET | `/api/v1/admin/formaciones/{codigo}/imagen` | 9 | 1 | 200×3 403×5 404×1 | 4 | 6 | 7 | 5.7/0/0/0 | 0 | 38 | sí | cambios_bienvenida, roles_personalizados, usuarios |
| POST | `/api/v1/me/ingreso/cronograma/confirmacion` | 2 | 0 | 200×1 409×1 | 6 | 6 | 6 | 5/0/1/0 | 0 | 78 |  | cuotas_de_pago, estado_onboarding, roles_personalizados, usuarios |
| GET | `/api/v1/soporte-ti/roles` | 11 | 0 | 200×3 403×7 423×1 | 6 | 6 | 6 | 6/0/0/0 | 0 | 25 |  | roles_personalizados, roles_personalizados_funcionalidades, usuarios |
| POST | `/api/v1/users/me` | 2 | 0 | 200×2 | 6 | 6 | 6 | 6/0/0/0 | 0 | 17.5 |  | formaciones, formaciones_personal, participantes_programa, roles_personalizados, usuarios |
| GET | `/api/v1/account-requests/acceptance-options` | 8 | 0 | 200×4 403×4 | 5 | 5.5 | 6 | 5.5/0/0/0 | 0 | 46.5 | sí | formaciones, roles_personalizados, terminos_versiones, usuarios |
| GET | `/api/v1/soporte-ti/funcionalidades/{clave}/despliegue` | 15 | 0 | 200×7 403×7 423×1 | 4 | 5 | 6 | 5/0/0/0 | 0 | 22 |  | funcionalidades_despliegue, funcionalidades_metricas_hora, funcionalidades_probadores, roles_personalizados, usuarios |
| GET | `/api/v1/onboarding/activate-program` | 55 | 0 | 200×50 403×4 404×1 | 3 | 3 | 6 | 3.6/0/0/0 | 0 | 6 |  | formaciones, formaciones_personal, participantes_programa, roles_personalizados, usuarios |
| GET | `/api/v1/account-requests` | 10 | 0 | 200×9 400×1 | 5 | 5 | 5 | 5/0/0/0 | 0 | 83 |  | roles_personalizados, solicitudes_cuenta, usuarios |
| GET | `/api/v1/admin/caja` | 5 | 0 | 200×1 403×4 | 5 | 5 | 5 | 5/0/0/0 | 0 | 56 |  | celulas, participantes_programa, roles_personalizados, usuarios |
| GET | `/api/v1/admin/cells/aprendices-disponibles` | 1 | 0 | 200×1 | 5 | 5 | 5 | 5/0/0/0 | 0 | 26 |  | celulas, participantes_programa, roles_personalizados, usuarios |
| GET | `/api/v1/admin/diagnostico/exportar.csv` | 2 | 0 | 200×1 403×1 | 5 | 5 | 5 | 5/0/0/0 | 0 | 88 |  | opciones_pregunta, preguntas_onboarding, roles_personalizados, secciones_onboarding, usuarios |
| GET | `/api/v1/admin/pagos/personas/{personaId}` | 1 | 0 | 200×1 | 5 | 5 | 5 | 5/0/0/0 | 0 | 47 | sí | cuotas_de_pago, estado_onboarding, roles_personalizados, usuarios |
| PATCH | `/api/v1/admin/staff/{id}/status` | 5 | 0 | 204×1 403×2 409×2 | 5 | 5 | 5 | 3/1/1/0 | 0 | 20 | sí | event_publication, roles_personalizados, usuarios |
| GET | `/api/v1/admin/trainees` | 14 | 0 | 200×9 403×5 | 4 | 5 | 5 | 4.9/0/0/0 | 0 | 10 |  | formaciones_personal, participantes_programa, preguntas_onboarding, respuestas_onboarding, roles_personalizados, usuarios |
| GET | `/api/v1/calendar/events` | 5 | 0 | 200×4 404×1 | 5 | 5 | 5 | 5/0/0/0 | 0 | 24 |  | eventos, formaciones_personal, participantes_programa, recurrencias_evento, roles_personalizados, usuarios |
| GET | `/api/v1/leadership/people` | 7 | 0 | 200×1 400×6 | 5 | 5 | 5 | 5/0/0/0 | 0 | 216 |  | participantes_programa, roles_personalizados, usuarios |
| GET | `/api/v1/semaforo/groups` | 1 | 0 | 200×1 | 5 | 5 | 5 | 5/0/0/0 | 0 | 30 |  | celulas, formaciones_personal, participantes_programa, roles_personalizados, usuarios |
| GET | `/api/v1/soporte-ti/auditoria` | 19 | 0 | 200×6 400×5 403×7 423×1 | 5 | 5 | 5 | 5/0/0/0 | 0 | 39.5 |  | cambios_auditados, roles_personalizados, usuarios |
| POST | `/api/v1/soporte-ti/desbloqueo` | 63 | 0 | 200×50 401×5 403×7 429×1 | 5 | 5 | 5 | 4/1/0/0 | 0 | 87 | sí | cambios_auditados, roles_personalizados, usuarios |
| GET | `/api/v1/soporte-ti/personas` | 11 | 0 | 200×3 403×7 423×1 | 3 | 5 | 5 | 4.3/0/0/0 | 0 | 20 |  | roles_personalizados, usuarios |
| GET | `/api/v1/admin/bienvenida` | 18 | 2 | 200×7 400×1 403×10 | 4 | 4 | 5 | 4.1/0/0/0 | 0 | 17 |  | cambios_bienvenida, roles_personalizados, usuarios |
| PUT | `/api/v1/admin/cells/{id}/photo` | 12 | 1 | 200×4 400×3 403×4 404×1 | 4 | 4 | 5 | 3.2/0/1/0 | 0 | 31.5 |  | asignaciones_celula, celulas, roles_personalizados, usuarios |
| GET | `/api/v1/auth/me` | 29 | 5 | 200×24 401×3 403×2 | 4 | 4 | 5 | 4.3/0/0/0 | 0 | 25.5 |  | formaciones, formaciones_personal, participantes_programa, roles_personalizados, usuarios |
| GET | `/api/v1/admin/cells/mentores` | 1 | 0 | 200×1 | 4 | 4 | 4 | 4/0/0/0 | 0 | 24 |  | celulas, roles_personalizados, usuarios |
| GET | `/api/v1/admin/cells/{id}/photo` | 1 | 0 | 200×1 | 4 | 4 | 4 | 4/0/0/0 | 0 | 11 |  | celulas, roles_personalizados, usuarios |
| DELETE | `/api/v1/admin/cells/{id}/photo` | 3 | 0 | 204×2 403×1 | 4 | 4 | 4 | 3/0/1/0 | 0 | 10.5 |  | asignaciones_celula, celulas, roles_personalizados, usuarios |
| GET | `/api/v1/admin/roles-asignables` | 8 | 0 | 200×2 403×6 | 4 | 4 | 4 | 4/0/0/0 | 0 | 5.5 |  | roles_personalizados, roles_personalizados_funcionalidades, usuarios |
| GET | `/api/v1/admin/staff` | 3 | 0 | 200×3 | 4 | 4 | 4 | 4/0/0/0 | 0 | 21 |  | roles_personalizados, usuarios |
| PUT | `/api/v1/admin/staff/{id}` | 2 | 1 | 204×1 403×1 | 4 | 4 | 4 | 3/0/1/0 | 0 | 94 | sí | roles_personalizados, usuarios |
| POST | `/api/v1/auth/login` | 36 | 0 | 200×1 400×2 401×31 429×2 | 4 | 4 | 4 | 4/0/0/0 | 0 | 671 |  | formaciones, participantes_programa, roles_personalizados, usuarios |
| GET | `/api/v1/me/ingreso` | 5 | 0 | 200×5 | 3 | 4 | 4 | 3.6/0/0/0 | 0 | 56 |  | cuotas_de_pago, estado_onboarding, roles_personalizados, usuarios |
| GET | `/api/v1/ranking/{tipo}` | 3 | 0 | 200×3 | 4 | 4 | 4 | 4/0/0/0 | 0 | 20 |  | participantes_programa, ranking_aprendices, roles_personalizados, usuarios |
| GET | `/api/v1/soporte-ti/funcionalidades` | 19 | 0 | 200×9 403×8 423×2 | 4 | 4 | 4 | 4/0/0/0 | 0 | 24 |  | funcionalidades_despliegue, funcionalidades_estado, funcionalidades_estado_rol, funcionalidades_probadores, roles_personalizados, usuarios |
| GET | `/api/v1/admin/codigo-renaser-en-fichas` | 7 | 0 | 200×2 403×5 | 3 | 3.5 | 4 | 3.5/0/0/0 | 0 | 27.5 | sí | funcionalidades_estado, funcionalidades_estado_rol, roles_personalizados, usuarios |
| GET | `/api/v1/admin/bienvenida/tarjeta` | 9 | 1 | 200×3 400×1 403×5 | 2 | 3 | 4 | 3/0/0/0 | 0 | 147 |  | cambios_bienvenida, roles_personalizados, usuarios |
| POST | `/api/v1/admin/formaciones/{codigo}/imagen/confirm` | 7 | 1 | 400×1 403×5 409×1 | 0 | 2 | 4 | 1.7/0/0/0 | 0 | 18 |  | cambios_bienvenida, roles_personalizados, usuarios |
| GET | `/api/v1/admin/cells/dashboard` | 1 | 0 | 200×1 | 3 | 3 | 3 | 3/0/0/0 | 0 | 18 |  | celulas, roles_personalizados, usuarios |
| GET | `/api/v1/admin/cohorts` | 1 | 0 | 200×1 | 3 | 3 | 3 | 3/0/0/0 | 0 | 26 |  | cohortes, roles_personalizados, usuarios |
| GET | `/api/v1/admin/evidence` | 1 | 0 | 200×1 | 3 | 3 | 3 | 3/0/0/0 | 0 | 9 |  | evidencias, roles_personalizados, usuarios |
| GET | `/api/v1/admin/semaforo/atencion` | 1 | 0 | 200×1 | 3 | 3 | 3 | 3/0/0/0 | 0 | 39 |  | roles_personalizados, usuarios |
| POST | `/api/v1/admin/users/{id}/account-deletion` | 2 | 0 | 403×2 | 3 | 3 | 3 | 3/0/0/0 | 0 | 89 | sí | roles_personalizados, usuarios |
| POST | `/api/v1/auth/whatsapp-code/number` | 29 | 0 | 204×23 409×4 422×1 429×1 | 3 | 3 | 3 | 3/0/0/0 | 0 | 4 |  | preguntas_onboarding, respuestas_onboarding, solicitudes_cuenta, whatsapp_confirmados |
| POST | `/api/v1/auth/whatsapp-code/registration` | 5 | 0 | 202×2 400×1 404×1 429×1 | 3 | 3 | 3 | 3/0/0/0 | 0 | 26 |  | preguntas_onboarding, respuestas_onboarding, solicitudes_cuenta, whatsapp_confirmados |
| PATCH | `/api/v1/users/me` | 4 | 1 | 204×1 400×2 403×1 | 3 | 3 | 3 | 2/0/1/0 | 0 | 13 |  | roles_personalizados, usuarios |
| GET | `/api/v1/users/me/whatsapp` | 3 | 0 | 200×2 503×1 | 3 | 3 | 3 | 3/0/0/0 | 0 | 9 |  | roles_personalizados, usuarios, whatsapp_confirmados |
| POST | `/api/v1/users/me/whatsapp/code` | 11 | 0 | 202×7 409×1 422×1 429×1 503×1 | 3 | 3 | 3 | 3/0/0/0 | 0 | 14 |  | roles_personalizados, usuarios, whatsapp_confirmados |
| POST | `/api/v1/users/me/whatsapp/confirm` | 10 | 0 | 200×5 409×1 422×3 503×1 | 3 | 3 | 3 | 2/1/0/0 | 0 | 8 |  | roles_personalizados, usuarios, whatsapp_confirmados |
| POST | `/api/v1/auth/whatsapp-code/password` | 7 | 0 | 202×6 404×1 | 1 | 2.5 | 3 | 2.3/0/0/0 | 0 | 24 |  | preguntas_onboarding, respuestas_onboarding, usuarios, whatsapp_confirmados |
| GET | `/api/v1/admin/formaciones/{codigo}/imagen/vista` | 6 | 1 | 403×5 404×1 | 0 | 1.5 | 3 | 1.5/0/0/0 | 0 | 13 |  | cambios_bienvenida, roles_personalizados, usuarios |
| POST | `/api/v1/account-requests/check-email` | 1 | 0 | 200×1 | 2 | 2 | 2 | 2/0/0/0 | 0 | 11 |  | roles_personalizados, solicitudes_cuenta, usuarios |
| POST | `/api/v1/admin/bienvenida/portada/upload-url` | 8 | 1 | 200×3 403×5 | 2 | 2 | 2 | 2/0/0/0 | 0 | 36 |  | roles_personalizados, usuarios |
| POST | `/api/v1/admin/formaciones/{codigo}/imagen/upload-url` | 7 | 1 | 200×1 400×1 403×5 | 2 | 2 | 2 | 2/0/0/0 | 0 | 40 |  | roles_personalizados, usuarios |
| POST | `/api/v1/admin/staff/invite` | 2 | 0 | 400×2 | 2 | 2 | 2 | 2/0/0/0 | 0 | 94.5 |  | roles_personalizados, usuarios |
| GET | `/api/v1/carreras/{carreraId}/ruta` | 4 | 0 | 200×2 404×2 | 2 | 2 | 2 | 2/0/0/0 | 0 | 7526 |  | carreras, roles_personalizados, usuarios |
| GET | `/api/v1/funcionalidades/mias` | 27 | 0 | 200×26 304×1 | 1 | 2 | 2 | 2/0/0/0 | 0 | 19 |  | roles_personalizados, usuarios |
| GET | `/api/v1/soporte-ti/ia/circuito` | 9 | 0 | 200×1 403×7 423×1 | 2 | 2 | 2 | 2/0/0/0 | 0 | 82 |  | roles_personalizados, usuarios |
| DELETE | `/api/v1/soporte-ti/ver-como` | 3 | 0 | 204×2 404×1 | 2 | 2 | 2 | 1/1/0/0 | 0 | 31.5 |  | cambios_auditados, roles_personalizados, usuarios |
| POST | `/api/v1/admin/caja/{aprendizId}/aprobar` | 1 | 0 | 403×1 | 1 | 1 | 1 | 1/0/0/0 | 0 | 9 |  | roles_personalizados, usuarios |
| GET | `/api/v1/admin/pagos/cuotas` | 1 | 0 | 400×1 | 1 | 1 | 1 | 1/0/0/0 | 0 | 84 |  | roles_personalizados, usuarios |
| POST | `/api/v1/auth/password/verify-code` | 1 | 0 | 200×1 | 1 | 1 | 1 | 1/0/0/0 | 0 | 37 |  | usuarios |
| POST | `/api/v1/wall` | 47 | 6 | 400×41 403×2 429×4 | 0 | 1 | 1 | 0.9/0/0/0 | 0 | 41 |  | roles_personalizados, usuarios |
| POST | `/api/v1/wall/media/upload-url` | 21 | 1 | 400×20 429×1 | 0 | 1 | 1 | 1/0/0/0 | 0 | 42 |  | roles_personalizados, usuarios |
| GET | `/**` | 7 | 0 | 404×7 | 0 | 0 | 0 | 0/0/0/0 | 0 | 8 |  |  |
| POST | `/api/v1/auth/email-verification/confirm` | 1 | 0 | 200×1 | 0 | 0 | 0 | 0/0/0/0 | 0 | 16 |  |  |
| POST | `/api/v1/auth/email-verification/send` | 1 | 0 | 202×1 | 0 | 0 | 0 | 0/0/0/0 | 0 | 17 |  |  |
| GET | `/api/v1/auth/whatsapp-code` | 4 | 0 | 200×2 404×2 | 0 | 0 | 0 | 0/0/0/0 | 0 | 8.5 |  |  |
| GET | `/api/v1/renasia/voz/{id}` | 1 | 1 | 403×1 | 0 | 0 | 0 | 0/0/0/0 | 0 | 7 |  |  |
| POST | `/api/v1/webhooks/whatsapp` | 2 | 0 | 500×2 | 0 | 0 | 0 | 0/0/0/0 | 0 | 22.5 |  |  |
| GET | `/salud` | 2 | 0 | 200×2 | 0 | 0 | 0 | 0/0/0/0 | 0 | 93 |  |  |
| GET | `/swagger-ui/*index.html` | 1 | 0 | 200×1 | 0 | 0 | 0 | 0/0/0/0 | 0 | 54 |  |  |
| GET | `/v3/api-docs` | 2 | 0 | 200×2 | 0 | 0 | 0 | 0/0/0/0 | 0 | 6509.5 |  |  |
| GET | `/ws` | 15 | 0 | 101×15 | 0 | 0 | 0 | 0/0/0/0 | 0 | 11 |  |  |

## Peticiones sin patrón de controlador

Rutas que ningún controlador atiende (404, recursos estáticos, actuator, WebSocket). La ruta va con los ids enmascarados.

| Método | Ruta | Llamadas | Estados | Máx. sentencias |
|---|---|---|---|---|
| PUT | `/api/v1/admin/cells/{uuid}/photo` | 1 | 413×1 | 0 |
| DELETE | `/api/v1/users/me/account-deletion` | 1 | 403×1 | 0 |

## Endpoints que ninguna IT llamó (428)

No tienen cifra medida: para ellos vale solo el análisis estático.

| Método | Patrón | Controlador |
|---|---|---|
| GET | `/api/v1/academia/recomendacion` | `RecomendacionController#recomendacion` |
| POST | `/api/v1/account-deletion/confirm` | `EliminarCuentaPorCorreoController#confirmar` |
| POST | `/api/v1/account-deletion/request-code` | `EliminarCuentaPorCorreoController#solicitarCodigo` |
| POST | `/api/v1/account-requests` | `AccountRequestController#submit` |
| POST | `/api/v1/account-requests/exists` | `AccountRequestController#exists` |
| POST | `/api/v1/account-requests/verify-email` | `AccountRequestController#verifyEmail` |
| POST | `/api/v1/account-requests/{id}/reject` | `AccountRequestController#reject` |
| GET | `/api/v1/account-requests/{id}/status` | `AccountRequestController#consultarEstado` |
| PATCH | `/api/v1/admin/audio-therapies/{week}` | `AudioTherapyAdminController#actualizarDuracion` |
| DELETE | `/api/v1/admin/caja/carta/fondo` | `CartaDeCajaAdminController#volverAlOriginal` |
| GET | `/api/v1/admin/caja/carta/fondo` | `CartaDeCajaAdminController#fondo` |
| POST | `/api/v1/admin/caja/carta/fondo/confirm` | `CartaDeCajaAdminController#confirmarFondo` |
| POST | `/api/v1/admin/caja/carta/fondo/upload-url` | `CartaDeCajaAdminController#subirFondo` |
| GET | `/api/v1/admin/caja/contenido` | `CajaAdminController#contenido` |
| PUT | `/api/v1/admin/caja/contenido` | `CajaAdminController#cambiarContenido` |
| GET | `/api/v1/admin/caja/export.csv` | `CajaAdminController#exportar` |
| GET | `/api/v1/admin/caja/{aprendizId}` | `CajaAdminController#detalle` |
| POST | `/api/v1/admin/caja/{aprendizId}/armar` | `OperacionesDeCajaController#armar` |
| GET | `/api/v1/admin/caja/{aprendizId}/carta` | `CartaDeCajaAdminController#carta` |
| POST | `/api/v1/admin/caja/{aprendizId}/comprobante/confirm` | `OperacionesDeCajaController#confirmarComprobante` |
| POST | `/api/v1/admin/caja/{aprendizId}/comprobante/upload-url` | `OperacionesDeCajaController#subirComprobante` |
| PUT | `/api/v1/admin/caja/{aprendizId}/contenido` | `OperacionesDeCajaController#marcarContenido` |
| POST | `/api/v1/admin/caja/{aprendizId}/entregada` | `OperacionesDeCajaController#entregada` |
| POST | `/api/v1/admin/caja/{aprendizId}/enviar` | `OperacionesDeCajaController#enviar` |
| POST | `/api/v1/admin/caja/{aprendizId}/foto/confirm` | `OperacionesDeCajaController#confirmarFoto` |
| POST | `/api/v1/admin/caja/{aprendizId}/foto/upload-url` | `OperacionesDeCajaController#subirFoto` |
| POST | `/api/v1/admin/caja/{aprendizId}/problema` | `OperacionesDeCajaController#problema` |
| POST | `/api/v1/admin/caja/{aprendizId}/reenviar` | `OperacionesDeCajaController#reenviar` |
| GET | `/api/v1/admin/cells` | `CelulaAdminController#listarPorCohorte` |
| POST | `/api/v1/admin/cells` | `CelulaAdminController#crear` |
| GET | `/api/v1/admin/cells/mentores-disponibles` | `CelulaAdminController#mentoresDisponibles` |
| DELETE | `/api/v1/admin/cells/{id}` | `CelulaAdminController#eliminar` |
| GET | `/api/v1/admin/cells/{id}` | `CelulaAdminController#obtener` |
| PATCH | `/api/v1/admin/cells/{id}` | `CelulaAdminController#actualizar` |
| POST | `/api/v1/admin/cells/{id}/additional-mentor` | `AltaAdicionalDeMentorController#sumar` |
| POST | `/api/v1/admin/cells/{id}/additional-trainees` | `AltaAdicionalDeAprendizController#sumar` |
| DELETE | `/api/v1/admin/cells/{id}/mentor` | `CelulaAdminController#quitarMentor` |
| PUT | `/api/v1/admin/cells/{id}/mentor` | `CelulaAdminController#asignarMentor` |
| POST | `/api/v1/admin/cells/{id}/session` | `CelulaAdminController#programarSesion` |
| POST | `/api/v1/admin/cells/{id}/trainees` | `CelulaAdminController#asignarAprendiz` |
| DELETE | `/api/v1/admin/cells/{id}/trainees/{traineeId}` | `CelulaAdminController#quitarAprendiz` |
| POST | `/api/v1/admin/chat/support-conversations/backfill` | `ConversacionSoporteController#rellenar` |
| POST | `/api/v1/admin/cohorts` | `CohorteAdminController#crear` |
| GET | `/api/v1/admin/cohorts/{cohortId}/mentoring-policy` | `MentoringPolicyController#consultar` |
| PATCH | `/api/v1/admin/cohorts/{cohortId}/mentoring-policy` | `MentoringPolicyController#reconfigurar` |
| GET | `/api/v1/admin/cohorts/{cohortId}/reception/guides` | `MentoringPolicyController#consultarGuias` |
| PUT | `/api/v1/admin/cohorts/{cohortId}/reception/guides` | `MentoringPolicyController#reemplazarGuias` |
| DELETE | `/api/v1/admin/cohorts/{id}` | `CohorteAdminController#eliminar` |
| GET | `/api/v1/admin/cohorts/{id}` | `CohorteAdminController#obtener` |
| PATCH | `/api/v1/admin/cohorts/{id}` | `CohorteAdminController#actualizar` |
| PATCH | `/api/v1/admin/cohorts/{id}/status` | `CohorteAdminController#cambiarEstado` |
| POST | `/api/v1/admin/conocimiento` | `ConocimientoAdminController#indexar` |
| GET | `/api/v1/admin/diagnostico` | `DiagnosticoAdminController#ver` |
| POST | `/api/v1/admin/diagnostico/importacion` | `DiagnosticoImportacionController#importar` |
| POST | `/api/v1/admin/diagnostico/importacion/vista-previa` | `DiagnosticoImportacionController#vistaPrevia` |
| POST | `/api/v1/admin/diagnostico/personas/ficha` | `DiagnosticoAdminController#asignarFicha` |
| GET | `/api/v1/admin/diagnostico/personas/{id}` | `DiagnosticoAdminController#lecturaDe` |
| GET | `/api/v1/admin/diagnostico/plantilla.csv` | `DiagnosticoAdminController#plantilla` |
| POST | `/api/v1/admin/diagnostico/preguntas` | `DiagnosticoAdminController#crearPregunta` |
| POST | `/api/v1/admin/diagnostico/preguntas/quitar` | `DiagnosticoAdminController#quitar` |
| PUT | `/api/v1/admin/diagnostico/preguntas/{id}` | `DiagnosticoAdminController#actualizarPregunta` |
| POST | `/api/v1/admin/diagnostico/preguntas/{id}/duplicar` | `DiagnosticoAdminController#duplicar` |
| PUT | `/api/v1/admin/diagnostico/preguntas/{id}/mover` | `DiagnosticoAdminController#mover` |
| POST | `/api/v1/admin/diagnostico/preguntas/{id}/restaurar` | `DiagnosticoAdminController#restaurar` |
| POST | `/api/v1/admin/diagnostico/publicar` | `DiagnosticoAdminController#publicar` |
| POST | `/api/v1/admin/diagnostico/secciones` | `DiagnosticoAdminController#crearSeccion` |
| PUT | `/api/v1/admin/diagnostico/secciones/orden` | `DiagnosticoAdminController#ordenarSecciones` |
| DELETE | `/api/v1/admin/diagnostico/secciones/{id}` | `DiagnosticoAdminController#eliminarSeccion` |
| PUT | `/api/v1/admin/diagnostico/secciones/{id}` | `DiagnosticoAdminController#actualizarSeccion` |
| GET | `/api/v1/admin/diagnostico/versiones` | `DiagnosticoAdminController#versiones` |
| GET | `/api/v1/admin/diagnostico/vista-previa` | `DiagnosticoAdminController#vistaPrevia` |
| POST | `/api/v1/admin/emergency-requests/{id}/close` | `EmergenciaAdminController#cerrar` |
| POST | `/api/v1/admin/evidence/{id}/review` | `EvidenciaAdminController#revisar` |
| POST | `/api/v1/admin/evidence/{id}/void` | `EvidenciaAdminController#anular` |
| GET | `/api/v1/admin/formaciones` | `CentroDeFormacionesController#tarjetas` |
| GET | `/api/v1/admin/formaciones/{codigo}` | `CentroDeFormacionesController#detalle` |
| PUT | `/api/v1/admin/formaciones/{codigo}` | `FormacionesAdminController#configurar` |
| GET | `/api/v1/admin/formaciones/{codigo}/comunidad` | `ComunidadDeLaFormacionController#ver` |
| PUT | `/api/v1/admin/formaciones/{codigo}/comunidad/{tipo}` | `ComunidadDeLaFormacionAdminController#fijar` |
| GET | `/api/v1/admin/habit-categories` | `CategoriasDeHabitoAdminController#listar` |
| POST | `/api/v1/admin/habit-categories` | `CategoriasDeHabitoAdminController#crear` |
| PUT | `/api/v1/admin/habit-categories/order` | `CategoriasDeHabitoAdminController#ordenar` |
| DELETE | `/api/v1/admin/habit-categories/{key}` | `CategoriasDeHabitoAdminController#eliminar` |
| PUT | `/api/v1/admin/habit-categories/{key}` | `CategoriasDeHabitoAdminController#actualizar` |
| PUT | `/api/v1/admin/habit-categories/{key}/active` | `CategoriasDeHabitoAdminController#cambiarActiva` |
| GET | `/api/v1/admin/habits` | `HabitoAdminController#listar` |
| POST | `/api/v1/admin/habits` | `HabitoAdminController#crear` |
| DELETE | `/api/v1/admin/habits/guide-attachments/{attachmentId}` | `GuiaAdjuntoAdminController#eliminar` |
| DELETE | `/api/v1/admin/habits/guides/{guideId}` | `GuiaHabitoAdminController#eliminar` |
| GET | `/api/v1/admin/habits/roles` | `HabitoAdminController#roles` |
| DELETE | `/api/v1/admin/habits/schedules/{scheduleId}` | `HorarioHabitoAdminController#eliminar` |
| POST | `/api/v1/admin/habits/schedules/{scheduleId}` | `HorarioHabitoAdminController#actualizar` |
| POST | `/api/v1/admin/habits/{habitId}/guide-attachments` | `GuiaAdjuntoAdminController#crear` |
| POST | `/api/v1/admin/habits/{habitId}/guide-attachments/confirm` | `GuiaAdjuntoAdminController#confirmar` |
| POST | `/api/v1/admin/habits/{habitId}/guide-attachments/upload-url` | `GuiaAdjuntoAdminController#urlDeSubida` |
| GET | `/api/v1/admin/habits/{habitId}/guides` | `GuiaHabitoAdminController#listar` |
| POST | `/api/v1/admin/habits/{habitId}/guides` | `GuiaHabitoAdminController#upsert` |
| GET | `/api/v1/admin/habits/{habitId}/schedules` | `HorarioHabitoAdminController#listar` |
| POST | `/api/v1/admin/habits/{habitId}/schedules` | `HorarioHabitoAdminController#crear` |
| DELETE | `/api/v1/admin/habits/{id}` | `HabitoAdminController#eliminar` |
| POST | `/api/v1/admin/habits/{id}` | `HabitoAdminController#actualizar` |
| POST | `/api/v1/admin/habits/{id}/copy` | `HabitoAdminController#copiar` |
| GET | `/api/v1/admin/habits/{id}/measurement-goal` | `MetaDeMedicionAdminController#consultar` |
| PUT | `/api/v1/admin/habits/{id}/measurement-goal` | `MetaDeMedicionAdminController#fijar` |
| POST | `/api/v1/admin/habits/{id}/toggle` | `HabitoAdminController#toggle` |
| DELETE | `/api/v1/admin/integraciones/google` | `CuentaDeGoogleController#desconectar` |
| GET | `/api/v1/admin/integraciones/google` | `CuentaDeGoogleController#estado` |
| POST | `/api/v1/admin/integraciones/google/connect` | `CuentaDeGoogleController#conectar` |
| PUT | `/api/v1/admin/pagos/personas/{personaId}` | `PagosAdminController#asignar` |
| DELETE | `/api/v1/admin/pagos/personas/{personaId}/cuotas/{cuotaId}` | `PagosAdminController#quitar` |
| PUT | `/api/v1/admin/pagos/personas/{personaId}/cuotas/{cuotaId}` | `PagosAdminController#editar` |
| PUT | `/api/v1/admin/pagos/personas/{personaId}/cuotas/{cuotaId}/estado` | `PagosAdminController#marcar` |
| DELETE | `/api/v1/admin/personas/{id}/sobrenombre` | `SobrenombresAdminController#quitar` |
| GET | `/api/v1/admin/personas/{id}/sobrenombre` | `SobrenombresAdminController#de` |
| PUT | `/api/v1/admin/personas/{id}/sobrenombre` | `SobrenombresAdminController#cambiar` |
| POST | `/api/v1/admin/ranking-semanal/publicar` | `PodioDeLaSemanaAdminController#publicar` |
| GET | `/api/v1/admin/ranking-semanal/vista-previa` | `PodioDeLaSemanaAdminController#vistaPrevia` |
| GET | `/api/v1/admin/ranking-semanal/vista-previa/todos` | `PodioDeLaSemanaAdminController#vistasPrevias` |
| GET | `/api/v1/admin/reports` | `DenunciasAdminController#listar` |
| GET | `/api/v1/admin/reports/{id}` | `DenunciasAdminController#ver` |
| POST | `/api/v1/admin/reports/{id}/resolve` | `DenunciasAdminController#resolver` |
| GET | `/api/v1/admin/semaforo/groups/{groupId}` | `SemaforoAdministrativoController#tabla` |
| GET | `/api/v1/admin/sobrenombres` | `SobrenombresAdminController#listar` |
| GET | `/api/v1/admin/sobrenombres/palabras-prohibidas` | `SobrenombresAdminController#palabras` |
| POST | `/api/v1/admin/sobrenombres/palabras-prohibidas` | `SobrenombresAdminController#agregar` |
| DELETE | `/api/v1/admin/sobrenombres/palabras-prohibidas/{palabra}` | `SobrenombresAdminController#quitarPalabra` |
| GET | `/api/v1/admin/support-tickets` | `TicketSoporteAdminController#todos` |
| POST | `/api/v1/admin/support-tickets/{id}/resolve` | `TicketSoporteAdminController#resolver` |
| GET | `/api/v1/admin/terms` | `TerminosAdminController#resumen` |
| GET | `/api/v1/admin/terms/people/{id}` | `TerminosAdminController#constancia` |
| GET | `/api/v1/admin/terms/{formation}` | `TerminosAdminController#detalle` |
| DELETE | `/api/v1/admin/terms/{formation}/draft` | `TerminosAdminController#descartarBorrador` |
| PUT | `/api/v1/admin/terms/{formation}/draft` | `TerminosAdminController#guardarBorrador` |
| POST | `/api/v1/admin/terms/{formation}/publish` | `TerminosAdminController#publicar` |
| GET | `/api/v1/admin/terms/{formation}/versions/{number}` | `TerminosAdminController#version` |
| GET | `/api/v1/admin/terms/{formation}/versions/{number}/acceptances` | `TerminosAdminController#quienes` |
| POST | `/api/v1/admin/terms/{formation}/versions/{number}/restore` | `TerminosAdminController#restaurar` |
| GET | `/api/v1/admin/tickets` | `TicketMentorAdminController#todos` |
| GET | `/api/v1/admin/trainees/{id}/emergency-request` | `EmergenciaAdminController#abierta` |
| POST | `/api/v1/admin/trainees/{id}/formacion` | `FormacionesAdminController#trasladar` |
| PUT | `/api/v1/admin/trainees/{id}/program-day` | `TraineeAdminController#setProgramDay` |
| GET | `/api/v1/admin/trainees/{traineeId}/habits` | `HabitosDeAprendizAdminController#habitosDe` |
| GET | `/api/v1/admin/trainees/{traineeId}/notas` | `NotasAdministrativasController#notas` |
| GET | `/api/v1/admin/trainees/{traineeId}/semaforo` | `SemaforoAdministrativoController#detalle` |
| GET | `/api/v1/admin/trainees/{traineeId}/weekly-progress` | `SemanaAdministrativaController#semana` |
| POST | `/api/v1/admin/users/{id}/account-deletion/recover` | `EliminacionDeCuentasAdminController#recuperar` |
| GET | `/api/v1/admin/users/{id}/formaciones` | `FormacionesAdminController#deUnaPersona` |
| PUT | `/api/v1/admin/users/{id}/formaciones` | `FormacionesAdminController#asignarAlPersonal` |
| GET | `/api/v1/admin/wall-categories` | `WallCategoryAdminController#listar` |
| POST | `/api/v1/admin/wall-categories` | `WallCategoryAdminController#crear` |
| POST | `/api/v1/admin/wall-categories/reorder` | `WallCategoryAdminController#reordenar` |
| DELETE | `/api/v1/admin/wall-categories/{key}` | `WallCategoryAdminController#eliminar` |
| PATCH | `/api/v1/admin/wall-categories/{key}` | `WallCategoryAdminController#actualizar` |
| GET | `/api/v1/admin/whatsapp/estado` | `EstadoDeWhatsAppController#estado` |
| GET | `/api/v1/analisis-80-20` | `Analisis8020Controller#analisis` |
| GET | `/api/v1/audio-therapy/status` | `AudioTherapyController#status` |
| POST | `/api/v1/auth/logout` | `AutenticacionController#logout` |
| POST | `/api/v1/auth/password/forgot` | `ResetContrasenaPorCodigoController#solicitarCodigo` |
| POST | `/api/v1/auth/password/reset-confirm` | `AutenticacionController#confirmarResetContrasena` |
| POST | `/api/v1/auth/password/reset-request` | `AutenticacionController#solicitarResetContrasena` |
| POST | `/api/v1/auth/social` | `AutenticacionController#loginSocial` |
| POST | `/api/v1/auth/social/complete` | `AutenticacionController#completarRegistroSocial` |
| POST | `/api/v1/auth/social/link` | `AutenticacionController#vincularIdentidadSocial` |
| GET | `/api/v1/calendar/audience/options` | `AudienciaController#opciones` |
| GET | `/api/v1/calendar/audience/people` | `AudienciaController#personas` |
| POST | `/api/v1/calendar/audience/preview` | `AudienciaController#vistaPrevia` |
| POST | `/api/v1/calendar/events` | `EventoController#crear` |
| GET | `/api/v1/calendar/events/meet/status` | `EventoController#disponibilidadDeMeet` |
| DELETE | `/api/v1/calendar/events/{id}` | `EventoController#eliminar` |
| PUT | `/api/v1/calendar/events/{id}` | `EventoController#actualizar` |
| POST | `/api/v1/calendar/events/{id}/cancel-from` | `EventoController#cancelarDesde` |
| POST | `/api/v1/calendar/events/{id}/cancel-occurrence` | `EventoController#cancelarOcurrencia` |
| POST | `/api/v1/calendar/events/{id}/meet/retry` | `EventoController#reintentarMeet` |
| POST | `/api/v1/calendar/events/{id}/meet/transcripciones/{fecha}/diagnostico` | `TranscripcionesDeMeetController#diagnosticar` |
| POST | `/api/v1/calendar/events/{id}/portada/confirm` | `EventoController#confirmarPortada` |
| POST | `/api/v1/calendar/events/{id}/portada/upload-url` | `EventoController#solicitarUrlPortada` |
| GET | `/api/v1/calendar/events/{id}/whatsapp` | `ResumenDeWhatsAppController#resumen` |
| POST | `/api/v1/chat/conversations/direct` | `ConversacionController#obtenerOCrearDirecta` |
| GET | `/api/v1/chat/conversations/global/members` | `ConversacionController#listarMiembrosGlobal` |
| PATCH | `/api/v1/chat/conversations/global/name` | `ConversacionController#renombrarGlobal` |
| POST | `/api/v1/chat/conversations/{conversationId}/media/upload-url` | `ChatMediaController#urlDeSubida` |
| POST | `/api/v1/chat/conversations/{conversationId}/messages/share-wall-post` | `MensajeController#compartirPublicacion` |
| POST | `/api/v1/chat/conversations/{id}/leave` | `ConversacionSoporteController#salir` |
| GET | `/api/v1/chat/members` | `MiembroController#listar` |
| GET | `/api/v1/classroom/clase-diaria` | `ClaseDiariaController#claseDeHoy` |
| POST | `/api/v1/classroom/clase-diaria` | `ClaseDiariaController#completar` |
| GET | `/api/v1/community/rules` | `NormasDeLaComunidadController#vigentes` |
| POST | `/api/v1/community/rules/accept` | `NormasDeLaComunidadController#aceptar` |
| GET | `/api/v1/cursos` | `CursoController#misCursos` |
| GET | `/api/v1/cursos/bloqueados` | `CursoController#bloqueados` |
| GET | `/api/v1/cursos/{id}` | `CursoController#detalle` |
| GET | `/api/v1/cursos/{id}/preview` | `CursoController#preview` |
| GET | `/api/v1/cursos/{id}/secciones` | `CursoController#secciones` |
| GET | `/api/v1/diagnostico/mio` | `DiagnosticoDeLaPersonaController#abrir` |
| GET | `/api/v1/diagnostico/mio/estado` | `DiagnosticoDeLaPersonaController#estado` |
| GET | `/api/v1/diagnostico/mio/lectura` | `DiagnosticoDeLaPersonaController#lectura` |
| PUT | `/api/v1/diagnostico/mio/respuestas` | `DiagnosticoDeLaPersonaController#guardar` |
| GET | `/api/v1/diagnostico/mio/resumen` | `DiagnosticoDeLaPersonaController#resumen` |
| POST | `/api/v1/diagnostico/mio/terminar` | `DiagnosticoDeLaPersonaController#terminar` |
| GET | `/api/v1/enforcer-events` | `VerdugoController#listar` |
| POST | `/api/v1/enforcer-events` | `VerdugoController#registrar` |
| GET | `/api/v1/espejo-sombra` | `EspejoSombraController#listar` |
| GET | `/api/v1/espejo-sombra/{id}` | `EspejoSombraController#porId` |
| GET | `/api/v1/habit-categories` | `CategoriasDeHabitoController#listar` |
| GET | `/api/v1/habit-preferences` | `HabitPreferenceController#consultar` |
| GET | `/api/v1/habit-preferences/week-repeat` | `RepetirSemanaController#ofrecer` |
| POST | `/api/v1/habit-preferences/week-repeat` | `RepetirSemanaController#repetir` |
| DELETE | `/api/v1/habit-preferences/weeks/{weekStart}` | `RepetirSemanaController#deshacer` |
| PATCH | `/api/v1/habit-preferences/{habitId}` | `HabitPreferenceController#editar` |
| PUT | `/api/v1/habit-preferences/{habitId}/alarm` | `HabitPreferenceController#fijarAlarma` |
| PATCH | `/api/v1/habit-preferences/{habitId}/days/{date}` | `HabitPreferenceController#cambiarEstadoDelDia` |
| DELETE | `/api/v1/habit-preferences/{habitId}/week` | `PlanDeLaSemanaController#volverAlPlanDeSiempre` |
| GET | `/api/v1/habit-preferences/{habitId}/week` | `PlanDeLaSemanaController#consultar` |
| PUT | `/api/v1/habit-preferences/{habitId}/week` | `PlanDeLaSemanaController#guardar` |
| GET | `/api/v1/habit-preferences/{habitId}/weekdays` | `HabitPreferenceController#consultarSemana` |
| DELETE | `/api/v1/habit-preferences/{habitId}/weekdays/{weekday}` | `HabitPreferenceController#quitarDiaDeLaSemana` |
| PUT | `/api/v1/habit-preferences/{habitId}/weekdays/{weekday}` | `HabitPreferenceController#fijarDiaDeLaSemana` |
| DELETE | `/api/v1/habit-preferences/{habitId}/weekdays/{weekday}/active` | `HabitPreferenceController#apagarDiaDeLaSemana` |
| PUT | `/api/v1/habit-preferences/{habitId}/weekdays/{weekday}/alarm` | `HabitPreferenceController#fijarAlarmaDelDia` |
| PUT | `/api/v1/habit-preferences/{habitId}/weekdays/{weekday}/reminder` | `HabitPreferenceController#fijarAvisoDelDia` |
| GET | `/api/v1/habit-tracks/day` | `HabitTrackController#deUnDiaCerrado` |
| POST | `/api/v1/habit-tracks/phone-free/break` | `RachaController#romper` |
| POST | `/api/v1/habit-tracks/phone-free/complete` | `RachaController#completar` |
| POST | `/api/v1/habit-tracks/phone-free/evidence/upload-url` | `RachaController#urlDeSubida` |
| GET | `/api/v1/habit-tracks/today` | `HabitTrackController#hoy` |
| GET | `/api/v1/habit-tracks/today/snapshot` | `HabitTrackController#diaConContexto` |
| POST | `/api/v1/habit-tracks/{id}/complete` | `HabitTrackController#completar` |
| POST | `/api/v1/habit-tracks/{id}/evidence` | `HabitTrackController#subirEvidencia` |
| POST | `/api/v1/habit-tracks/{id}/evidence/upload-url` | `HabitTrackController#urlDeSubidaEvidencia` |
| POST | `/api/v1/habit-tracks/{id}/phone-free/start` | `RachaController#iniciar` |
| POST | `/api/v1/habit-tracks/{id}/santuario/break` | `SantuarioController#romper` |
| POST | `/api/v1/habit-tracks/{id}/santuario/complete` | `SantuarioController#completar` |
| POST | `/api/v1/habit-tracks/{id}/santuario/start` | `SantuarioController#iniciar` |
| GET | `/api/v1/habit-unlocks` | `HabitUnlockController#consultar` |
| DELETE | `/api/v1/habit-unlocks/{habitId}` | `HabitUnlockController#quitar` |
| PATCH | `/api/v1/habit-unlocks/{habitId}` | `HabitUnlockController#cambiarEstado` |
| PUT | `/api/v1/habit-unlocks/{habitId}` | `HabitUnlockController#elegir` |
| GET | `/api/v1/habits` | `MisHabitosController#listar` |
| POST | `/api/v1/habits` | `MisHabitosController#crear` |
| DELETE | `/api/v1/habits/{habitId}/rename` | `HabitRenameController#quitar` |
| PUT | `/api/v1/habits/{habitId}/rename` | `HabitRenameController#renombrar` |
| GET | `/api/v1/home` | `HomeController#consultar` |
| GET | `/api/v1/integraciones/google/callback` | `RegresoDeGoogleController#regreso` |
| GET | `/api/v1/journal/today` | `JournalTodayController#hoy` |
| PUT | `/api/v1/journal/today` | `JournalTodayController#escribir` |
| GET | `/api/v1/leadership/groups/{groupId}/people/{personId}/analisis-80-20` | `AnalisisDeLaPersonaController#deUnGrupo` |
| GET | `/api/v1/leadership/groups/{groupId}/people/{personId}/carreras/{carreraId}/ruta` | `RutaDeCarreraDelLiderController#deUnGrupo` |
| GET | `/api/v1/leadership/groups/{groupId}/people/{personId}/cierres` | `CierresDeLaPersonaController#cierres` |
| GET | `/api/v1/leadership/groups/{groupId}/people/{personId}/diagnostico` | `DiagnosticoDeLaPersonaDelLiderController#deUnGrupo` |
| GET | `/api/v1/leadership/groups/{groupId}/people/{personId}/huecos` | `HuecosDeLaPersonaController#huecos` |
| GET | `/api/v1/leadership/groups/{groupId}/people/{personId}/week` | `CumplimientoDelLiderController#semana` |
| GET | `/api/v1/leadership/groups/{groupId}/semaforo` | `CumplimientoDelLiderController#grupo` |
| GET | `/api/v1/leadership/habits` | `HabitosDeTodosController#resumen` |
| GET | `/api/v1/leadership/habits/{habitId}/people` | `HabitosDeTodosController#personas` |
| GET | `/api/v1/leadership/mentors/por-resolver` | `LeadershipMentorsController#porResolver` |
| GET | `/api/v1/leadership/mentors/{mentorId}` | `LeadershipMentorsController#ficha` |
| POST | `/api/v1/leadership/mentors/{mentorId}/documento` | `DocumentosDelLiderController#deUnMentor` |
| GET | `/api/v1/leadership/mentors/{mentorId}/observations` | `LeadershipMentorsController#observaciones` |
| POST | `/api/v1/leadership/mentors/{mentorId}/observations` | `LeadershipMentorsController#registrar` |
| GET | `/api/v1/leadership/people/{personId}/analisis-80-20` | `AnalisisDeLaPersonaController#sinGrupo` |
| POST | `/api/v1/leadership/people/{personId}/avisar-al-mentor` | `AvisoAlMentorController#avisarAlMentor` |
| GET | `/api/v1/leadership/people/{personId}/carreras/{carreraId}/ruta` | `RutaDeCarreraDelLiderController#sinGrupo` |
| GET | `/api/v1/leadership/people/{personId}/cierres` | `PersonasDelProgramaController#cierres` |
| GET | `/api/v1/leadership/people/{personId}/diagnostico` | `DiagnosticoDeLaPersonaDelLiderController#sinGrupo` |
| GET | `/api/v1/leadership/people/{personId}/dias` | `LecturasDeLaFichaDelLiderController#dias` |
| POST | `/api/v1/leadership/people/{personId}/documento` | `DocumentosDelLiderController#deUnaPersona` |
| GET | `/api/v1/leadership/people/{personId}/huecos` | `PersonasDelProgramaController#huecos` |
| GET | `/api/v1/leadership/people/{personId}/notas` | `PersonasDelProgramaController#notas` |
| GET | `/api/v1/leadership/people/{personId}/objetivos` | `LecturasDeLaFichaDelLiderController#objetivos` |
| GET | `/api/v1/leadership/people/{personId}/semana` | `LecturasDeLaFichaDelLiderController#semana` |
| GET | `/api/v1/leadership/people/{personId}/week` | `PersonasDelProgramaController#semana` |
| GET | `/api/v1/leadership/report` | `LeadershipReportController#reporte` |
| POST | `/api/v1/leadership/report/documento` | `DocumentosDelLiderController#delMes` |
| POST | `/api/v1/leadership/tickets/{ticketId}/recordar` | `RecordatorioDeConsultaController#recordarAlMentor` |
| GET | `/api/v1/lecciones/{id}` | `LeccionController#leccion` |
| DELETE | `/api/v1/lecciones/{id}/complete` | `LeccionController#descompletar` |
| POST | `/api/v1/lecciones/{id}/complete` | `LeccionController#completar` |
| GET | `/api/v1/lecciones/{id}/preview` | `LeccionController#preview` |
| GET | `/api/v1/mapa-renacimiento` | `MapaRenacimientoController#consultar` |
| PUT | `/api/v1/mapa-renacimiento/acciones` | `MapaRenacimientoController#guardarAcciones` |
| POST | `/api/v1/mapa-renacimiento/completar` | `MapaRenacimientoController#completar` |
| PUT | `/api/v1/mapa-renacimiento/reemplazos` | `MapaRenacimientoController#guardarProtocolos` |
| GET | `/api/v1/me/blocks` | `BloqueosController#listar` |
| DELETE | `/api/v1/me/blocks/{userId}` | `BloqueosController#deshacer` |
| PUT | `/api/v1/me/blocks/{userId}` | `BloqueosController#bloquear` |
| GET | `/api/v1/me/caja` | `MiCajaController#ver` |
| PUT | `/api/v1/me/caja/destino` | `MiCajaController#cambiarDestino` |
| POST | `/api/v1/me/caja/recibida` | `MiCajaController#recibida` |
| GET | `/api/v1/me/cell` | `MiCelulaController#miCelula` |
| GET | `/api/v1/me/cell/members` | `MiCelulaController#miembros` |
| GET | `/api/v1/me/emergency-request` | `EmergenciaController#consultar` |
| POST | `/api/v1/me/emergency-request` | `EmergenciaController#pedir` |
| GET | `/api/v1/me/formacion` | `FormacionDeLaSesionController#miFormacion` |
| PUT | `/api/v1/me/formacion/activa` | `FormacionDeLaSesionController#elegirActiva` |
| GET | `/api/v1/me/recorrido` | `RecorridoDeBienvenidaController#leer` |
| PUT | `/api/v1/me/recorrido` | `RecorridoDeBienvenidaController#avanzar` |
| POST | `/api/v1/me/recorrido/terminar` | `RecorridoDeBienvenidaController#terminar` |
| GET | `/api/v1/me/semaforo` | `MiSemaforoController#consultar` |
| DELETE | `/api/v1/me/semaforo/pausa` | `MiSemaforoController#reanudar` |
| PUT | `/api/v1/me/semaforo/pausa` | `MiSemaforoController#pausar` |
| DELETE | `/api/v1/me/sobrenombre` | `MiSobrenombreController#quitar` |
| GET | `/api/v1/me/sobrenombre` | `MiSobrenombreController#leer` |
| PUT | `/api/v1/me/sobrenombre` | `MiSobrenombreController#elegir` |
| POST | `/api/v1/me/sobrenombre/descartar` | `MiSobrenombreController#descartar` |
| DELETE | `/api/v1/mentor/activate-tracking` | `ParticipacionProgramaController#deactivate` |
| GET | `/api/v1/mentor/activate-tracking` | `ParticipacionProgramaController#status` |
| GET | `/api/v1/mentor/groups/{groupId}/learners` | `AprendicesDelGrupoController#aprendices` |
| GET | `/api/v1/mentor/groups/{groupId}/learners/{userId}/analisis-80-20` | `AnalisisDelAlumnoController#analisis` |
| GET | `/api/v1/mentor/groups/{groupId}/learners/{userId}/cierres` | `CierreDelAlumnoController#cierres` |
| GET | `/api/v1/mentor/groups/{groupId}/learners/{userId}/diagnostico` | `DiagnosticoDelAlumnoController#diagnostico` |
| GET | `/api/v1/mentor/groups/{groupId}/learners/{userId}/dias` | `DiasDelAprendizController#dias` |
| GET | `/api/v1/mentor/groups/{groupId}/learners/{userId}/huecos` | `HuecosDelAlumnoController#huecos` |
| GET | `/api/v1/mentor/groups/{groupId}/learners/{userId}/notas` | `NotasDelAprendizController#notas` |
| POST | `/api/v1/mentor/groups/{groupId}/learners/{userId}/notas` | `NotasDelAprendizController#escribir` |
| PATCH | `/api/v1/mentor/groups/{groupId}/learners/{userId}/notas/{notaId}` | `NotasDelAprendizController#corregir` |
| GET | `/api/v1/mentor/groups/{groupId}/learners/{userId}/objetivos` | `ObjetivosDelAlumnoController#objetivos` |
| GET | `/api/v1/mentor/groups/{groupId}/learners/{userId}/progress` | `SeguimientoSemanalController#semana` |
| GET | `/api/v1/mentor/groups/{groupId}/learners/{userId}/semaforo` | `SemaforoDelMentorController#detalle` |
| GET | `/api/v1/mentor/groups/{groupId}/learners/{userId}/semana` | `SemanaDelAprendizController#semana` |
| GET | `/api/v1/mentor/groups/{groupId}/semaforo` | `SemaforoDelMentorController#tabla` |
| GET | `/api/v1/mentor/me/groups/history` | `HistorialDeGruposController#historial` |
| GET | `/api/v1/mentor/trainees/{aprendizId}/caja` | `CajaDelMentorController#estado` |
| GET | `/api/v1/notification-preferences` | `PreferenciaNotificacionController#consultar` |
| PATCH | `/api/v1/notification-preferences` | `PreferenciaNotificacionController#actualizar` |
| GET | `/api/v1/notifications` | `NotificacionController#listar` |
| PUT | `/api/v1/notifications/read-all` | `NotificacionController#marcarTodasLeidas` |
| PUT | `/api/v1/notifications/{id}/read` | `NotificacionController#marcarLeida` |
| GET | `/api/v1/onboarding/answers` | `RespuestaController#obtener` |
| POST | `/api/v1/onboarding/answers` | `RespuestaController#guardar` |
| POST | `/api/v1/onboarding/complete` | `EstadoOnboardingController#completar` |
| POST | `/api/v1/onboarding/master-goal/validation` | `MetaMaestraController#validar` |
| POST | `/api/v1/onboarding/media` | `MediaController#registrar` |
| POST | `/api/v1/onboarding/media/upload-url` | `MediaController#urlDeSubida` |
| POST | `/api/v1/onboarding/milestones` | `EstadoOnboardingController#aceptar` |
| GET | `/api/v1/onboarding/pact/signature` | `FirmaDelPactoController#firma` |
| GET | `/api/v1/onboarding/questionnaire` | `CuestionarioController#obtener` |
| GET | `/api/v1/onboarding/state` | `EstadoOnboardingController#obtener` |
| PUT | `/api/v1/onboarding/state` | `EstadoOnboardingController#avanzar` |
| GET | `/api/v1/onboarding/terms` | `TerminosController#mios` |
| GET | `/api/v1/onboarding/terms/accepted` | `TerminosController#aceptados` |
| PUT | `/api/v1/participants/{traineeId}/mentor` | `ParticipacionProgramaController#assignMentor` |
| GET | `/api/v1/phase-animals` | `AnimalesDeFaseController#ver` |
| DELETE | `/api/v1/phase-animals/{fase}/image` | `AnimalesDeFaseController#restaurarImagen` |
| POST | `/api/v1/phase-animals/{fase}/image/confirm` | `AnimalesDeFaseController#confirmar` |
| POST | `/api/v1/phase-animals/{fase}/image/upload-url` | `AnimalesDeFaseController#solicitarSubida` |
| PUT | `/api/v1/phase-animals/{fase}/name` | `AnimalesDeFaseController#cambiarNombre` |
| GET | `/api/v1/phase-contracts` | `ContratoController#listar` |
| POST | `/api/v1/phase-contracts` | `ContratoController#firmar` |
| GET | `/api/v1/phase-contracts/pending` | `ContratoController#pendiente` |
| POST | `/api/v1/phase-contracts/upload-url` | `ContratoController#urlDeSubida` |
| POST | `/api/v1/points/adjustments` | `PuntajeController#ajustarManualmente` |
| GET | `/api/v1/points/{participanteId}` | `PuntajeController#consultar` |
| GET | `/api/v1/profile/logros` | `LogrosController#logros` |
| POST | `/api/v1/push-tokens` | `TokenPushController#registrar` |
| POST | `/api/v1/push-tokens/alarmas-locales` | `TokenPushController#confirmarAlarmasLocales` |
| POST | `/api/v1/radar` | `RadarController#registrar` |
| GET | `/api/v1/radar/latest` | `RadarController#ultimo` |
| GET | `/api/v1/radar/mi-radar` | `RadarController#miRadar` |
| PUT | `/api/v1/radar/mi-radar` | `RadarController#configurarMiRadar` |
| GET | `/api/v1/ranking` | `RankingController#consultarAgregado` |
| DELETE | `/api/v1/renasia/memoria` | `MemoriaRenasiaController#borrarTodo` |
| GET | `/api/v1/renasia/memoria` | `MemoriaRenasiaController#ver` |
| DELETE | `/api/v1/renasia/memoria/recuerdos/{id}` | `MemoriaRenasiaController#borrarUno` |
| GET | `/api/v1/renasia/mensajes` | `RenasiaController#historial` |
| POST | `/api/v1/renasia/mensajes` | `RenasiaController#preguntar` |
| POST | `/api/v1/renasia/propuestas/{id}/cancelar` | `PropuestasRenasiaController#cancelar` |
| POST | `/api/v1/renasia/propuestas/{id}/confirmar` | `PropuestasRenasiaController#confirmar` |
| POST | `/api/v1/renasia/voz` | `VozRenasiaController#preparar` |
| POST | `/api/v1/reports` | `DenunciasController#denunciar` |
| GET | `/api/v1/reports/mine/status` | `DenunciasController#estado` |
| GET | `/api/v1/rocks` | `DashboardRocasController#dashboard` |
| GET | `/api/v1/rocks/day-closure` | `CierreDelDiaController#consultar` |
| PUT | `/api/v1/rocks/day-closure` | `CierreDelDiaController#cerrar` |
| GET | `/api/v1/rocks/master` | `RocaMaestraController#listar` |
| PUT | `/api/v1/rocks/master/{eje}` | `RocaMaestraController#definir` |
| GET | `/api/v1/rocks/monthly` | `RocaMensualController#listar` |
| GET | `/api/v1/rocks/monthly/plan` | `RocaMensualController#plan` |
| PUT | `/api/v1/rocks/monthly/{eje}/{numeroMes}` | `RocaMensualController#definir` |
| POST | `/api/v1/rocks/plan` | `RocaDiariaController#crear` |
| GET | `/api/v1/rocks/today` | `RocaDiariaController#hoy` |
| GET | `/api/v1/rocks/tomorrow` | `RocaDiariaController#manana` |
| GET | `/api/v1/rocks/upcoming` | `RocasAgendadasController#agendadas` |
| GET | `/api/v1/rocks/weekly` | `RocaSemanalController#listar` |
| POST | `/api/v1/rocks/weekly` | `RocaSemanalController#crear` |
| PATCH | `/api/v1/rocks/weekly/{id}` | `RocaSemanalController#editar` |
| PATCH | `/api/v1/rocks/weekly/{id}/review` | `RocaSemanalController#cerrar` |
| POST | `/api/v1/rocks/{id}/evidence` | `RocaDiariaController#completar` |
| POST | `/api/v1/rocks/{id}/evidence/upload-url` | `RocaDiariaController#urlDeSubida` |
| GET | `/api/v1/spirit-audio/status` | `EspirituController#status` |
| POST | `/api/v1/spirit-audio/submit` | `EspirituController#submit` |
| GET | `/api/v1/support-tickets` | `TicketSoporteController#misTickets` |
| POST | `/api/v1/support-tickets` | `TicketSoporteController#abrir` |
| POST | `/api/v1/support-tickets/attachments/upload-url` | `TicketSoporteController#solicitarUrlAdjunto` |
| GET | `/api/v1/testimonios` | `TestimonioController#listar` |
| POST | `/api/v1/testimonios` | `TestimonioController#crear` |
| GET | `/api/v1/tickets` | `TicketMentorController#propios` |
| POST | `/api/v1/tickets` | `TicketMentorController#abrir` |
| GET | `/api/v1/tickets/library` | `TicketMentorController#buscarEnBiblioteca` |
| POST | `/api/v1/tickets/{id}/answer` | `TicketMentorController#responder` |
| POST | `/api/v1/tickets/{id}/save-to-library` | `TicketMentorController#guardarEnBiblioteca` |
| GET | `/api/v1/users/me/account-deletion` | `EliminarMiCuentaController#comoConfirmar` |
| POST | `/api/v1/users/me/account-deletion` | `EliminarMiCuentaController#cerrar` |
| POST | `/api/v1/users/me/account-deletion/code` | `EliminarMiCuentaController#enviarCodigo` |
| PATCH | `/api/v1/users/me/avatar` | `UserController#confirmarAvatar` |
| POST | `/api/v1/users/me/avatar/upload-url` | `UserController#urlDeSubidaAvatar` |
| PATCH | `/api/v1/users/me/trainee-profile` | `ParticipacionProgramaController#updateTraineeProfile` |
| PATCH | `/api/v1/users/{mentorId}/mentor-profile` | `MentorProfileController#update` |
| PATCH | `/api/v1/users/{mentorId}/mentor-profile/operational-status` | `MentorProfileController#setOperationalStatus` |
| GET | `/api/v1/wall/categories` | `WallCategoryController#listar` |
| GET | `/api/v1/wall/hidden` | `WallController#hidden` |
| GET | `/api/v1/wall/latest-author` | `WallController#latestAuthor` |
| GET | `/api/v1/wall/mine` | `WallController#mine` |
| DELETE | `/api/v1/wall/{id}` | `WallController#ocultar` |
| GET | `/api/v1/wall/{id}` | `PublicacionDelMuroController#publicacion` |
| PATCH | `/api/v1/wall/{id}` | `WallController#actualizar` |
| DELETE | `/api/v1/wall/{id}/permanent` | `WallController#eliminarPermanente` |
| POST | `/api/v1/wall/{id}/react` | `WallController#reaccionar` |
| GET | `/api/v1/wall/{id}/reactions` | `WallController#reacciones` |
| POST | `/api/v1/wall/{id}/restore` | `WallController#restaurar` |
| GET | `/api/v1/wall/{postId}/comments` | `WallCommentController#listar` |
| POST | `/api/v1/wall/{postId}/comments` | `WallCommentController#crear` |
| DELETE | `/api/v1/wall/{postId}/comments/{commentId}` | `WallCommentController#eliminar` |
| PATCH | `/api/v1/wall/{postId}/comments/{commentId}` | `WallCommentController#actualizar` |
| PUT | `/api/v1/weekly-habit-days/{habitId}` | `WeeklyHabitDayController#elegir` |
| * | `/error` | `BasicErrorController#error` |
| GET | `/swagger-ui.html` | `SwaggerWelcomeWebMvc#redirectToUi` |
| GET | `/v3/api-docs.yaml` | `OpenApiWebMvcResource#openapiYaml` |
| GET | `/v3/api-docs/swagger-config` | `SwaggerConfigResource#openapiJson` |

## Sentencias fuera de una petición

No se atribuyen a ningún endpoint. Son sobre todo la preparación de datos de las pruebas (hilo `main`) y Flyway.

| Hilo | Sentencias |
|---|---|
