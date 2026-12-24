# Módulo `notifications` — bandeja, preferencias, tokens push

**Fecha:** 2026-08-24
**Ola:** 3 (adelantada — primer consumidor real de eventos de dominio Modulith, cierra el Lote 2 junto a `habits`/`rocks`)
**Documentos hermanos:** `CLAUDE.MD` (arquitectura y convenciones, §4.4 eventos de dominio) · [`MODULOS_A_AVANZAR.md`](MODULOS_A_AVANZAR.md) · [`PLAN_DE_MODULOS.md`](historial/PLAN_DE_MODULOS.md) §"5. `notifications`" (semilla) · [`MODULO_SUPPORT.md`](MODULO_SUPPORT.md)/[`MODULO_PHASECONTRACTS.md`](MODULO_PHASECONTRACTS.md) (patrón de eventos en `api/` y nombres en español) · [`MODULO_HABITS.md`](MODULO_HABITS.md)/[`MODULO_ROCKS.md`](MODULO_ROCKS.md) (los 4 eventos que este módulo consume, ya construidos y documentados ahí)

**Alcance:** bandeja de notificaciones persistida en servidor (`notificacion/`), preferencias por tipo (`preferencia/`) y tokens push móviles/Web (`tokenpush/`). Es la primera vez que la bandeja vive en el servidor en vez de ser local-por-dispositivo — señalado explícitamente en el encargo.

---

## 0. Paso 0 — reglas extraídas del código viejo (D-33)

Repo viejo clonado en `C:\Users\Usuario\Documents\Backend90dias\RenaserBack`. App RN clonada en `C:\Users\Usuario\Documents/renaser90 dias/RenaserPlayStoreCopy`. Citas archivo:línea contra esos clones.

### 0.1 `notifications/service.ts` — la bandeja y `emit()`

| Regla | Fuente |
|---|---|
| `emit()` **nunca lanza ni rechaza** — encola en un solo `try/catch` la consulta de preferencia Y el insert; si algo falla, se loguea y se traga. Es el contrato del que dependen sus llamantes (responder un ticket / mandar un mensaje no debe fallar porque falló la campana) | `service.ts:34-66` |
| `emit()` respeta `NotificationPreference`: sin fila para `(usuario, tipo)`, el default es **habilitada** — nunca se asume apagado por ausencia | `service.ts:57-60`, reutiliza `chat/repository.ts:findNotificationEnabled` |
| `emit()` se **awaitea** en los llamantes (a diferencia de los push de Expo, que van con `void`) — es un INSERT local, no una llamada HTTP lenta | `service.ts:48-55` |
| `listNotifications`: la bandeja del que llama, resuelta desde el JWT — sin parámetro que permita leer la de otro | `service.ts:70-82` |
| `markAsRead`: filtra por `(id, userId)` **dentro del propio UPDATE**, nunca "cargar y comparar después" — una notificación ajena y una inexistente devuelven **ambas 404**, a propósito (distinguirlas revelaría qué ids existen) | `service.ts:84-113` |
| `markAllAsRead`: idempotente, sin no leídas devuelve `{updated: 0}` y sigue siendo 200 | `service.ts:115-127` |

### 0.2 `notifications/repository.ts` — queries Prisma

| Regla | Fuente |
|---|---|
| Bandeja: últimos 90 días, tope 100, más nueva primero — **tope, no página**, no hay paginación acá | `repository.ts:22-31`, constantes en `schema.ts:13-14` |
| `markRead`: `updateMany({where: {id, userId, readAt: null}})` — el `userId` va en el WHERE del propio UPDATE (atomicidad ante carreras), `count` 0 puede significar "ya leída" o "no es tuya/no existe" | `repository.ts:44-50` |
| `existsForUser`: solo para distinguir esos dos casos de arriba (200 idempotente vs 404) sin exponer cuál | `repository.ts:52-60` |
| `markAllRead`: mismo patrón `updateMany` filtrado por `userId` | `repository.ts:62-69` |

### 0.3 `notifications/schema.ts` — el contrato JSON

```ts
// NOTIFICATIONS_MAX_AGE_DAYS = 90, NOTIFICATIONS_LIMIT = 100
type NotificationItem = { id, type, title, body, createdAt, readAt: string|null, route: string|null }
type NotificationsListResponse = { items: NotificationItem[] }
```

"Renombrar un campo rompe el badge de no leídos" (comentario literal del archivo) — se preservaron los 7 nombres de campo tal cual en `NotificacionResponse` (§2.3).

### 0.4 Preferencias — `profile/schema.ts` + `profile/service.ts` (P-02/P-03)

| Regla | Fuente |
|---|---|
| `ALL_NOTIFICATION_TYPES` fija el orden canónico y sirve para **completar con default `enabled:true`** los tipos sin fila propia | `profile/schema.ts:72-81`, `profile/service.ts:102-105` |
| `PATCH`: por cada item, si `enabled:true` **borra** la fila (vuelve al default), si `enabled:false` hace **upsert** de una fila con `enabled:false` — la tabla solo guarda desviaciones del default | `profile/service.ts:115-134` |
| Después de aplicar los cambios, `PATCH` devuelve el mismo shape que `GET` (recalculado) | `profile/service.ts:130` |

**Nota:** el enum viejo (`DAILY_HABIT_REMINDER`, `DAILY_ROCK_REMINDER`, `RADAR_CHECKIN_REMINDER`, `MENTOR_MESSAGE`, `SYSTEM_ANNOUNCEMENT`, `WEEKLY_SUMMARY`, `ACHIEVEMENT_UNLOCKED`, `PROGRAM_MILESTONE`, 8 valores) **no** es el mismo que `tipo_notificacion` de la BD nueva (13 valores, español) — la BD nueva ya agregó `MENSAJE_CHAT`, `TICKET_RESPONDIDO`, `TICKET_ABIERTO`, `SANTUARIO_ROTO`, `HABITO_PERSONAL_MODIFICADO`, que no existían en el repo viejo. Se usó el enum de la BD nueva tal cual (`V1__baseline_renaser.sql:84`), sin inventar ni recortar valores.

### 0.5 Tokens push — `chat/schema.ts` + `chat/repository.ts` + `push-tokens/route.ts`

| Regla | Fuente |
|---|---|
| `RegisterPushTokenInput`: `{token: string (1-300), platform?: 'ios'\|'android'\|null}` | `chat/schema.ts:81-85` |
| `upsertPushToken`: UPSERT por `token` (UNIQUE) — un token reinstalado/reasignado a otro usuario **reemplaza el dueño**, nunca duplica fila | `chat/repository.ts:407-413` |
| `POST /api/v1/push-tokens`: cualquier rol autenticado (`TRAINEE`,`MENTOR`,`MENTOR_LEAD`,`ADMIN`,`ALCHEMIST`) | `push-tokens/route.ts:19` |
| `sendExpoPushNotifications`: POST crudo a `https://exp.host/--/api/v2/push/send`, en lotes de 100 (límite de Expo), `sound:'default'`+`priority:'high'` obligatorios para que suene en iOS, **fire-and-forget** (`catch` que solo loguea `warn`, nunca propaga) | `chat/repository.ts:436-463` |

**`findNotificationEnabled`** (misma función que usa `emit()`, §0.1): `pref?.enabled ?? true` — confirmado literal, es la fuente de la regla "sin fila = habilitada" que pedía el encargo verificar.

### 0.6 App RN — `notifications/reconcile.ts`

Es el sistema de **notificaciones locales programadas** (`expo-notifications`, scheduling on-device: recordatorios de hábitos/rocas/radar con cadenas de escalación, límite de 64 pendientes en iOS, etc.) — **no** es un cliente de la bandeja del servidor ni de push server-to-device. No aporta contrato de API para este módulo; se documenta para que quede explícito que se revisó y que la bandeja server-side (`/api/v1/notifications`) es una pieza *nueva y separada* de ese sistema local, no un reemplazo de él.

### 0.7 Regla de negocio confirmada, no inventada

La instrucción del encargo pedía: *"si la preferencia existe y está explícitamente en `false`, no se emite; si no hay fila, se emite siempre"*. Verificado literal en `chat/repository.ts:findNotificationEnabled` (§0.5) y replicado 1:1 en `EmitirNotificacionUseCase`/`NotificacionService.emitir()` — no es una interpretación, es la regla real del repo viejo.

---

## 1. Qué se construyó

```
notifications/
├── package-info.java                          @ApplicationModule("Notifications")
├── domain/model/
│   ├── notificacion/    Notificacion, TipoNotificacion (13 valores, espejo BD)
│   ├── preferencia/     PreferenciaNotificacion (record, PK natural usuario+tipo)
│   └── tokenpush/       TokenPush, TokenPushId, PlataformaPush
├── application/
│   ├── ports/in/notificacion/    EmitirNotificacionUseCase, ListarNotificacionesUseCase,
│   │                              MarcarLeidaUseCase, MarcarTodasLeidasUseCase
│   ├── ports/in/preferencia/     GestionarPreferenciasUseCase
│   ├── ports/in/tokenpush/       RegistrarTokenPushUseCase
│   ├── ports/out/{notificacion,preferencia,tokenpush,push}/  Load/Save por agregado + PushPort
│   └── services/    NotificacionService, PreferenciaNotificacionService, TokenPushService
└── infrastructure/adapter/
    ├── in/rest/{notificacion,preferencia,tokenpush}/   3 controllers tontos, X-Actor-Id
    ├── in/event/    4 listeners @ApplicationModuleListener (uno por evento)
    ├── in/scheduler/   PurgaNotificacionesScheduler (>90 días)
    └── out/{persistence/{notificacion,preferencia,tokenpush}, push/WebPushAdapter}
```

Sin `api/` propio: `notifications` es un sumidero terminal — hoy ningún otro módulo necesita consumir nada suyo (a diferencia de `points`/`habits`/`rocks`, que sí publican eventos para que otros los escuchen). Si en el futuro otro módulo necesitara, por ejemplo, saber si una notificación fue leída, se agregaría entonces un `api/` con la proyección mínima — no se creó uno vacío "por si acaso" (mismo criterio anti-sobre-ingeniería de CLAUDE.MD §4.1).

`notificaciones`, `preferencias_notificacion` y `tokens_push` nacen en `V1__baseline_renaser.sql:1342-1370`; `V42__web_push.sql` agrega el literal `WEB` al enum `renaser.plataforma_push` sin cambiar las filas existentes.

### 1.1 Dominio

- **`Notificacion`** (`domain/model/notificacion/`): agregado con `emitir()`/`rehydrate()`, `marcarLeida()` idempotente, `perteneceA()`. Constantes `RETENCION_DIAS=90`/`LIMITE_BANDEJA=100` (§0.3).
- **`TipoNotificacion`**: enum de 13 valores, espejo exacto de `tipo_notificacion` (Postgres). Nombres en español, mismo criterio que `support`/`phasecontracts`/`rocks` (`users` es la excepción histórica en inglés).
- **`PreferenciaNotificacion`** (`domain/model/preferencia/`): `record` (sin id propio, PK natural `usuario+tipo`), constante `DEFAULT_HABILITADA=true`.
- **`TokenPush`** (`domain/model/tokenpush/`): agregado con `registrar()`/`reasignar()`/`rehydrate()`.

### 1.2 Aplicación

- **`EmitirNotificacionUseCase`**: el único punto de entrada para crear una notificación — lo llaman los 4 listeners de `in/event/`. Comando self-validating (`EmitirNotificacionCommand`). Devuelve `Optional<Notificacion>` (vacío si la preferencia está explícitamente apagada).
- **`ListarNotificacionesUseCase`/`MarcarLeidaUseCase`/`MarcarTodasLeidasUseCase`**: autoservicio estricto — solo reciben `actorId`, sin parámetro para apuntar a otro usuario.
- **`GestionarPreferenciasUseCase`**: autoservicio por **firma** (§3, blindaje CLAUDE.MD §0.3) — `consultar`/`actualizar` solo reciben `actorId`, no hay forma de pasar un id de usuario objetivo distinto.
- **`RegistrarTokenPushUseCase`**: `usuarioId` sale siempre del actor resuelto (X-Actor-Id), nunca del body.
- **`NotificacionService`**: además de emitir/listar/marcar leída, intenta un push best-effort (§4) tras guardar la notificación — envuelto en `try/catch` para que un fallo del proveedor Web Push nunca tumbe la escritura en la bandeja, mismo criterio fire-and-forget que `chat/repository.ts:sendExpoPushNotifications` (§0.5).

### 1.3 Infraestructura

- **REST**: ver tabla de endpoints §2.
- **Eventos** (`in/event/`): 4 listeners, uno por evento, cada uno `@Component` package-private con un único método `@ApplicationModuleListener void on(XxxEvent event)`. Se optó por **uno por evento** (no un solo listener que dispatchee por tipo) para que cada uno declare su propio mapeo a `TipoNotificacion`/copy de forma explícita y testeable en aislamiento — encargo lo dejaba a criterio de diseño.
- **Persistencia**: JPA + mappers a mano (D-28, traducción explícita caso a caso, nunca `valueOf` "mágico" por nombre — mismo criterio que `support`/`points` aunque los valores coincidan textualmente). `PreferenciaNotificacionJpaEntity` usa `@IdClass` (mismo patrón que `HistorialCoherenciaJpaEntity` de `points`) para su PK compuesta `(usuario_id, tipo)`.
- **Push** (`out/push/WebPushAdapter`): entrega suscripciones de navegador con VAPID y serializa un payload mínimo (`title`, `body`, `data.url`) y lo manda con `Urgency: high` y, si el aviso es «a una hora», con un TTL que termina a esa hora (§10.4). Filtra `WEB` y deja intactos los tokens `IOS`/`ANDROID` para el adaptador nativo. Sin claves VAPID configuradas hace *no-op* seguro y deja un warning; una respuesta 4xx/5xx o un endpoint vencido tampoco revierte la notificación de la bandeja.
- **Scheduler** (`PurgaNotificacionesScheduler`): cron diario 04:30 UTC, purga filas de más de 90 días. Reutiliza `@EnableScheduling` global ya declarado por `points.PointsSchedulingConfig` — no lo repite (mismo criterio documentado en `rocks.VerdugoIgnoradoScheduler`).

---

## 2. Endpoints construidos

Actor resuelto por header `X-Actor-Id` (temporal, D-29 de `users`, sin autenticación real por B-2 — mismo patrón que `points`/`phasecontracts`/`support`/`habits`/`rocks`). Autoservicio estricto en los tres controllers: nunca la bandeja/preferencias/token de otro.

### 2.1 Bandeja (`NotificacionController` — `/api/v1/notifications`)

| Método | Ruta | Repo viejo | Devuelve |
|---|---|---|---|
| GET | `/api/v1/notifications` | `GET /notifications` (preservado) | 200, `{items: [...]}` |
| PUT | `/api/v1/notifications/{id}/read` | `PUT /notifications/:id/read` (preservado) | 200, `{id, readAt}`; 404 si ajena/inexistente |
| PUT | `/api/v1/notifications/read-all` | `PUT /notifications/read-all` (preservado) | 200, `{updated}` |

### 2.2 Preferencias (`PreferenciaNotificacionController` — `/api/v1/notification-preferences`)

| Método | Ruta | Repo viejo | Devuelve |
|---|---|---|---|
| GET | `/api/v1/notification-preferences` | `GET .../notification-preferences` (P-02, preservado) | 200, `{preferences: [{type, enabled}, ...]}` (13 tipos completos) |
| PATCH | `/api/v1/notification-preferences` | `PATCH .../notification-preferences` (P-03, preservado) | 200, mismo shape que GET, recalculado |

### 2.3 Tokens push (`TokenPushController` — `/api/v1/push-tokens`)

| Método | Ruta | Repo viejo | Devuelve |
|---|---|---|---|
| POST | `/api/v1/push-tokens` | `POST /push-tokens` (CHAT-07, preservado) | 200, `{id}`; `platform` admite `IOS`, `ANDROID` y `WEB` |
| POST | `/api/v1/push-tokens/alarmas-locales` | — (nuevo, D-217) | 200, `{confirmadasEn}`; body `{token}`; 404 si el token no existe o es de otra persona; `USE_APP`, 403 sin sesión o con la cuenta suspendida. Ver §10.4 |

### 2.4 Rupturas de contrato conocidas y heredadas (documentadas, no inventadas — mismo criterio que `docs/MODULO_PHASECONTRACTS.md` §4)

- **`NotificacionResponse.id`** pasa de `string` (cuid de Prisma) a `number` (bigint IDENTITY de Postgres) — el nombre del campo se preserva, el tipo JSON cambia.
- **`NotificacionResponse.type`** viaja en **español** (`TipoNotificacion` de la BD nueva: `SANTUARIO_ROTO`, `LOGRO_DESBLOQUEADO`...) — el repo viejo lo devolvía en inglés (`ACHIEVEMENT_UNLOCKED`...). Además la BD nueva tiene 13 valores contra los 8 del repo viejo (§0.4).
- **`RegistrarTokenPushRequest.platform`** ahora espera el literal Postgres en **MAYÚSCULAS** (`"IOS"`/`"ANDROID"`/`"WEB"`) — el repo viejo aceptaba minúsculas (`"ios"`/`"android"`). El controller normaliza con `toUpperCase()` antes de resolver el enum, pero un valor ya en mayúsculas es lo que realmente se espera; documentado en el javadoc de `RegistrarTokenPushRequest`.

Ninguna de las tres se puede evitar sin reintroducir el problema que la migración a la BD nueva ya resolvió (vocabulario en español, PK bigint) — coordinar con la app antes de liberar, igual que `phasecontracts` documentó para su propio caso de `fase`.

---

## 3. Autoservicio de preferencias — cómo se blindó (CLAUDE.MD §0.3)

`GestionarPreferenciasUseCase.consultar(UserId actorId)` y `.actualizar(ActualizarPreferenciasCommand)` **solo reciben el actor**. `ActualizarPreferenciasCommand` tiene exactamente dos componentes (`actorId`, `preferencias`) — no existe un segundo id de usuario que un cliente malicioso pudiera setear para tocar las preferencias de otro. El blindaje es de **firma**, no un `if` en runtime: es imposible construir un comando que apunte a otro usuario, mismo principio que el `role` ausente en `SubmitAccountRequestCommand` de `users` (CLAUDE.MD §5.3.3).

`PreferenciaNotificacionServiceTest` tiene un test de reflexión (`elComandoNoTieneCampoDeUsuarioObjetivoAparteDelActor`) que falla si algún día se agrega un campo que rompa esta garantía, más un test funcional (`esAutoservicioPorConstruccion`) que confirma que las preferencias de dos actores nunca se mezclan.

---

## 4. La prueba de punta a punta del outbox de Spring Modulith

Es el objetivo central de este módulo (encargo, primer consumidor real de eventos de dominio). `NotificationsEventOutboxIT` (`@SpringBootTest` + Testcontainers):

1. Inserta un usuario prerrequisito con `JdbcTemplate` (mismo patrón que `points.AjustePuntosPersistenceAdapterTest`).
2. Publica el evento **real** (importado directamente de `habits.api.SantuarioRotoEvent`/`rocks.api.RocaCompletadaEvent`, sin duplicar el tipo) a través de `TransactionalEventPublisherTestHelper` — un `@Component` de test con un método `@Transactional` que solo llama a `ApplicationEventPublisher.publishEvent(event)`. Esto es necesario porque `@ApplicationModuleListener` corre en fase `AFTER_COMMIT`: si el test publicara el evento desde un método marcado `@Transactional` de Spring Test (que se revierte al final), el commit nunca ocurriría y el listener jamás se dispararía.
3. Hace **poll manual** (sin Awaitility, no está en el `pom.xml`) contra `renaser.notificaciones` cada 200ms hasta 8s, esperando la fila.
4. Verifica que el `tipo` guardado sea el esperado (`SANTUARIO_ROTO`/`HITO_PROGRAMA`).

**Qué prueba esto y qué NO prueba** (documentado en el javadoc de la clase, para que quede explícito): prueba que un evento publicado con `ApplicationEventPublisher` llega al `@ApplicationModuleListener` de este módulo, pasa por `EmitirNotificacionUseCase` y queda persistido — el circuito completo del outbox (tabla `event_publication` que aporta `spring-modulith-events-jpa` vía su propia migración Flyway en el classpath, reintento, entrega async post-commit). **NO** reverifica que `habits`/`rocks` disparen estos eventos en sus propios casos de uso reales — eso es responsabilidad de sus propios tests, ya documentada en `docs/MODULO_HABITS.md`/`docs/MODULO_ROCKS.md`. Importar el evento desde otro módulo para publicarlo a mano en un test es arquitectónicamente seguro porque `habits.api`/`rocks.api` son paquetes `@NamedInterface`, no fugan tipos internos.

Se cubrieron 2 de los 4 eventos con esta IT completa (uno por módulo de origen, `habits` y `rocks`, ya que el mecanismo de outbox es el mismo para los cuatro) más los 4 con un test unitario Mockito por listener (`HabitoCompletadoNotificationListenerTest`, `RachaCompletadaNotificationListenerTest`, `SantuarioRotoNotificationListenerTest`, `RocaCompletadaNotificationListenerTest`) que confirma, sin contexto Spring, que cada uno traduce su evento al `EmitirNotificacionCommand` correcto.

---

## 5. Decisiones propias de este módulo (prefijo `DN-`, no pisa el contador `D-N` global)

| # | Decisión | Razonamiento |
|---|---|---|
| DN-1 | Mapeo evento→`TipoNotificacion`: `HabitoCompletadoEvent`→`LOGRO_DESBLOQUEADO`, `RachaCompletadaEvent`→`LOGRO_DESBLOQUEADO`, `SantuarioRotoEvent`→`SANTUARIO_ROTO` (único match 1:1 exacto), `RocaCompletadaEvent`→`HITO_PROGRAMA` | El repo viejo **nunca** notificaba la finalización de un hábito/roca/racha (verificado: solo `tickets`/`chat`/`personal-habits`/`post-program` llamaban a `emit()`, §0.1-0.5) — no hay precedente ni un tipo de `TipoNotificacion` dedicado a "hábito completado" en el baseline. Se siguió la instrucción literal del encargo ("emitir siempre salvo preferencia explícita en false", sin dejar la puerta abierta a "no emitir") y se eligió la aproximación más razonable disponible en el enum de 13 valores — **no confirmada por negocio**, ver pregunta abierta §7.1. Riesgo real explícito: `HabitoCompletadoEvent` puede disparar varias notificaciones por día por participante (ruido) |
| DN-2 | `PreferenciaNotificacionService.actualizar()` siempre hace `upsert`, nunca borra la fila cuando `enabled` vuelve a `true` (a diferencia de `profile/service.ts:patchNotificationPreferences`, que borraba para "volver al default") | Simplificación segura: la tabla nueva (`preferencias_notificacion.habilitada boolean NOT NULL DEFAULT true`) lee exactamente igual con o sin fila cuando el valor es `true` — la única razón del borrado viejo era mantener la tabla chica, no una regla de negocio. Guardar la fila explícita no cambia ningún comportamiento observable |
| DN-3 | `EmitirNotificacionUseCase` también intenta un push best-effort (vía `LoadTokenPushPort`+`PushPort`) inmediatamente después de guardar la notificación | El repo viejo separaba completamente "guardar en bandeja" (`notifications/service.ts:emit`) de "mandar push" (`chat/repository.ts:sendExpoPushNotifications`, llamado aparte solo desde `chat`) — nunca desde el mismo punto de entrada. Se decidió unificarlo acá porque `EmitirNotificacionUseCase` es ahora el único punto de entrada para "avisarle algo a un usuario", y separar el push obligaría a cada listener a resolver tokens por su cuenta. Envuelto en `try/catch` (nunca tumba la escritura), documentado como extensión propia sobre el contrato viejo, no como 1:1 |
| DN-4 | Sin paquete `api/` propio | `notifications` es sumidero terminal — nadie más lo consume hoy. Se sigue el criterio anti-sobre-ingeniería de CLAUDE.MD §4.1 (no crear infraestructura "por si acaso") |
| DN-5 | El E2E del outbox usa un `@Component` de test (`TransactionalEventPublisherTestHelper`) en el mismo paquete que los listeners de producción | Riesgo no verificado: si `ApplicationModules.verify()` (`ArchitectureTest`) escanea también el classpath de test al construir sus módulos, podría tratar este componente como parte de la estructura del módulo `notifications` — no debería romper nada (es package-private, no fuga tipos, no importa nada de otro módulo salvo `shared.event.DomainEvent`), pero no se pudo confirmar corriendo Maven (regla del encargo) |
| DN-6 | `PATRON_DE_MALESTAR_REPETIDO` (V59, 2026-09-15) es un valor más de `tipo_notificacion` y le llega a **todos** los ADMIN/ALCHEMIST activos, resueltos por `ParticipacionProgramaFinder.usuariosActivosConRol` | Tercera vez que se toma la misma decisión (V46 `ACOMPANAMIENTO_ALUMNO`, V49 `GRUPO_POR_VENCER`) y por el mismo motivo: la bandeja, las preferencias, la deduplicación por `origen_evento_id` y la purga a 90 días ya existen y se reutilizan tal cual. Va a todos porque no hay un "dueño" del caso, igual que con los grupos por vencer. **Dos restricciones propias de este tipo**, que no aplican a ningún otro: el texto **no puede afirmar nada sobre la persona** (dice que se repitió un patrón que conviene mirar — no "crisis", no "riesgo") y **nunca lleva una palabra de lo que la persona escribió**, tampoco en el push, que sale con el mismo cuerpo. `PatronDeMalestarNotificationListenerTest` afirma las dos cosas. Origen del evento: `rag.api.PatronDeMalestarRepetidoEvent` (D-143 en `docs/MODULO_RAG.md`) |

---

## 6. Integración con `points`/`habits`/`rocks` — asíncrona, a propósito

A diferencia de `habits`→`points` y `rocks`→`points` (síncrono, misma transacción, CLAUDE.MD §9.1), `notifications` escucha los 4 eventos **de forma asíncrona vía outbox** (`@ApplicationModuleListener`). Es el diseño correcto para este caso: si la notificación falla, el hábito/roca/racha/santuario ya está confirmado — no hay razón de negocio para que un fallo de la campana revierta el progreso del aprendiz. Es exactamente el mismo criterio que ya aplicaba `notifications/service.ts:emit()` en el repo viejo (nunca lanza), llevado ahora al nivel de mecanismo (outbox con reintento) en vez de un `try/catch` manual.

---

## 7. Preguntas abiertas para el supervisor

> **Resuelto en parte 2026-09-26 (D-184).** El «hábito completado» sigue creando su fila `LOGRO_DESBLOQUEADO` en la bandeja, pero **ya no manda push** (E-303: la retroalimentación confirmó el ruido). Si el negocio prefiere no crear ni la fila, sigue valiendo lo de abajo.

1. **¿El mapeo de tipos de DN-1 es el correcto?** En particular, ¿debería `HabitoCompletadoEvent` generar una notificación por cada hábito completado (varias por día), o el negocio prefiere no notificar eso en absoluto (como hacía el repo viejo, que nunca lo notificaba)? Si la respuesta es "no notificar", el cambio es eliminar el llamado a `emitir()` de `HabitoCompletadoNotificationListener` (o dejarlo vacío documentando por qué), sin tocar el resto del módulo.
2. **¿Los roles permitidos en `/api/v1/notifications`, `/notification-preferences` y `/push-tokens` son correctos?** Hoy los tres son "cualquier autoservicio autenticado" (mismo criterio que `support` para tickets de soporte) — no hay gate de rol porque ninguno de los tres endpoints tiene una versión "para otro usuario". A confirmar si corresponde alguna restricción (ej. ¿un `SUSPENDED` debería seguir viendo su propia bandeja? Se asumió que sí, mismo criterio que `support` §0.2 "a suspended account can still reach support" — no confirmado para este módulo específicamente).
3. **DN-3 (push best-effort desde `EmitirNotificacionUseCase`):** se mantiene un solo punto de salida para bandeja y push. Web Push usa VAPID (`WEB_PUSH_VAPID_PUBLIC_KEY`, `WEB_PUSH_VAPID_PRIVATE_KEY`, `WEB_PUSH_VAPID_SUBJECT`); los tokens móviles siguen registrados y quedan para su adaptador nativo.
4. **Ruptura de contrato §2.4 (`type` en español, `id` numérico, `platform` en mayúsculas):** ¿coordinar con el equipo de la app RN antes de liberar este módulo, mismo protocolo que `phasecontracts`?

---

## 8. Estado de las pruebas

| Tipo | Archivo | Cubre |
|---|---|---|
| Unit dominio | `NotificacionTest` | `emitir()` rechaza título/cuerpo vacíos, `marcarLeida()` idempotente, `perteneceA()` |
| Unit dominio | `PreferenciaNotificacionTest` | construcción, default `true`, validación de nulos |
| Unit dominio | `TokenPushTest` | `registrar()` rechaza token vacío, acepta plataforma nula, `reasignar()` cambia dueño sin tocar el token |
| Unit servicio (Mockito) | `NotificacionServiceTest` | preferencia default/explícita true/false, fallo de push no tumba la emisión, ventana de `listar()` (90 días/100), `marcarLeida()` idempotente y 404 ajena/inexistente, `marcarTodas()` |
| Unit servicio (Mockito) | `PreferenciaNotificacionServiceTest` | completa con default, persiste cada item, **CLAUDE.MD §0.3**: autoservicio por construcción + test de reflexión del comando |
| Unit servicio (Mockito) | `TokenPushServiceTest` | construye el agregado y delega en el puerto de upsert |
| Unit listener (Mockito, sin Spring) | `HabitoCompletadoNotificationListenerTest`, `RachaCompletadaNotificationListenerTest`, `SantuarioRotoNotificationListenerTest`, `RocaCompletadaNotificationListenerTest` | cada uno traduce su evento al `EmitirNotificacionCommand` correcto (tipo, usuario, contenido) |
| Integración Testcontainers | `NotificacionPersistenceAdapterTest` | round-trip, traducción de los 13 tipos, ventana+límite de bandeja, `marcarLeida` atómico y aislado por usuario, `marcarTodasLeidas` idempotente, `purgarAnterioresA` |
| Integración Testcontainers | `PreferenciaNotificacionPersistenceAdapterTest` | sin fila → vacío, upsert inserta y luego actualiza la MISMA fila (no duplica), traducción de los 13 tipos |
| Integración Testcontainers | `TokenPushPersistenceAdapterTest` | upsert inserta nuevo, upsert con token ya existente reasigna sin duplicar fila, `tokensDe` trae todos los dispositivos de un usuario |
| Unit adaptador | `WebPushAdapterTest` | sin VAPID configurado no rompe la emisión y no intenta tocar el canal nativo |
| Unit adaptador | `WebPushAdapterVencimientoTest` | E-647: el TTL de Web Push termina a la hora del aviso (y no baja de 0), sin `venceEn` queda el de la librería, `Urgency: high` en todo aviso |
| Integración E2E (outbox) | `NotificationsEventOutboxIT` (+ `TransactionalEventPublisherTestHelper`) | §4 — publica `SantuarioRotoEvent`/`RocaCompletadaEvent` reales y confirma que llegan a la bandeja |

`./mvnw clean test` ejecutado el 2026-09-08: **2614 pruebas, 0 fallos, 0 errores, BUILD SUCCESS**. La suite levantó PostgreSQL/Redis con Testcontainers, aplicó V42 y pasó `ArchitectureTest`.

---

## 9. Estado / checklist DoD

- [x] `domain/` plano por agregado (`notificacion/`, `preferencia/`, `tokenpush/`), sin imports de Spring/JPA/Jackson
- [x] Tests unitarios de dominio sin Spring/Postgres
- [x] Casos de uso con comando self-validating (`EmitirNotificacionCommand`, `ActualizarPreferenciasCommand`, `RegistrarTokenPushCommand`)
- [x] Controller tonto: sin repositorios, sin `@Transactional`, sin reglas de negocio (3 controllers, todos verificados)
- [x] DTO de salida como proyección explícita (`NotificacionResponse`, `PreferenciasResponse`, `TokenPushResponse`)
- [x] Migración V42 aditiva: agrega `WEB` al enum sin alterar las tablas ni los tokens móviles existentes
- [x] Tests de integración con Testcontainers para los 3 agregados
- [x] **Test de integración E2E del outbox de Modulith** — el objetivo central del encargo (§4)
- [x] Pruebas de seguridad §0.3: `GestionarPreferenciasUseCase` autoservicio por construcción + test de reflexión (§3)
- [ ] Test de reflexión `@RequiresPermission`/`@PublicEndpoint` — no aplica, mecanismo no existe todavía (bloqueado por B-5/R-2 de `users`, igual que en todos los módulos construidos hasta ahora)
- [x] `ArchitectureTest` y suite completa ejecutados con Maven
- [x] `./mvnw clean test` — 2614 pruebas, 0 fallos, 0 errores
- [x] Avance documentado en este archivo y en `docs/BITACORA_ERRORES.md` (§8)
- [x] Bitácora de errores actualizada con E-163 (mapper Jackson 2 en Spring Boot 4)

**Honestidad de alcance:** todo lo pedido en el encargo está construido — los 3 agregados completos (dominio/aplicación/persistencia/REST), los 4 listeners de eventos con el mecanismo de outbox probado de punta a punta contra 2 de los 4 eventos reales (más los 4 cubiertos a nivel unitario), el scheduler de retención y el adaptador Web Push VAPID. Lo que queda para producción es cargar las variables VAPID en el backend y la clave pública en el bundle web; los tokens móviles siguen listos para su adaptador nativo.

## 10. Recordatorios de eventos y push de hábitos (2026-09-26, D-182 a D-184)

Ítems E-1, E-2 y E-3 de `docs/specs/RETROALIMENTACION_2026-09-26.md`.

### 10.1 Recordatorios de eventos (D-182, D-183, E-301)

- **`RecordatorioEventoNotificationListener`** consume `calendar.api.RecordatorioEventoDebidoEvent` y
  emite `RECORDATORIO_EVENTO` (valor nuevo del enum, **V70**; no es una tabla) con ruta
  `/eventos/{eventoId}`. Antes nadie escuchaba ese evento y todos los recordatorios se perdían.
- **Texto** (`domain/model/evento/AvisoDeEvento`): título = el del evento (el anuncio: «Nuevo
  evento: …»); cuerpo «Empieza en 10 min, a las 19:30.» (hasta 60 min antes), «Es hoy a las 05:30.»,
  «Es mañana a las 05:00.» o «Es el jueves 1 de octubre a las 19:30.». Hoy/mañana y la hora se
  calculan en la **zona del evento**, nunca en UTC (regla 02; probado con relojes entre 00:00 y
  05:00 UTC).

  > **Corregido 2026-09-27 (E-361).** El anuncio decía la hora en que se CREÓ el evento («Es el sábado 26 de
  > setiembre a las 20:02» de una clase del domingo a las 19:00): `calendar` mandaba la clave de la cola como
  > inicio. Ahora manda el inicio real (o el de la próxima ocurrencia de una serie); este texto no cambió.
- **Una vez, sin pérdidas:** clave `origen_evento_id = UUID.nameUUIDFromBytes("recordatorio-evento:" +
  recordatorioId)`, una por fila de `recordatorios_evento`. Una reentrega del outbox choca contra V16
  y no repite ni la fila ni el push. Si el listener falla, la publicación queda incompleta y se
  reintenta (ver `MODULO_CALENDAR.md` §4 para qué significa `enviado_en`).

  > **Corregido 2026-09-27 (E-360).** «Sin pérdidas» no era cierto hasta hoy, por dos lados. (1) El despacho
  > marcaba las filas después de publicar, con un UPDATE que vacía el contexto de persistencia y se llevaba las
  > publicaciones del outbox sin escribirlas: un aviso que fallaba no tenía nada que reintentar. (2) Este
  > listener, como todos, corría en un hilo nuevo por aviso y sin tope, y cada uno pedía dos conexiones (la suya
  > y la transacción propia del INSERT): 29 avisos juntos agotaron el pool de 20 y se perdieron 17. Ahora los
  > listeners corren en el ejecutor de eventos (`renaser.eventos.concurrencia` hilos, 4 por defecto;
  > `shared.infrastructure.async.EjecucionAsincronaConfig`) y la publicación se guarda de verdad.
  > `AvisosDeEventoEnMasaIT`: mil avisos del mismo minuto con el pool de producción llegan todos, la API sigue
  > consiguiendo conexión, y los que fallan se reintentan y llegan una vez.
- **Reintento tardío:** si la ocurrencia ya empezó cuando el listener corre, el recordatorio se
  descarta (diría «empieza en…» de algo que ya pasó). El anuncio de evento nuevo se manda igual.
- **«Voy» y alarma local (D-189):** si el evento trae `asistenciaConfirmada` y la persona tiene
  al menos un token `IOS`/`ANDROID` (`ConsultarAlarmaLocalUseCase`, `AlarmaLocalService`), el aviso
  se descarta: ni fila ni push, porque la app del teléfono ya le programó la alarma. Con solo web o
  sin tokens, sale normal. Se evalúa al entregar, con los tokens de ese momento (ver
  `MODULO_CALENDAR.md` §4.1).
- **Preferencias y suspendidos:** como todo lo demás, por `NotificacionService.emitir` — con
  `RECORDATORIO_EVENTO` apagado no se crea la fila; a una cuenta sin acceso vigente no le sale el
  push (la fila sí queda, E-38). El interruptor «Eventos y clases» de E-4 guarda este tipo.
- **App instalada:** la única lectura de la bandeja (`avisosApi.ts`) valida `type` como string
  abierto y filtra por `ACOMPANAMIENTO_ALUMNO`, así que el tipo nuevo no rompe nada; el toque sobre un
  push con ruta `/eventos/...` solo abre la app (no hay pantalla de eventos hasta E-5).
  `GET /api/v1/notification-preferences` devuelve un ítem más (`RECORDATORIO_EVENTO`).

### 10.2 A qué dispositivos se empuja (D-184, E-302, E-303)

`EmitirNotificacionUseCase` suma `emitir(command, EntregaPush)`; el `emitir(command)` de siempre es
`EntregaPush.TODOS`. La bandeja no cambia en ningún caso: `EntregaPush` solo decide el empujón.

| `EntregaPush` | Quién lo usa |
|---|---|
| `NINGUNO` | Logro por hábito completado (`HabitoCompletadoNotificationListener`, E-303); aviso de hábito con el recordatorio apagado |
| `RESPALDO_DE_ALARMA_LOCAL` | Aviso de **inicio** de un hábito con recordatorio: al navegador siempre; al teléfono si no confirmó sus alarmas en las últimas 26 h (D-217, §10.4) |
| `SOLO_NAVEGADOR` | Ninguna regla lo elige desde D-217; se conserva en el enum |
| `TODOS` | Todo lo demás, incluidos la racha sin celular y la roca completada (logros que sí merecen push) |

**Regla de los avisos de hábito** (`domain/model/habito/EntregaDelAvisoDeHabito`): el teléfono hace
sonar su alarma local; el push del servidor es el respaldo para lo que el teléfono no cubre.

1. `recordatorio_activo = false` → sin push (inicio y vencimiento). Queda la fila.
2. Inicio con recordatorio encendido y `minutos_recordatorio` elegido (es cuando la app programa la
   alarma en el dispositivo) → `RESPALDO_DE_ALARMA_LOCAL`: push a los tokens `WEB` y a los del teléfono
   que no confirmó sus alarmas en las últimas 26 h (§10.4).

   > **Corregido 2026-09-28 (D-217).** Decía «push solo a tokens `WEB`: el navegador no tiene alarma
   > local». Confiaba en que la alarma del teléfono seguía viva; cuando se perdía (app detenida,
   > reinstalación, teléfono nuevo) no llegaba ningún aviso (E-394).
3. Lo demás → push a todos: el vencimiento (la app no programa alarma para el plazo) y los hábitos
   nunca configurados (los dos avisos automáticos son pedido del dueño del 2026-09-05).

`habits` manda los dos datos en `AvisoHabitoDebidoEvent` (`recordatorioActivo`, `minutosRecordatorio`;
`null` = sin preferencia, o publicación anterior a D-184) y alinea la antelación del aviso de inicio con
la del recordatorio (`CalculadoraAvisosHabito.conRecordatorioDelAprendiz`, mínimo 5 min por el barrido).
El mensaje del acompañante en el chat (`rag.AvisoHabitoEnChatListener`) no cambia: el evento se sigue
publicando aunque el recordatorio esté apagado.

### 10.4 Respaldo de las alarmas locales y ruta del aviso (D-217, D-218, 2026-09-28)

**Confirmación.** `tokens_push.alarmas_confirmadas_en` (`V80`). La app la pone con
`POST /api/v1/push-tokens/alarmas-locales` después de dejar sus alarmas al día (re-armar, completar
cambios de hora con fecha, armar lo que el servidor sabe y el teléfono no) y solo si van a sonar a tiempo
(permiso de avisos y alarmas exactas; ver `ponerAlDiaLasAlarmas.ts` y `confirmacionDeAlarmas.ts` en la
app). `ConfirmarAlarmasLocalesUseCase` (en `TokenPushService`) marca solo si el token es de quien llama
(`UPDATE … WHERE token = ? AND usuario_id = ?`); si no, 404. El UPSERT de `POST /push-tokens` conserva la
confirmación con el mismo dueño y la borra si el token cambia de dueño (`TokenPush.reasignar` también).

**Entrega.** `EntregaPush.RESPALDO_DE_ALARMA_LOCAL.filtrar(tokens, ahora)`: `WEB` siempre; `ANDROID`,
`IOS` o sin plataforma solo si `!tieneAlarmasLocalesVigentes(ahora)` (nunca confirmó, o hace 26 h o
más: `TokenPush.VIGENCIA_CONFIRMACION_ALARMAS`). 26 h = un día más dos horas de margen para quien abre la
app a distinta hora. El APK anterior a D-217 nunca confirma: recibe el push, como antes de D-184.

| Caso | Alarma local | Push de inicio |
|---|---|---|
| Confirmó hace menos de 26 h | Sí | Solo navegador |
| Nunca confirmó (APK viejo) o hace 26 h o más | La que tenga | Navegador y teléfono (puede ser doble) |
| App detenida a la fuerza | Se borra hasta abrirla (E-394) | **Tampoco llega**: Android no entrega FCM a una app detenida. Lo cubre la guía de batería de la app |

**Ruta del aviso (D-218).** `AvisoHabitoDebidoEvent` suma `habitoId` y `categoriaHabito` (al final; en
eventos anteriores del outbox llegan `null`). `AvisoHabitoNotificationListener` pone
`rutaApp = /habitos/{habitoId}?dimension={categoria}` (inicio y vencimiento); sin `habitoId`, `null`
como antes. Expo la manda en `data.route` (la app abre Training en esa dimensión, esperando al Código
Renaser y al arranque guiado); Web Push en `data.url` (ver «Web» abajo).

**Prioridad alta (2026-09-28).** Todo push de Expo lleva `"priority":"high"` (`ExpoPushTransporte`): sin
ella Android lo entrega en lote y tarde con el teléfono en reposo (E-405). Llega con la app deslizada desde
recientes en un Android estándar; a una app **detenida a la fuerza** no le llega nada, con ninguna prioridad.

**Caduca a su hora (2026-10-28, E-645, issue #22).** El push de un aviso «a una hora» lleva `"expiration"`
(timestamp Unix, en **segundos**) en el cuerpo de Expo: pasado ese instante FCM/APNs lo descartan si no lo
entregaron. Antes no llevaba `expiration` ni `ttl` y el proveedor lo retenía hasta 4 semanas: con el teléfono sin
red o en reposo, «GIMNASIO: te toca a las 07:00» llegó pasadas las 8 (28/10). Qué caduca y cuándo:

| Aviso | `venceEn` | De dónde sale |
|---|---|---|
| Hábito, inicio | La hora del hábito | `AvisoDeHabito.venceEn()` (el `momento()` que ya decidía `yaNoSirve`) |
| Hábito, por vencer | El plazo de entrega | Igual |
| Recordatorio de evento | El inicio de la ocurrencia | `AvisoDeEvento.venceEn()` (el `inicio` que ya decidía `yaNoSirve`) |
| Anuncio de evento nuevo | — (no caduca) | Se manda aunque el evento ya haya empezado |
| Chat, logros, avisos manuales, todo lo demás | — (no caduca) | Su cuerpo JSON es el de siempre |

Una sola fuente por dominio: lo que el servidor descarta antes de emitir y lo que el proveedor descarta después
son el mismo instante. El instante viaja por `MensajePush.venceEn` (opcional, `null` = no caduca) y por una
sobrecarga más de `EmitirNotificacionUseCase.emitir(comando, entregaPush, etiqueta, venceEn)`, no por
`EmitirNotificacionCommand` (veintitantos llamadores), igual que la etiqueta de la spec 007. `ExpoPushTransporte`
manda `expiration` y no `ttl` (si se mandaran los dos, `ttl` gana).

> **Corregido 2026-10-28 (E-647, issue #26).** Esta sección terminaba así: «**Web Push no caduca todavía**: su TTL
> es relativo (segundos desde ahora) y `WebPushAdapter` no tiene el `Clock`; el navegador sigue con el TTL de 28
> días de la librería. Queda a la vista, no resuelto.» Ya caduca y sale con prioridad alta; ver el párrafo siguiente.

**Web Push caduca a su hora y sale con prioridad alta (2026-10-28, E-647, issue #26).** Un usuario con iPhone (la
web en Safari) recibía «Pastilla Renacer a las 7:00» hacia las 9: `new Notification(subscription, payload)` deja el
TTL de la librería (28 días) y ninguna cabecera `Urgency`, y el servicio de push guarda el aviso hasta entregarlo.
`WebPushAdapter` recibe el `Clock` y arma la notificación en `notificacionDe`:

- **`Urgency: high` en todo Web Push**, como `priority: "high"` en Expo (D-217).
- **`TTL` = los segundos que faltan para `MensajePush.venceEn()`**, redondeados hacia abajo y sin bajar de 0, para
  los mismos avisos de la tabla de arriba. Web Push no tiene un instante absoluto como el `expiration` de Expo, así
  que se calcula en cada intento: un reintento del `DespachadorPush` (250 ms, 750 ms) manda los segundos que
  faltan entonces. Sin `venceEn` (anuncios, chat, avisos manuales), el TTL de la librería, como siempre.
- **Un aviso que ya venció al enviarlo sale con TTL 0**: según RFC 8030 §5.2 el servicio de push no lo retiene;
  lo entrega al instante si el navegador está disponible y, si no, expira. No se omite el envío ni se agregó un
  estado a `ResultadoEnvioPush`: ninguno de los cuatro dice «no se mandó porque ya no servía» sin mentir.

`PushService` de la librería (5.1.2) manda las dos cabeceras: `prepareRequest` pone `TTL` siempre y `Urgency`
cuando la notificación la trae. No cambian el cuerpo del JSON, la validación del endpoint, la interpretación de la
respuesta ni VAPID. No hace falta APK ni tocar la web. Queda a la vista: con TTL 0 un aviso que vence entre la
comprobación del servidor y el envío puede llegar con un segundo de retraso, nunca guardado; y no se probó con un
iPhone.

**Web (D-218).** El service worker le manda `{tipo: 'renaser-abrir-aviso', ruta}` a la ventana abierta, o
abre una nueva en la ruta; la app abre lo mismo que en el teléfono (E-407).

**Web Push necesita BouncyCastle registrado (2026-10-29, E-650, issue #28).** `web-push` 5.1.2 pide sus claves y su
cifrado al proveedor `"BC"` y no lo registra (solo su `Cli`): con las llaves VAPID puestas, todo envío web habría
caído en `FALLO_TEMPORAL "no such provider: BC"`. `WebPushAdapter` lo registra al cargar la clase
(`registrarBouncyCastle()`: si falta, `Security.addProvider(new BouncyCastleProvider())`; idempotente, sin pisar uno
que ya esté y al final de la lista, para no mover los proveedores del JDK). `bcprov-jdk15on` 1.70 ya estaba en el
`pom.xml`. Prueba: `WebPushAdapterBouncyCastleTest` (parte de una JVM sin BC y arma un pedido con `preparePost`, sin
red). Es un paso previo a encender Web Push en producción (llaves VAPID, que carga el dueño).

Pruebas: `EntregaPushTest` (reloj a las 02:00 UTC), `TokenPushTest` (borde de 26 h, cambio de dueño),
`NotificacionServiceTest` (el teléfono sin confirmar recibe, el confirmado no), `TokenPushServiceTest`,
`TokenPushControllerTest` (200/400/404/403 y suspendida), `TokenPushPersistenceAdapterTest`,
`AvisoHabitoNotificationListenerTest` (rutas y caducidad), `ExpoPushTransporteCanalTest` (ruta con `?`),
`ExpoPushTransporteVencimientoTest` (`expiration` con y sin `venceEn`, en segundos, ejemplo exacto),
`WebPushAdapterVencimientoTest` (TTL exacto con `venceEn`, TTL 0 si ya venció, el de la librería sin `venceEn`,
`Urgency: high` siempre y las cabeceras que arma `PushService`),
`AvisoDeHabitoTest` / `AvisoDeEventoTest` (`venceEn`), `RecordatorioEventoNotificationListenerTest` (el
recordatorio caduca al inicio, el anuncio no) y `NotificacionServiceTest` (el `MensajePush` lleva el `venceEn`).

### 10.3 Canal de Android del push de Expo (D-188, E-9)

En Android 8+ el sonido y el silencio son del **canal**. Hasta D-188 el cuerpo que arma
`ExpoPushTransporte` no llevaba `channelId` y todo caía al canal por defecto: no se podían callar los
recordatorios de eventos sin callar el resto. Ahora el tipo del aviso viaja hasta el transporte
(`MensajePush`, que reemplaza los cuatro parámetros sueltos de `PushPort.enviar` y
`TransportePush.entregar`) y `CanalAndroidExpo` elige el canal. Solo para tokens `ANDROID`: en iOS el
campo no existe y no se manda.

| Tipo | `channelId` | Cuándo |
|---|---|---|
| `ACOMPANAMIENTO_ALUMNO` | `avisos-acompanamiento` | Solo con `renaser.notifications.expo-push.canal-de-acompanamiento=true` |
| `RECORDATORIO_EVENTO` | `recordatorios-eventos` | Solo con `renaser.notifications.expo-push.canales-de-recordatorios=true` |
| `RECORDATORIO_HABITO` | `recordatorios-habitos` | Solo con esa misma propiedad |
| Todo lo demás | (ninguno: canal por defecto) | — |

Los ids son los **base** que crea la app (`src/features/alarmas/sonidoDeAlarma.ts`, `CANAL_BASE`), sin
el sufijo `-campana`/`-vibrar` del sonido que la persona elige para sus alarmas locales. El de hábitos
conserva el id de siempre (`recordatorios-habitos`), el mismo del APK de producción.

**Las dos propiedades vienen apagadas.** Con las dos apagadas el cuerpo del mensaje de Expo es
idéntico al de antes de D-188, para todo tipo (lo afirma `ExpoPushTransporteCanalTest`): este cambio
no altera nada en producción hasta que alguien encienda una.

**Por qué la propiedad y por qué está apagada.** La documentación de Expo
(docs.expo.dev/push-notifications/sending-notifications, campo `channelId`, verificada el 2026-09-26)
dice: *«If an ID is specified but the corresponding channel does not exist on the device (that has not
yet been created by your app), the notification will not be displayed to the user.»* El código de
`expo-notifications` 57.0.17 dice otra cosa (`BaseNotificationBuilder.kt`: *«Channel '%s' doesn't
exists. Fallback to …»*, cae al canal `expo_notifications_fallback_notification_channel`), pero eso
solo cubre los mensajes que arma la librería, y no se probó en un teléfono. Ante la contradicción se
toma la lectura que no pierde avisos: **no se nombra un canal que el teléfono puede no tener.**

| Canal | APK en producción (sin `eventos-app`) | APK nuevo (`eventos-app`) |
|---|---|---|
| `avisos-acompanamiento` | Lo crea `pushNativo.ts` **antes** de pedir el token: todo Android con token lo tiene | Igual |
| `recordatorios-habitos` | Recién al programar la primera alarma local de un hábito | Al entrar (`AbridorDeEventos`) |
| `recordatorios-eventos` | Nunca | Al entrar (`AbridorDeEventos`) |

Encender `canales-de-recordatorios` cuando el APK nuevo sea el único en uso (la app no se actualiza
por aire). Hasta entonces los recordatorios de eventos y hábitos salen por el canal por defecto, como
antes de D-188.

**Por qué el de acompañamiento tiene su propia propiedad, también apagada.** Ese canal lo tienen todos
los teléfonos con token, así que no hay riesgo de aviso perdido; el riesgo es otro. La app lo crea con
importancia `DEFAULT` (suena, pero Android no lo muestra como banner emergente), y hoy el aviso cae al
canal por defecto, que puede ser `HIGH` (el de respaldo de `expo-notifications` lo es) y salir como
banner. Encenderlo podría quitarle el banner al mentor. No se verificó en un teléfono; antes de
encender `canal-de-acompanamiento` conviene probarlo, o subir la importancia del canal en la app.

Pruebas: `ExpoPushTransporteCanalTest` (cuerpo JSON por tipo, plataforma y propiedad).

---

## 11. Aviso de mensaje de chat (2026-09-29, D-221)

`MensajeDeChatNotificationListener` emite `MENSAJE_CHAT` por cada mensaje nuevo (destinatarios y nombres los
resuelve `chat.api.AvisosDeMensajesFinder`; texto en `RedaccionDelMensajeDeChat`). Pasa por `emitir`: preferencia,
deduplicación por `origenEventoId` = id del mensaje, push después del commit y sin push a una cuenta suspendida.
Push: `channelId: mensajes-chat` en Android (`canal-de-mensajes`, **encendido por defecto**; ver el javadoc de
`CanalAndroidExpo` sobre el APK viejo), y `tag`/`threadId` = `chat-<conversación>` (`EtiquetaDelAviso`) para que el
aviso nuevo reemplace al anterior del mismo chat; en web, `tag` en el payload. **No se ve en la campana**
(`TipoNotificacion.seVeEnLaCampana`) y se purga a los 7 días (`RETENCION_MENSAJES_CHAT_DIAS`). La purga nocturna
ahora tiene transacción (E-425).

## Auditoría de arquitectura (2026-08-28) — agente automático

Auditoría de solo lectura del código real bajo `src/main/java/com/renaser/os/notifications/`, contra las reglas de CLAUDE.md §5.1/§5.1.2/§5.4. No se ejecutó `./mvnw` (fuera de alcance del encargo). Alcance: 63 archivos `.java`, 1776 líneas totales.

**Resultado general: sin violaciones de arquitectura detectadas.** Es uno de los módulos más limpios auditados hasta ahora.

### 1. `domain/` (3 agregados: `notificacion/`, `preferencia/`, `tokenpush/`)

Correctamente organizado por agregado (regla §5.1.2 "subcarpeta por agregado, nunca por capa") — 3 agregados independientes, cada uno con su propia identidad y ciclo de vida:
- `domain/model/notificacion/`: `Notificacion.java` (83 líneas), `TipoNotificacion.java` (enum, 23 líneas)
- `domain/model/preferencia/`: `PreferenciaNotificacion.java` (record, 34 líneas)
- `domain/model/tokenpush/`: `TokenPush.java` (64 líneas), `PlataformaPush.java` (enum, 7 líneas), `TokenPushId.java` (record, 25 líneas)

Verificado: **cero imports** de `org.springframework.*` o `jakarta.persistence.*` en todo `domain/` (grep vacío). Lombok usado correctamente — solo `@Getter`/`@AllArgsConstructor(PRIVATE)`/`@EqualsAndHashCode(of="id")`/`@Accessors(fluent=true)` en `Notificacion.java` y `TokenPush.java`; nada de `@Data`/`@Setter`/`@NoArgsConstructor` público. `toString()` acotado sin PII (`Notificacion.java:80-82`, `TokenPush.java:61-63`) — cumple §5.4.5/§5.4.9. `domain/` no loguea (cero imports de `org.slf4j` ahí) — cumple §5.4.9.

Factory methods con nombre de intención (`emitir`, `rehydrate`, `registrar`, `reasignar`, `marcarLeida`) en vez de setters públicos; validación de invariantes vía `requireNotBlank`/`Objects.requireNonNull` en los factory methods, no en constructores Lombok — patrón correcto descrito en CLAUDE.md §5.4.5.

### 2. Listeners de evento (`infrastructure/adapter/in/event/`) — el foco del encargo

> **Actualizado 2026-09-25 (D-168).** Se suman tres listeners del semáforo de cumplimiento del aprendiz, todos con el tipo `RESUMEN_SEMANAL` (existía desde V1 sin emisor): `SemanaDelSemaforoCerradaNotificationListener` (a la persona), `ResumenSemanalDelGrupoNotificationListener` (al mentor) y `ResumenSemanalGeneralNotificationListener` (a cada MENTOR_LEAD, ADMIN y ALCHEMIST activo). Título y cuerpo **sin cifras ni nombres de personas**, porque `NotificacionService.intentarPush` manda los mismos textos en el push. El texto cambia según el caso (`notifications.domain.model.semaforo.RedaccionDelSemaforo`: con o sin registros, aprendices que necesitan apoyo, nadie con alertas, neutro), sin cifras ni colores; lo decidió el dueño el 2026-09-25 en vez de aprobar textos fijos.
>
> **Corregido 2026-09-15.** Este párrafo decía "los 4 listeners" y enumeraba solo esos cuatro; desde la auditoría se sumaron `AvisoHabitoNotificationListener`, `AvisoAcompanamientoNotificationListener`, `GrupoPorVencerNotificationListener` y `PatronDeMalestarNotificationListener`. La descripción de abajo sigue valiendo para todos: ninguno tiene lógica de negocio, `@Transactional` propio ni más de un caso de uso.

Los listeners originales (`HabitoCompletadoNotificationListener.java:28-42`, `RachaCompletadaNotificationListener.java:13-27`, `RocaCompletadaNotificationListener.java:13-26`, `SantuarioRotoNotificationListener.java:14-28`) son "adaptador tonto" de manual: cada uno usa `@ApplicationModuleListener`, reacciona a **un** evento con **una** llamada a `EmitirNotificacionUseCase.emitir(...)`, sin lógica de negocio embebida, sin `@Transactional` propio, sin orquestar más de un caso de uso. Ninguno supera 42 líneas.

Nota de diseño (no defecto de código, ya documentada como DN-1 en §7.1 de este mismo doc): 3 de los 4 eventos mapean a `TipoNotificacion.LOGRO_DESBLOQUEADO`/`HITO_PROGRAMA` por aproximación, sin tipo dedicado confirmado por negocio — riesgo de producto, no de arquitectura.

### 3. Adaptadores REST (`infrastructure/adapter/in/rest/`)

Los 3 controllers (`NotificacionController.java`, `PreferenciaNotificacionController.java`, `TokenPushController.java`) cumplen la regla de "controller tonto": sin inyección de repositorios ni puertos `out`, sin `@Transactional`, sin `if` de negocio, cada método invoca un único caso de uso vía puerto `in`. `PreferenciaNotificacionController.actualizar` (líneas 34-43) hace un `.map()` de DTO→`ItemPreferencia`, que es mapeo de frontera web permitido a mano (regla 6), no lógica de negocio.

DTOs de salida (`NotificacionResponse`, `PreferenciasResponse`, `TokenPushResponse`) son proyecciones explícitas escritas a mano, no serialización de entidad — cumple §5.4.1/§8.

### 4. Persistencia (`infrastructure/adapter/out/persistence/`)

Mapeo `JpaEntity ↔ dominio` escrito **a mano** (no MapStruct) en los 3 pares (`NotificacionPersistenceMapper`, `PreferenciaNotificacionPersistenceMapper`, `TokenPushPersistenceMapper`) — no es una violación (la regla dice "MapStruct SOLO ahí", no "MapStruct obligatorio ahí"), pero es una desviación de la guía de CLAUDE.md §5.4.5 que recomienda MapStruct justamente para este mapeo plano y repetitivo; los propios mappers documentan la razón (`PreferenciaNotificacionPersistenceMapper.java:9-10`: "traducción explícita caso a caso, nunca `valueOf` mágico"), así que parece deliberado, no un descuido.

`@Entity` con `@Data`/`@NoArgsConstructor`/`@AllArgsConstructor` correctamente confinado a `*JpaEntity.java` en `adapter/out/persistence/`, nunca en `domain/` — cumple §5.4.5.

`@Modifying @Query` en `SpringDataNotificacionRepository.java:25-37` (`marcarLeida`, `marcarTodasLeidas`, `deleteByCreadoEnBefore`) sin `clearAutomatically` — ya señalado como riesgo abierto por el propio doc (§8, DN-bullet sobre `@Modifying`), no es un hallazgo nuevo de esta auditoría.

### 5. Nombres y tamaños

- Sin nombres prohibidos: `grep -rniE "class .*(Util|Helper|Manager|Processor|Info)\b"` sobre todo el módulo → 0 resultados.
- Puertos nombrados por intención de negocio (`LoadNotificacionPort`, `SaveNotificacionPort`, `PushPort`, `UpsertTokenPushPort`, `LoadTokenPushPort`), nunca por tecnología — cumple §5.4.8.
- Archivo más grande: `NotificacionService.java` con 114 líneas (techo 300) y su método más largo, `emitir` (líneas 60-73), 14 líneas (techo 40). Ningún archivo ni método del módulo se acerca a los techos de CLAUDE.md §5.1.2/tabla de tamaños.
- `ActorNotificacionesGuard` (42 líneas) está correctamente extraído como servicio compartido por los 3 servicios del módulo, evitando duplicar el guard de actor tres veces — buen ejemplo de SRP/DIP.

### 6. Observación estructural (no defecto): convención `infrastructure/adapter/` vs. `adapter/`

El árbol real usa `notifications/infrastructure/adapter/{in,out}/...`, un nivel más anidado que el árbol de ejemplo en CLAUDE.md §5.1 (`habits/adapter/{in,out}/...`, sin `infrastructure/` intermedio). Se verificó que **los 14 módulos del repo** siguen esta misma convención `infrastructure/adapter/` de forma consistente (incluido `users`, el módulo de referencia) — es una convención de proyecto ya asentada, no una desviación introducida por `notifications`. No se marca como hallazgo porque no rompe la regla de dependencia (`domain/` sigue sin saber de `adapter/`), solo difiere del diagrama ilustrativo del documento madre.

### 7. `api/` — módulo sin paquete público propio

`notifications` no tiene paquete `api/` (a diferencia de los otros 13 módulos). Verificado que es correcto para su rol: `notifications` es mayormente consumidor de eventos de otros módulos (no expone casos de uso para que otros los llamen síncronamente) — la única implementación "hacia afuera" es `NotificacionesNoLeidasService implements NotificacionesNoLeidasFinder`, donde la interfaz vive en `points.api` (Dependency Inversion: `points` define el puerto, `notifications` lo implementa, evitando que `points` dependa de `notifications`). Ningún otro módulo importa `com.renaser.os.notifications.*` — confirmado por grep sobre todo `src/main/java`. No hace falta `api/` mientras esto no cambie.

## 12. Recordatorios de eventos por el chat y por WhatsApp (spec 041, D-322, 2026-11-04)

Además del aviso del teléfono (§10.1, que no cambia), el recordatorio de un evento llega **al chat de soporte** y **por WhatsApp** a quienes dijeron «Voy» (por ahora solo aprendices; todo es configuración, ver D-322). Dos *listeners* propios, uno por canal, cada uno con su publicación en el *outbox* (un fallo del chat no repite el WhatsApp):

- `RecordatorioEventoEnElChatListener` → `RecordatorioDeEventoEnElChatService` → `chat.api.RecordatorioDeEventoEnElChat` (mensaje del programa, firmado por la formación de la persona, sin segundo push, una vez por fila de la cola).
- `RecordatorioEventoPorWhatsAppListener` → `RecordatorioDeEventoPorWhatsAppService` → `EnvioDeWhatsAppPort` (adaptador `YCloudAdapter`). **Aparta la entrega antes de llamar** (`entregas_whatsapp`, V168), no reintenta, no lanza por fallas del proveedor, y sin configuración no hace nada.
- Webhook `POST /api/v1/webhooks/whatsapp` (`WebhookDeWhatsAppController`, firma `YCloud-Signature`): estados de entrega y la baja, que apaga la preferencia `RECORDATORIO_EVENTO_WHATSAPP` (V166, encendida de fábrica).
- `GET /api/v1/calendar/events/{id}/whatsapp`: conteos para Administración y Alquimista. Interruptor `eventos.whatsapp`, apagado de fábrica.
- `PurgaEntregasDeWhatsAppScheduler`: 12 meses. La tabla no guarda texto, número ni respuestas.

Quien filtra a quién (rol, audiencia `VOY`/`TODOS`, cuenta activa y no de prueba) es `DestinatarioDelMensajeDeEvento`, el mismo para los dos canales; la preferencia manda en cada uno (`RECORDATORIO_EVENTO` para el chat, `RECORDATORIO_EVENTO_WHATSAPP` para WhatsApp).

## 13. WhatsApp por AWS (spec 064, D-374, 2026-12-24)

`EnvioDeWhatsAppPort` tiene dos adaptadores y `renaser.whatsapp.proveedor` activa uno: `YCloudAdapter` (`ycloud`, por defecto) o `AwsSocialAdapter` (`aws`, `SendWhatsAppMessage` de AWS End User Messaging Social). La plantilla la arman los dos con `PlantillasDeWhatsApp`. Con `aws`: credenciales del rol de la instancia, cliente sin reintentos, sin aviso de saldo (`puedeQuedarseSinSaldo()` es falso) y causa `PERMISO` si al rol le falta el permiso.

**Límite:** los estados de entrega y las respuestas de AWS llegan por SNS y **no se atienden**: las entregas quedan en «aceptado» y el botón «No recibir más» no apaga la preferencia. El webhook de §12 es solo de YCloud. Pasos para activarlo: `docs/WHATSAPP_POR_AWS.md`.
