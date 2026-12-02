# Módulo `calendar` — Eventos, recurrencia, RSVP y recordatorios

**Fecha:** 2026-08-24
**Ola:** ver `docs/historial/PLAN_DE_MODULOS.md` — construido en paralelo con `academy` y `community`
**Documentos hermanos:** `CLAUDE.MD` (cómo) · `docs/MODULOS_A_AVANZAR.md` (qué y en qué orden) · `docs/MODULO_ROCKS.md`/`docs/MODULO_SUPPORT.md` (patrones replicados acá)

---

## 0. Estado

🔄 **Construido, sin ejecutar `./mvnw clean test` todavía** (regla del encargo: este agente no corre Maven — lo corre el supervisor).

Cambios de alcance durante la construcción, ambos por decisión del dueño del proyecto y con prioridad sobre el encargo original:

- **D-40 quedó ANULADA.** El encargo original pedía migrar `roles_destino_evento.rol_id smallint` a una columna enum nativa (`V5__calendar_roles_destino_evento.sql`). Se canceló: **la base de datos es inmutable en esta fase** (ver CL-1 en §5). No se creó ningún archivo de migración Flyway.
- **`niveles_membresia` sin seed.** Los niveles reales llegan en una migración de datos posterior, fuera de este módulo (ver CL-2 en §5).

---

## 1. Paso 0 — reglas extraídas del código viejo

Repo Next.js clonado en `C:\Users\Usuario\Documents\Backend90dias\RenaserBack\src\features\calendar\`. App móvil clonada en `…\scratchpad\RenaserPlayStoreCopy\src\features\calendar\`. Archivos leídos completos, citas archivo:línea.

### 1.1 `recurrence.ts` — expansión de ocurrencias (dominio puro, el de más valor)

`expandOccurrences(spec, range, overrides)` (`recurrence.ts:47-135`): genera las ocurrencias de un evento suelto o recurrente dentro de `[range.from, range.to]`, aplicando overrides (excepciones). Reglas portadas literal en `ExpansorOcurrencias`:

- Sin `frequency` → una sola ocurrencia, la de `startsAt` (`recurrence.ts:69-72`).
- `WEEKLY` con `byWeekday` no vacío → itera semana por semana, generando cada día de la lista, saltando los candidatos anteriores a `startsAt` (`recurrence.ts:89-108`).
- El resto (`DAILY`/`MONTHLY`/`WEEKLY` sin `byWeekday`) → candidato = `startsAt + interval*n` unidades, calculado SIEMPRE desde el original, nunca encadenado desde el anterior — el comentario `recurrence.ts:113-116` explica por qué: encadenar deja un `MONTHLY` clampeado (31 ene → 28 feb) pegado en 28 para siempre; recalcular desde el original re-clampea cada vez (marzo vuelve a 31). Portado en `ExpansorOcurrencias.expandirSimple`, verificado en `ExpansorOcurrenciasTest.mensualClampeaFinDeMes`.
- `MAX_ITERATIONS = 2000` (`recurrence.ts:53`): tope de seguridad contra rangos sin `until`/`count`. Portado igual.
- **Asimetría deliberada** (`recurrence.ts:41-46`): el corte de la serie (`hasta`/`repeticiones`/rango) se evalúa contra el slot ORIGINAL; el filtro final de "está en el rango pedido" se evalúa contra el instante EFECTIVO (post-excepción). Portado en `ExpansorOcurrencias.dentroDeLaSerie` (usa el slot) vs. el `Consumer` de `recolectar` (usa el efectivo).

**Por qué el puerto Java es más simple que el original:** el JS reimplementaba aritmética de calendario consciente de zona horaria a mano sobre `Intl` (`recurrence.ts:143-220`, `addLocalCalendarUnit`/`utcToLocalParts`/`timeZoneOffsetMinutes`) porque JavaScript no tiene un tipo "fecha-hora local con zona" nativo. `java.time.ZonedDateTime` sí lo tiene: `plusDays`/`plusMonths`/`minusDays` preservan la hora de pared local, resuelven el desplazamiento (incluido DST) en cada paso, y `plusMonths` clampa el día de mes automáticamente — sin código adicional. Ningún comportamiento de negocio cambió, solo la implementación.

### 1.2 `reminders.ts` — las 3 clases de regla y la semántica crítica de `recordatoriosPersonalizados`

- Tres clases (`reminders.ts:38-43`, tipo `ReminderRule`): `minutesBefore`/`daysBefore`/`timeOfDay`. Portadas en `TipoReglaRecordatorio` + `ReglaRecordatorio`.
- **`daysBefore` NO es "mismo día calendario N días antes con reajuste de zona"** — pese a que el comentario del repo viejo (`reminders.ts:118-120`) dice "a la misma hora de pared", la implementación real (`reminders.ts:128-131`) resta milisegundos fijos (`occurrenceStart.getTime() - rule.value * 86400000`), sin ningún reajuste de zona horaria. **Se portó el comportamiento REAL, no el comentario** (`CalculadoraRecordatorios.instantesPara`, caso `DIAS_ANTES`, con javadoc explicando la discrepancia) — CLAUDE.MD §5.3.4 manda evitar drift de comportamiento no pedido, y "arreglar" esto sería justamente eso.
- `MAX_REGLAS_POR_EVENTO = 5` (`reminders.ts:33`): regla de NEGOCIO confirmada ("Cinco es el número que pidió el negocio"). El CHECK de la tabla (`orden BETWEEN 1 AND 10`) es solo margen de crecimiento futuro, no la reemplaza — portado como `Evento.MAX_REGLAS_RECORDATORIO = 5`, validado en el agregado.
- **La semántica MÁS IMPORTANTE del módulo** (`reminders.ts:75-89`, `parseReminderRules`/`reglasEfectivas`): `reminderRules == null` en el evento → hereda las reglas del TIPO; `reminderRules == []` → el admin decidió que este evento no avisa. En la BD nueva, esa distinción NO puede vivir en "0 filas vs sin filas" (ambiguo) — el propio baseline ya la resolvió con el flag `eventos.recordatorios_personalizados` (comentario en `V1__baseline_renaser.sql:1174-1178`: `false` = hereda del tipo, ignora las filas; `true` = rigen las filas, 0 filas = no avisa). Portado EXACTO en `Evento.reglasRecordatorioEfectivas()`.
- `diasDeVentana(rules, minimo)` (`reminders.ts:198-210`): sin esto, una regla "7 días antes" nunca se generaría (el evento no entra en la ventana de 3 días hasta que ya es tarde, sin ningún error). Portado en `CalculadoraRecordatorios.diasDeVentana`.

### 1.3 `eventTypes.ts` — reglas por tipo de evento

`EVENT_TYPE_RULES` (`eventTypes.ts:71-133`): tabla única por `CalendarEventType`. Se portaron los **recordatorios por defecto** y **`requiresEligibility`** (`ReglasPorTipoEvento`). **NO se portó** la plantilla de recurrencia/hora/duración/ubicación por defecto de cada tipo: en el repo viejo esos campos son solo PRELLENADO del formulario del panel admin — `service.ts`/`schema.ts` nunca los valida ni los fuerza contra el evento ya guardado (el admin puede elegir cualquier fecha/duración/ubicación sin importar el tipo, verificado: no hay ningún `refine` en `schema.ts` que los ate al `eventType`). No es una regla de negocio de backend, es un detalle de UI del cliente que crea el evento — si el futuro panel admin la necesita, es prellenado de formulario, no lógica de este módulo.

### 1.4 `audience.ts` — resolución de audiencia y nivel

- `canViewEvent(viewer, event, hasCourseAccess)` (`audience.ts:57-72`): ADMIN/ALCHEMIST pasan siempre; después, un `switch` exhaustivo por `audienceType` (sin `default`, a propósito — si se agrega un valor nuevo, deja de compilar en vez de fallar en silencio). Portado literal en `ResolverAudiencia.puedeVer`.
- `programProgressPercent(programDay)` = `min(100, round(programDay/90*100))` (`audience.ts:34-36`) y `resolveLevelRank(pct, levels)` = el rango más alto cuyo `minProgressPercent <= pct` (`audience.ts:39-46`). Portados en `ProgresoNivel`.

### 1.5 `mentoriaEligibility.ts` — elegibilidad especial de `MENTORIA_ALQUIMISTA` (NO portado el cálculo real)

`esElegible(userId, role)` (`mentoriaEligibility.ts:150-172`): ADMIN/ALCHEMIST/MENTOR siempre elegibles ("rol_privilegiado"); un TRAINEE necesita ≥80% (`UMBRAL_VERDE`) de cumplimiento **semanal** de hábitos+rocas de los últimos 7 días CERRADOS (`obtenerPorcentajeSemanal`, `mentoriaEligibility.ts:100-121`, combina `computeDailyCompletionHistory` de `habits`/`rocks`). **Este cálculo depende de datos de `habits` y `rocks` que NO están en el contrato público que este encargo me dio** (ni `habits.api` ni `rocks.api` exponen algo así hoy). Se declaró el puerto `ConsultarElegibilidadEventoPort` con un adaptador NoOp que devuelve `false` para todo TRAINEE — nunca se inventó el cálculo. Ver §6, es la pregunta abierta #1 para el supervisor. El bypass de staff (ADMIN/ALCHEMIST/MENTOR) SÍ se portó, y vive en el servicio de aplicación (`AccesoEventoService.puedeAcceder`), no en el puerto — el puerto nunca se consulta para esos roles.

> **Corregido 2026-09-27 (E-362, D-213).** Con el NoOp en `false`, ninguna Mentoría del Alquimista le llegaba a ningún aprendiz, aunque fuera «para todos»: no estaba en su lista, el detalle daba 403 «No tienes acceso a este evento» y no generaba recordatorios (HALLAZGO-A2 del e2e). El adaptador pasó a ser `ElegibilidadSegunAudienciaAdapter`: no agrega ningún criterio, decide la audiencia que el evento declara, igual que en los otros tipos. El 80 % semanal de arriba sigue sin portarse porque no está confirmado para este sistema; es la pregunta abierta #1 de §6, con sus opciones en D-213.

> **Corregido 2026-10-30 (D-293, cierra D-213).** El dueño decidió el criterio: un **aprendiz** ve la Mentoría del Alquimista (lista, calendario, «Mi agenda», «Próximo evento» de Hoy, detalle, responder «Voy», recordatorios y aviso de «evento nuevo») **solo si su semáforo vigente (D-168) está en verde** — que es el ≥ 80 % de los últimos 7 días cerrados del repo viejo, ya calculado por `points`—. El adaptador es `ElegibilidadPorSemaforoAdapter` (reemplaza a `ElegibilidadSegunAudienciaAdapter`) y lee `points.api.SemaforoFinder.vigenteDe` en lote; no calcula el color ni guarda nada. Amarillo, rojo, «sin datos» y sin semáforo no la ven; en el detalle reciben el mismo 403 «No tienes acceso a este evento» que cualquier evento que no es para ellos. El personal (guía, mentor, líder, admin, alquimista, Soporte TI) y los demás tipos de evento no cambian. Se evalúa con el semáforo del momento de cada consulta; un recordatorio ya generado se vuelve a evaluar al despacharlo y, si la persona ya no está en verde, se cancela con `dejo_de_ser_elegible` sin publicarse. Su «Voy» guardado no se borra. Spec: `specs/020-mentoria-con-semaforo-verde/`.

### 1.6 `reminderService.ts` — generación y despacho de recordatorios

- `resolveAudience` (`reminderService.ts:70-119`): una consulta EN LOTE por evento, nunca una por aprendiz. El padrón de partida son los aprendices activos (y, solo en `ROLES`, los roles que el evento nombra) — **no** "todo el que `canViewEvent` dejaría pasar" (eso incluiría a cada ADMIN en cada evento). Portado en `RecordatorioService.resolveAudience` + `ResolverAudienciaMasivaPort`/`ConsultarMiembrosCelulaPort`/`ResolverAudienciaCursoPort`.
- `resolveRecipients` (`reminderService.ts:135-159`): primero audiencia (barata), después elegibilidad (cara, por persona, secuencial a propósito — mismo criterio que el repo viejo, connection pool acotado). Portado en `RecordatorioService.resolveRecipients`.

  > **Corregido 2026-10-30 (D-293).** Ya no es «por persona, secuencial»: desde que la elegibilidad de la Mentoría es el semáforo del aprendiz, `AudienciaDelEventoService.quienesPasan` resuelve el rol de cada candidato (como antes) y le pregunta la elegibilidad a `ConsultarElegibilidadEventoPort.elegiblesEntre` **una sola vez para todos los aprendices**. Vive en `AudienciaDelEventoService` (no en `RecordatorioService`, desde D-256). `DespachoDeRecordatoriosService` la vuelve a preguntar al enviar (`ElegibilidadDeLosAvisos`).
- `generar()`/`anunciar()`/`despachar()` (`reminderService.ts:230-410`): la ventana de generación (`VENTANA_DIAS = 3`), la clave FIJA del anuncio (`sendAt = occurrenceStart = createdAt`, para que dos pasadas del cron no lo dupliquen), y la regla de `despachar()` de marcar `sentAt` DESPUÉS de enviar (si falla, se reintenta) están portadas 1:1 en `RecordatorioService.generar`/`anunciar`/`despachar`.

  > **Corregido 2026-09-27 (E-360, E-361).** `despachar()` vive ahora en `DespachoDeRecordatoriosService`: lotes de 200, cada uno en su transacción, y la pasada sigue hasta vaciar la cola (antes, una transacción de hasta 500 por minuto: con mil avisos a la misma hora la mitad salía un minuto tarde). Dentro de cada lote se marca la fila ANTES de publicar el evento: el UPDATE vacía el contexto de persistencia y, publicando primero, se llevaba las publicaciones del outbox sin escribirlas (ver §4). La clave fija del anuncio ya no viaja como si fuera el inicio: el anuncio lleva el inicio real del evento, o el de su próxima ocurrencia.
- **Cambio deliberado de mecanismo de entrega:** el repo viejo manda push Expo directo desde `despachar()` (`reminderService.ts:377-407`). Este módulo NO manda push — publica `RecordatorioEventoDebidoEvent` (Spring Modulith event) por cada aviso vencido, y `notifications` decide el canal (push/email) en un listener que construye OTRO agente, fuera de este módulo (encargo explícito: "No toques el módulo `notifications`"). `calendar` decide QUÉ y CUÁNDO, nunca CÓMO se entrega. El listener recién existe desde el 2026-09-26 (D-182, E-301): ver §4.
- `cancelarPorOcurrencia`/`borrarPendientes` (`reminderService.ts:415-462`): portados literal en `SaveRecordatorioPort`. `cancelarPorAsistencia` ya no existe (D-189, ver §4.1).

  > **Corregido 2026-09-26 (D-189).** Decía «`cancelarPorAsistencia`/`cancelarPorOcurrencia`/`borrarPendientes` (…): portados literal en `SaveRecordatorioPort`». `cancelarPorAsistencia` (apagar los avisos de quien responde «Voy») se quitó: suponía una alarma local que la web no tiene.

### 1.7 Lo que NO se portó (fuera de alcance, con motivo)

- **`digests.ts`** (aviso semanal/mensual genérico, "revisa el calendario") — no depende de ningún evento concreto, es un nudge de engagement general, no una regla de negocio de "un evento del calendario". Fuera de alcance de este encargo; se puede construir después sin tocar lo ya hecho.
- **Portada por multipart directo** (`repository.ts:245-262`, `uploadCover`/bucket público `calendar-events`) — ver CL-3 en §5: se usa `AlmacenamientoPort` (URL prefirmada en dos pasos) en vez del multipart directo, por instrucción explícita del encargo ("Storage").
- **Catálogo de niveles/cursos para el panel admin** (`listAudienceOptions`, `service.ts:186-193`) — la app móvil v1 no usa `audienceType=MIN_LEVEL`/`COURSE` (comentario propio de `CreateEventPayload` en `types.ts`, repo de la app: "those stay web-only for now"). No hay panel admin web en este encargo. No se construyó el endpoint.
- **`scope=manage`** (`calendar.ts` de la app, comentario: "el backend entonces resuelve visibilidad con el rol REAL del caller en vez del efectivo (posiblemente degradado a TRAINEE)") — no se tuvo acceso a `route.ts` del backend viejo para ver la degradación exacta que aplica sin ese parámetro. El controller acepta el query param pero no cambia de comportamiento todavía — ver §6, pregunta abierta #2.

---

## 2. Progreso del participante y resolución de audiencia

`calendar` NO importa nada de `users`, `academy` (salvo `academy.api`, ver más abajo) ni `community` en código — mismo motivo documentado en `docs/MODULO_PHASECONTRACTS.md`/`docs/MODULO_ROCKS.md` §2: los tipos internos de otro módulo (`UserRole`, `UserStatus`) rompen `ArchitectureTest.modulesDoNotLeakInternals` si se importan fuera de su `@NamedInterface`.

- **`ConsultarProgresoParticipanteCalendarPort`** (query nativa propia sobre `participantes_programa`+`usuarios`): trae `diaPrograma`, `timezone`, `rol` (enum local `RolUsuario`, mismo vocabulario en inglés que `users.api.UserRole` — D-21), `suspendido`, y `celulaId` — la propia (TRAINEE) o la LIDERADA (MENTOR, `celulas.mentor_id = usuario_id`), resuelta en una sola query con `CASE WHEN`.

  > **Corregido 2026-09-27 (E-363).** Desde que el adaptador delega en `users.api.ParticipacionProgramaFinder` (D-41), `celulaId` es solo `participantes_programa.celula_id`: el grupo principal de un aprendiz, y `null` para un mentor. Con eso el mentor recibía el aviso del evento de su grupo pero le daba 403 al abrirlo, y los integrantes adicionales (D-139, D-141) tampoco entraban. La pertenencia a un grupo sale ahora de **`ConsultarPertenenciaAGrupoPort`** (asignaciones vigentes de `asignaciones_celula`, vía `community.api.AcompanamientoFinder.esIntegranteVigente`), que `AccesoEventoService` consulta solo si el puntero no alcanza.
- **`ResolverAudienciaMasivaPort`**: las 3 consultas en lote que el generador de recordatorios necesita (`traineesActivos`, `activosConRoles`, `traineesActivosConDiaPrograma`) — mismo criterio "una consulta por evento, no una por aprendiz" del repo viejo.
- **`ConsultarMiembrosCelulaPort`**: audiencia `CELULA`, query nativa PROPIA (JOIN `participantes_programa`+`celulas`, aprendices de la célula + el MENTOR que la lidera) — sin importar nada de `community` (otro agente construye ese módulo en paralelo, encargo explícito).

  > **Corregido 2026-09-27 (E-363).** Hace tiempo que compone `users.api` y `community.api` en vez de una query propia. Desde esta fecha suma, además, a quien tiene asignación vigente en el grupo (aprendices adicionales, su mentor, guías de la recepción) con cuenta ACTIVA; el puntero y `celulas.mentor_id` se conservan.
- **`ResolverAudienciaCursoPort`**: puerto OUT propio con un adaptador que delega en `academy.api.AccesoCursoFinder` (interfaz ya publicada por `academy` para este uso exacto). El servicio de `calendar` nunca depende de `academy.api` directo — solo el adaptador de infraestructura, para poder mockear el puerto en tests unitarios sin levantar `academy`.
- **`NIVEL_MINIMO`** (nivel mínimo de membresía): el rango se resuelve con `ProgresoNivel` sobre el catálogo `niveles_membresia`. Con la tabla vacía (sin seed, CL-2), la audiencia `NIVEL_MINIMO` no tiene destinatarios — comportamiento correcto, no un bug.

---

## 3. Qué se construyó

```
calendar/
├── package-info.java                          @ApplicationModule("Calendar")
├── api/
│   ├── package-info.java                       @NamedInterface("api")
│   └── RecordatorioEventoDebidoEvent.java       publicado cuando un aviso de la cola vence
├── domain/model/
│   ├── evento/                                 EventoId, Evento (agregado), TipoEvento, EstadoEvento,
│   │                                            TipoUbicacion, TipoAudiencia, RolUsuario, Recurrencia,
│   │                                            FrecuenciaRecurrencia, ReglaRecordatorio, TipoReglaRecordatorio,
│   │                                            Excepcion, Ocurrencia, ExpansorOcurrencias (puro),
│   │                                            ReglasPorTipoEvento (puro), ResolverAudiencia (puro)
│   ├── confirmacion/                            Confirmacion (RSVP), EstadoConfirmacion
│   ├── recordatorio/                            RecordatorioEvento (cola), InstanteRecordatorio,
│   │                                            CalculadoraRecordatorios (puro)
│   └── nivelmembresia/                          NivelMembresia, ProgresoNivel (puro)
├── application/
│   ├── ports/in/evento/                         Listar/Obtener/Crear/Actualizar/Eliminar/CancelarOcurrencia
│   │                                            /SolicitarUrlPortada/ConfirmarPortada UseCase + EventoVista
│   ├── ports/in/confirmacion/                   ConfirmarAsistenciaUseCase
│   ├── ports/in/recordatorio/                   Generar/DespacharRecordatoriosUseCase
│   ├── ports/out/{evento,confirmacion,recordatorio,nivelmembresia,participante,celula,curso,elegibilidad}/
│   └── services/                                EventoService, ConfirmacionService, RecordatorioService,
│                                                DespachoDeRecordatoriosService (2026-09-27, E-360),
│                                                AccesoEventoService (logica de acceso compartida, package-private)
└── infrastructure/adapter/
    ├── in/rest/evento/                          EventoController + DTOs + EventoWireMapper (traduccion D-36)
    ├── in/scheduler/                            GenerarRecordatoriosScheduler (cada 5 min),
    │                                            DespacharRecordatoriosScheduler (cada 1 min)
    └── out/persistence/
        ├── evento/                              EventoJpaEntity + hijos (Recurrencia/DiaSemana/RolDestino/
        │                                        ReglaRecordatorio) + Excepcion, mappers, adapters,
        │                                        RolesCatalogoCache (rol_id <-> RolUsuario, ver CL-1)
        ├── confirmacion/, recordatorio/, nivelmembresia/
        ├── participante/                        query nativa + RolUsuarioSqlMapper
        ├── celula/, curso/ (puente a academy.api), elegibilidad/ (NoOp, ver §6)
```

### 3.1 Casos de uso y endpoints

Rutas iguales a `/api/v1/calendar/events*` del repo viejo (misma app móvil ya publicada la consume), salvo la portada (CL-3):

| Método | Ruta | Caso de uso | Notas |
|---|---|---|---|
| GET | `/api/v1/calendar/events?from=&to=&scope=` | `ListarEventosParaVisorUseCase` | rango máx. 90 días (no validado todavía, ver §6) |
| GET | `/api/v1/calendar/events/{id}` | `ObtenerEventoUseCase` | |
| POST | `/api/v1/calendar/events` | `CrearEventoUseCase` | solo ADMIN/ALCHEMIST, cualquier audiencia (D-186) |
| PUT | `/api/v1/calendar/events/{id}` | `ActualizarEventoUseCase` | reenvío completo del formulario, igual que el repo viejo |
| DELETE | `/api/v1/calendar/events/{id}` | `EliminarEventoUseCase` | borra portada (best-effort) + fila (cascada BD) |
| PUT | `/api/v1/calendar/events/{id}/rsvp` | `ConfirmarAsistenciaUseCase` | `{occurrenceStart, status}` |
| POST | `/api/v1/calendar/events/{id}/cancel-occurrence` | `CancelarOcurrenciaUseCase` | solo eventos recurrentes |
| POST | `/api/v1/calendar/events/{id}/portada/upload-url` | `SolicitarUrlPortadaUseCase` | CL-3 |
| POST | `/api/v1/calendar/events/{id}/portada/confirm` | `ConfirmarPortadaUseCase` | CL-3 |
| GET | `/api/v1/calendar/events/{id}/responses?occurrenceStart=` | `VerRespuestasDelEventoUseCase` | D-256: quién respondió; creador, ADMIN, ALCHEMIST, MENTOR_LEAD |
| GET | `/api/v1/calendar/events/{id}/attendance?occurrenceStart=` | `PasarListaUseCase.ver` | D-256: la lista |
| PUT | `/api/v1/calendar/events/{id}/attendance/{userId}` | `PasarListaUseCase.marcar` | D-256: `{occurrenceStart, estado: A_TIEMPO\|TARDE\|null}`, idempotente |
| POST | `/api/v1/calendar/events/{id}/attendance/close` · `/reopen` | `PasarListaUseCase.cerrar/reabrir` | D-256: `{occurrenceStart}` |

**Asistencia (D-256, 2026-10-06).** Las cuatro rutas de arriba con «D-256» son nuevas; contrato completo en `docs/api/CONTRATO_ASISTENCIA_EVENTOS.md`. Las autoriza `AccesoALaListaService` con la regla del dueño (`QuienLlevaLaLista`: quien creó el evento + ADMIN, ALCHEMIST y MENTOR_LEAD), no `MANAGE_CALENDAR`: un mentor que creó un evento antes de D-186 lo sigue siguiendo. «Sin respuesta» es la audiencia de los recordatorios, que salió de `RecordatorioService` a `AudienciaDelEventoService` para que los dos usen la misma. Solo seguimiento: no da puntos.

Autenticación: header `X-Actor-Id` (sin JWT todavía, per encargo). Autorización como guard clause en el servicio — `NotAuthorizedException` → 403 vía `GlobalExceptionHandler`.

**Quién administra el calendario (D-186).** Crear, editar (PUT), eliminar, cancelar una ocurrencia y subir/confirmar la portada es **solo de ADMIN y ALCHEMIST** (`EventoService.requireRolCreador`). MENTOR, MENTOR_LEAD y TRAINEE reciben 403 `"No tienes permiso para administrar el calendario"`. Todos siguen **viendo** los eventos de su audiencia (`GET /events`, `GET /events/{id}`, RSVP) exactamente igual que antes. Como MENTOR todavía no tiene matriz de permisos (A-1, `UserRole.tiene` falla-abierto), el 403 lo da el servicio y no el interceptor de `@RequiresPermission(MANAGE_CALENDAR)`.

> **Corregido 2026-09-26 (D-186).** La fila de `POST /events` decía «ADMIN/ALCHEMIST (cualquier audiencia) o MENTOR (forzado a CELULA propia)»: el MENTOR creaba sesiones que el servicio forzaba a la célula que lidera, y editaba/eliminaba/cancelaba solo las que él había creado (`requirePropioSiMentor`, `requireCelulaLiderada`, portado de `forceMentorCellAudience` del repo viejo). El dueño del proyecto decidió el 2026-09-26 que el mentor ya no administra eventos. Los eventos de célula que un mentor ya había creado **se quedan como están** (no se borraron ni migraron), pero él ya no puede tocarlos; los administra ADMIN/ALCHEMIST.

**Dónde va el link de Meet / Drive de un evento.** En la ubicación del evento: `tipoUbicacion` + `valorUbicacion` (wire `locationType` + `locationValue`). Verificado 2026-09-26:

- `tipoUbicacion` (enum Postgres `tipo_ubicacion`, obligatorio) admite exactamente `LLAMADA_INTERNA`, `WEBINAR`, `ZOOM`, `MEET`, `DIRECCION`, `ENLACE`; en el wire `INTERNAL_CALL`, `WEBINAR`, `ZOOM`, `MEET`, `ADDRESS`, `LINK` (otro valor → 400 `locationType invalido`). Un Meet va como `MEET`; un Drive u otro enlace, como `LINK` (`ENLACE`).
- `valorUbicacion` es texto libre opcional (`valor_ubicacion text`), con tope en el dominio `Evento.MAX_UBICACION = 600` caracteres (se recorta con `trim()`; más largo → 400 `valorUbicacion supera 600 caracteres`; en blanco queda `null`). **No se valida que sea una URL.**

  > **Corregido 2026-09-27 (E-364, SEG-13).** Decía «No se valida que sea una URL», y el servidor guardó un evento con `javascript:alert(1)`. Para `MEET`, `ZOOM` y `LINK` el valor tiene que ser una dirección `https://` o `http://` con servidor; si no, 400 «El link tiene que empezar con https:// o http://» (`Evento.requireLinkWeb`). `ADDRESS` sigue siendo texto libre. Los eventos ya guardados se siguen leyendo; al editarlos hay que corregir el link. Que el inicio pueda estar en el pasado no se tocó (pregunta abierta, D-213).
- Lo devuelve `EventoResponse` (`locationType`, `locationValue`) tanto en `GET /api/v1/calendar/events/{id}` como en `GET /api/v1/calendar/events` (cada ocurrencia trae el evento completo en `event`), a cualquiera que esté en la audiencia del evento.

### 3.2 Vocabulario wire (D-36)

Los enums de dominio/BD están en ESPAÑOL; los DTOs REST hablan el vocabulario INGLÉS que la app instalada ya consume. La traducción vive SOLO en `infrastructure/adapter/in/rest/evento/EventoWireMapper` (nunca en dominio ni persistencia):

| Dominio (español) | Wire (inglés, app instalada) |
|---|---|
| `TipoAudiencia`: TODOS/NIVEL_MINIMO/CURSO/ROLES/CELULA | ALL_MEMBERS/MIN_LEVEL/COURSE/ROLES/CELL |
| `TipoUbicacion`: LLAMADA_INTERNA/WEBINAR/ZOOM/MEET/DIRECCION/ENLACE | INTERNAL_CALL/WEBINAR/ZOOM/MEET/ADDRESS/LINK |
| `FrecuenciaRecurrencia`: DIARIA/SEMANAL/MENSUAL | DAILY/WEEKLY/MONTHLY |
| `EstadoConfirmacion`: ASISTE/NO_ASISTE/QUIZAS | GOING/NOT_GOING/MAYBE |
| `TipoReglaRecordatorio` (kind del JSON) | minutesBefore/daysBefore/timeOfDay |
| `TipoEvento` | **igual en los dos lados** — MENTORIA_ALQUIMISTA/ESPONTANEO/SEMANA_MANIFESTACION/SESION_ESPECIAL, sin traducción |
| `RolUsuario` (target_roles) | **igual en los dos lados** — ya está en inglés en el dominio (D-21) |
| `recurrenceByWeekday` (1=lunes..7=domingo, ISO) | igual — `java.time.DayOfWeek` usa la misma convención |

---

## 4. Integraciones y eventos publicados

- **`calendar.api.RecordatorioEventoDebidoEvent`** (implementa `DomainEvent`, molde exacto de `HabitoCompletadoEvent`/`RocaCompletadaEvent`): publicado por `RecordatorioService.despachar()` (desde el 2026-09-27, `DespachoDeRecordatoriosService`) para cada aviso vencido. Campos: `recordatorioId`, `eventoId` (UUID plano), `destinatarioId`, `inicioOcurrencia`, `tituloEvento`, `esAnuncio` (distingue "hay un evento nuevo" de un recordatorio real de ocurrencia), `zonaHoraria` (D-182: la zona del evento, para que el texto diga la hora de pared), `occurredAt`. Lo consume `notifications.RecordatorioEventoNotificationListener` (D-182).

  > **Corregido 2026-09-26 (D-182, E-301).** Esta línea decía «`notifications` escribe su propio listener (otro agente, fuera de este módulo)». Ese listener nunca se escribió: `despachar()` marcaba cada fila enviada y publicaba el evento al vacío, y **ningún recordatorio de evento llegó nunca** (incluida la alarma de 04:50 de la Semana de Manifestación). Ahora existe, y queda escrito qué significa `enviado_en`: **«entregado al outbox»**, no «llegó al teléfono». El evento se publica dentro de la transacción de `despachar()`, así que Modulith guarda la publicación en `event_publication` en el mismo commit que el `UPDATE` de `enviado_en`: o las dos cosas o ninguna. Si el listener falla, `EventPublicationMaintenanceScheduler` reintenta cada 5 minutos (y al arrancar), y la notificación se deduplica por `recordatorioId`. La garantía depende de que exista el consumidor: sin ningún `@ApplicationModuleListener`, Modulith no guarda nada y la fila se marca igual (así se perdían).

  > **Corregido 2026-09-27 (E-360).** Esa garantía no se cumplía: `despachar()` publicaba y DESPUÉS marcaba las filas con `SpringDataRecordatorioRepository.marcarEnviados`, un `@Modifying(clearAutomatically = true)`. Vaciar el contexto de persistencia cancela los `persist` pendientes, y Modulith guarda cada publicación con un `persist`: ningún recordatorio de evento quedó nunca en `event_publication`, y el que fallaba al entregarse se perdía con la fila ya marcada (17 de 29 en el e2e, cuando el pool se agotó). Ahora cada lote marca antes de publicar y las cuatro consultas del repositorio hacen flush antes de vaciar (`flushAutomatically = true`). `AvisosDeEventoEnMasaIT` prueba que el outbox guarda una publicación por aviso y que el reintento entrega, una vez, los que fallaron. En un anuncio, `inicioOcurrencia` es ahora el inicio real del evento (E-361).
- **`asistenciaConfirmada`** (D-189): `despachar()` agrega, leído en ese momento, si la persona respondió «Voy» (`ASISTE`) a esa ocurrencia. Siempre `false` en un anuncio. Es `Boolean` para que una publicación vieja del outbox sin el campo se lea como `null` → «no confirmó» → se entrega.

### 4.1 «Voy» y los recordatorios del servidor (D-189, 2026-09-26)

**Regla del dueño:** el servidor deja de mandarle a alguien los recordatorios de una ocurrencia a la que dijo «Voy» **solo si esa persona tiene al menos un token push de teléfono (Android/iOS) activo**, porque la app del teléfono le programa una alarma local. Con solo web, o sin ningún token, los recordatorios siguen.

- **Se decide al entregar, no al confirmar.** `ConfirmacionService.confirmar` solo guarda la respuesta; `generar()` encola a toda la audiencia aunque ya haya confirmado; `despachar()` lee las confirmaciones del lote (`AsistenciasConfirmadasDelLote`, una consulta por evento) y lo pone en el evento; `notifications.RecordatorioEventoNotificationListener` descarta el aviso si `asistenciaConfirmada` y `ConsultarAlarmaLocalUseCase.tieneAlarmaLocal` (algún token `IOS`/`ANDROID`). Así cuenta el estado **de ese momento**: un teléfono registrado después del «Voy» silencia los avisos siguientes; un «Voy» cambiado a «No voy», o un token de teléfono borrado por Expo, los reactiva. Sin tablas nuevas ni datos duplicados; la fila de la cola se marca `enviado_en` igual (entregada al outbox) y el descarte queda en el log de `notifications`.
- **Por qué la decisión vive en `notifications` y no en `calendar`:** los tokens son de `notifications`, y `notifications` ya depende de `calendar.api` (escucha el evento). Si `calendar` le preguntara a una `notifications.api`, habría un ciclo entre módulos, que `ApplicationModules.verify()` (`ArchitectureTest`) rechaza.
- **Filas viejas:** las que `cancelarPorAsistencia` ya había cancelado antes de este cambio quedan con `motivo_cancelacion = 'confirmo_asistencia'` y no se regeneran (el `ON CONFLICT DO NOTHING` de `encolarSiFalta` las encuentra). Solo afecta a ocurrencias futuras confirmadas antes del despliegue.

  > **Corregido 2026-09-26 (D-189).** Antes: «"Asistiré" apaga los avisos pendientes de ESTA persona para ESTA ocurrencia» (`ConfirmacionService.cancelarAvisosDeAsistencia`, en transacción propia por C-15) y `generar()` dejaba afuera a quien ya había confirmado. Con eso, quien respondía «Voy» desde la web no recibía ningún recordatorio. Se quitaron las dos cosas, `SaveRecordatorioPort.cancelarPorAsistencia` y `ConfirmacionRollbackOnlyTransaccionIT` (probaba la transacción propia de esa cancelación, que ya no existe).
- **`academy.api.AccesoCursoFinder`**: usado por `ResolverAudienciaCursoAdapter` para la audiencia `CURSO` — `academy` ya publicó esta interfaz para este uso exacto.
- **`shared.application.ports.out.AlmacenamientoPort`**: portada de eventos (CL-3). Hoy el adapter real de storage tiene credenciales AWS pendientes (D-34, mismo bloqueo que otros módulos) — se usa el puerto igual, sin bloquear la construcción.
- **Outbox de Modulith**: NO se tocó `V2__spring_modulith_event_publication.sql` (ya existe, D-37) — publicar `RecordatorioEventoDebidoEvent` no requirió ninguna migración nueva.

---

## 5. Decisiones propias (`CL-`)

- **CL-1 — la base de datos es inmutable en esta fase.** Decisión del dueño del proyecto, con prioridad sobre el encargo original (que pedía migrar `roles_destino_evento.rol_id smallint` a un enum nativo, D-40 — ANULADA). `roles_destino_evento` se usa TAL CUAL: `evento_id uuid` + `rol_id smallint REFERENCES roles(id)`. El dominio sigue usando el enum `RolUsuario` (inglés, D-21) — la traducción `rol_id ↔ RolUsuario` vive en `RolesCatalogoCache` (`infrastructure/adapter/out/persistence/evento/`), que carga las 5 filas de `renaser.roles` UNA vez al arranque (`@PostConstruct`) en dos `Map` inmutables. Se eligió cache-al-arranque en vez de JOIN-en-cada-query por ser más simple y porque `roles` es un catálogo de sistema que no cambia en caliente (`es_sistema=true`, `ON DELETE RESTRICT`). Mismo criterio, independientemente, que `academy` aplicó para `roles_permitidos_curso` (su propia decisión AC-01) — confirma que es el patrón correcto para este tipo de tabla puente heredada.
- **CL-2 — `niveles_membresia` sin seed.** El baseline no trae seed para esta tabla. Los niveles reales del negocio (rango, nombre, % de progreso mínimo) llegan en una migración de datos posterior, fuera de este módulo — no se encontraron en el código viejo (`membership_levels` en `schema.prisma` tampoco trae seed, se administra desde un panel admin no incluido en este repo). Con la tabla vacía, la audiencia `NIVEL_MINIMO` no tiene destinatarios — comportamiento correcto y documentado, no un bug.
- **CL-3 — portada por URL prefirmada en dos pasos, no multipart directo.** El repo viejo sube la portada con multipart directo a un bucket público de Supabase (`repository.ts:uploadCover`). Este módulo usa `AlmacenamientoPort` (mismo patrón que `SolicitarUrlAdjuntoRocaUseCase` de `rocks`): `POST .../portada/upload-url` devuelve una URL PUT prefirmada; el cliente sube directo a storage; `POST .../portada/confirm` fija la ruta en el evento. Es una adaptación de infraestructura pedida explícitamente por el encargo ("Storage: portada_ruta va por AlmacenamientoPort"), no una divergencia de regla de negocio — mismo criterio D-34. **Efecto en el cliente:** la app móvil publicada usa el flujo multipart viejo contra el backend Next.js; el flujo de portada de `calendar` en Java necesita un cambio en el cliente para usarlo. El resto de los endpoints (listar/crear/editar/eliminar/RSVP) preserva el contrato exacto y no necesita cambios en el cliente.
- **CL-4 — el controller nunca resuelve la URL de lectura de la portada.** `ArchitectureTest.controllersDoNotTouchPersistence` prohíbe que cualquier clase de `adapter.in.rest` dependa de un puerto `out` (incluido `AlmacenamientoPort`). Se introdujo `EventoVista` (`ports.in.evento`, un `record(Evento, coverUrl)`) para que `EventoService` resuelva la URL prefirmada de lectura ANTES de devolver el resultado — el controller solo invoca casos de uso, nunca toca storage.
- **CL-5 — `tipoEvento` es inmutable después de crear el evento.** El repo viejo permite reenviar `eventType` en el `UPDATE` (mismo `EventInputObject` para create/update, `schema.ts`), pero no hay ningún test/comentario que documente una razón de negocio real para cambiar el tipo de un evento ya publicado (con RSVPs, recordatorios y reglas de elegibilidad atadas a ese tipo). Se modeló como inmutable en `Evento` (`tipoEvento` es `final`, no participa de `actualizar()`). Sin pérdida de comportamiento para la app móvil: su `UpdateEventPayload` siempre reenvía el `eventType` existente, nunca ofrece cambiarlo. Si en el futuro se confirma que hace falta, es un cambio pequeño y aislado en el agregado.
- **CL-6 — `resolveRecipients` consulta el progreso UNO POR UNO cuando el tipo exige elegibilidad**, igual que el repo viejo (`reminderService.ts:150-159`, comentario explícito sobre el pool acotado) — no es una regresión de rendimiento nueva, es el mismo trade-off ya aceptado, ahora con el añadido de que hoy siempre devuelve `false` para TRAINEE (CL de facto: ver pregunta abierta #1, §6) así que el bucle nunca crece sin límite en la práctica.
  > **Corregido 2026-10-30 (D-293).** El adaptador dejó de devolver siempre `false`/`true`: ahora responde con el semáforo, y la pregunta se hace por lote (`elegiblesEntre`) en vez de una por persona. El progreso (rol) de cada candidato se sigue leyendo uno por uno, como antes.
- **CL-7 — `MAX_REGLAS_POR_EVENTO` se mantuvo en 5** (regla de negocio confirmada del repo viejo), NO en 10 (el techo más permisivo del `CHECK` de la tabla, que es solo margen de crecimiento futuro según el propio comentario del baseline).

---

## 6. Qué NO se construyó y preguntas abiertas

1. **Elegibilidad de `MENTORIA_ALQUIMISTA` (`ConsultarElegibilidadEventoPort`).** El repo viejo calcula esto con el % de cumplimiento SEMANAL de hábitos+rocas (Ley VI), datos que hoy viven en `habits`/`rocks`, no en el contrato público que este encargo me dio. **Necesito de `habits`/`rocks`:** un método tipo `porcentajeCumplimientoSemanal(UserId, LocalDate hasta, int dias)` (o equivalente) expuesto en sus respectivos `.api`, o un módulo/servicio central de "coherencia" que agregue ambos (`points` ya calcula algo relacionado — ver `docs/MODULO_POINTS.md`). Mientras tanto, el adaptador NoOp devuelve `false` para todo TRAINEE — nadie sin rol privilegiado ve la Mentoría con el Alquimista hasta que se conecte el dato real. Reportar al supervisor para agregarlo en la integración final.
   > **Corregido 2026-09-27 (E-362, D-213).** El NoOp en `false` dejaba la Mentoría inusable. Ahora decide la audiencia declarada (`ElegibilidadSegunAudienciaAdapter`). La pregunta sigue abierta, pero es otra: ¿hace falta un criterio EXTRA para el aprendiz? Opciones en D-213: solo la audiencia (lo de hoy), el semáforo en verde (el 80 % semanal del repo viejo, que ya calcula `points`, D-168) u otro criterio.
   > **Corregido 2026-10-30 (D-293): cerrada.** El dueño eligió el semáforo en verde. Un aprendiz solo ve la Mentoría del Alquimista (y recibe sus avisos) con el semáforo vigente en verde; el personal y los demás tipos no cambian. Ver §1.5 y D-293. Quedan dos dudas para el dueño, en `specs/020-mentoria-con-semaforo-verde/spec.md`: si la primera semana (Días 1 a 7) debe esperar al Día 8 o a un mínimo de días medidos, y si se acepta que la alarma local de un «Voy» hecho desde el teléfono se quite al releer la lista y no desde el servidor.
   > **Resueltas 2026-10-30 (D-293).** El dueño respondió: manda solo el color (también los Días 1 a 7: un aprendiz del Día 4 en verde la ve, el Día 1 «sin datos» no) y la alarma local de un «Voy» se deja como está. Sin cambios de código.
2. **`scope=manage` no cambia el comportamiento todavía.** No tuve acceso a `route.ts` del backend viejo (fuera del repo clonado que se me dio) para portar con fidelidad la degradación de rol que aplica sin ese parámetro. El query param se acepta y se ignora. Si hace falta, dejarlo para cuando se defina el rol de "vista de administración" vs. "vista de miembro" en el calendario.
3. **`EventRangeQuery` (rango máximo 90 días, `schema.ts`) no está validado.** El endpoint `GET /events` acepta cualquier `[from,to]` sin tope — el repo viejo lo limitaba a 90 días para no generar consultas gigantes. Fácil de agregar (una validación en el controller o el servicio) pero no se hizo por foco de tiempo; anotado para una pasada de dureza.
4. **Catálogo de niveles/cursos para un panel admin (`GET /audience-options`)** — no construido, la app móvil v1 no lo necesita (`CreateEventPayload` en la app: "mobile v1 no expone gating por nivel/curso"). Si se construye un panel admin web, hace falta este endpoint y probablemente un método de catálogo en `academy.api` (hoy `AccesoCursoFinder` solo resuelve acceso, no lista cursos).
5. **`MENTOR_LEAD` no tiene permisos definidos en `calendar`.** El repo viejo (service.ts) solo distingue ADMIN/ALCHEMIST (todo) y MENTOR (acotado a su célula) para crear/editar eventos — no hay ningún camino documentado para `LIDER_MENTORES`. Se lo dejó FUERA de `requireRolCreador` (recibe 403 igual que TRAINEE) en vez de inventarle un alcance. Si el negocio confirma qué puede hacer un líder de mentores en el calendario, es un cambio de una línea.
   > **Corregido 2026-09-26 (D-186).** Desde esta fecha el MENTOR tampoco administra eventos: `requireRolCreador` acepta solo ADMIN/ALCHEMIST. Lo del repo viejo de arriba queda como historia.
6. **`digests.ts` (avisos semanal/mensual genéricos)** — no es una regla de "un evento del calendario", es un nudge de engagement general. Fuera de alcance de este encargo (ver §1.7).

---

## 7. Pruebas

**Unitarias de dominio** (sin Spring, sin Postgres) — cubren la parte de mayor valor del módulo:

- `ExpansorOcurrenciasTest`: evento suelto, `DAILY` con intervalo, `WEEKLY` con varios días, clampeo de fin de mes (`MONTHLY`), `hasta` vs. `repeticiones`, excepciones canceladas y reprogramadas.
- `CalculadoraRecordatoriosTest`: las 3 clases de regla (incluida la asimetría documentada de `daysBefore`), descarte de instantes ya pasados, orden, `diasDeVentana`.
- `EventoTest`: las reglas de `refineEventInput`/`audiencia_coherente`/`fin_no_contradictorio` de schema.ts, `reglasRecordatorioEfectivas()` (la semántica null/[] portada como flag).
- `ResolverAudienciaTest`, `ProgresoNivelTest`: `canViewEvent`/`resolveLevelRank` puros.

**Unitarias de `application/services`** (Mockito, sin Spring): `EventoServiceTest` (autorización por rol, MENTOR rechazado al crear o editar incluso en su propia célula —D-186—, borrado de portada, cancelación de ocurrencia), `ConfirmacionServiceTest` (RSVP, validación de ocurrencia real; desde D-189 confirmar ASISTE ya no cancela recordatorios), `RecordatorioServiceTest` (despacho publica el evento de dominio correcto con `asistenciaConfirmada`, evento cancelado cancela en vez de despachar, `generar()` encola aunque la persona ya haya dicho «Voy» —D-189—).

**Autorización negativa e integración con Testcontainers:** cerradas en la pasada del 2026-08-31 — ver §7.3 para la matriz completa y §7.4 para lo que quedó abierto.

**Mentoría del Alquimista con semáforo verde (2026-10-30, D-293, spec 020):** `ElegibilidadPorSemaforoAdapterTest` (cada color, sin semáforo, el lote, los demás tipos), `MentoriaConSemaforoVerdePorRolTest` (cada rol: el personal pasa sin que se le pregunte; el aprendiz depende del puerto; la audiencia de los avisos), `ElegibilidadDeLosAvisosTest` y `DespachoDeRecordatoriosServiceTest` (el aviso ya generado de quien dejó de ser elegible se cancela con `dejo_de_ser_elegible`), y `MentoriaConSemaforoVerdeIT` con Postgres y el semáforo reales: dos aprendices (verde y amarillo) más el personal, el reloj en la madrugada UTC, los avisos, el cambio de color y el recordatorio ya generado.

### 7.1 Primeros dos fallos de `./mvnw clean test` (corridos por el supervisor) — diagnóstico

- **`EventoTest.actualizarReemplazaLosCamposMutables` rechazaba `WEBINAR` con `valorUbicacion`.** Se confirmó contra el código viejo, no se asumió: `schema.ts:168` (`refineEventInput`) define `urlLocationTypes = ['ZOOM', 'MEET', 'LINK']` — **`WEBINAR` NO está en esa lista**. Cae al `else` de `schema.ts:179-181`, que exige `locationValue` nulo para cualquier tipo que no sea ZOOM/MEET/LINK/ADDRESS. Es decir: `WEBINAR` se comporta como `LLAMADA_INTERNA` (sin valor), nunca como `ZOOM`/`MEET`/`ENLACE` (con URL). **El dominio (`Evento.requireUbicacionCoherente`) estaba bien; el test estaba mal** — usaba `TipoUbicacion.WEBINAR` con una URL. Corregido: el test ahora usa `TipoUbicacion.ENLACE` (mapea a `LINK`, que sí acepta valor) para probar el reemplazo de ubicación en `actualizar()`.
- **`RecordatorioServiceTest.despacharPublicaUnEventoPorRecordatorioVencido` publicaba un `eventoId` distinto al esperado.** No era un bug de `RecordatorioService` — el servicio arma el evento de dominio con `evento.id().value()`, que en producción SIEMPRE coincide con el id por el que se consultó (`loadEventoPort.byId(recordatorio.eventoId())` devuelve la fila con ESE id). El bug era del escenario del test: el helper `evento(TipoEvento tipo)` usaba `Evento.crear(...)`, que SIEMPRE asigna un `EventoId.newId()` al azar — el mock `loadEventoPort.byId(eventoId)` quedaba devolviendo un `Evento` con un id distinto al `eventoId` que el test declaraba y esperaba de vuelta. Corregido: el helper ahora usa `Evento.rehydrate(eventoId, ...)`, fijando el id exacto — igual que devolvería el adaptador de persistencia real. Sin cambios en `RecordatorioService`.
  > **Actualizado 2026-08-31 — el workaround ya no hace falta.** Al migrar `calendar` al puerto `IdGenerator` (CLAUDE.MD §5.4.7: `domain/` sin aleatoriedad), `EventoId.newId()` desapareció y `Evento.crear(...)` pasó a **recibir** el `EventoId` como primer parámetro. El helper volvió a `Evento.crear(eventoId, ...)`: fija el id igual de bien, pero ahora pasa por las validaciones reales del agregado en vez de saltearlas con `rehydrate`, que era el precio que se pagaba por fijar el id. Este es el beneficio concreto de sacar la generación de identidad del dominio: la factoría es referencialmente transparente y el test puede comparar por igualdad en vez de esquivar el id.

### 7.2 Tres defectos de la capa REST encontrados sondeando la app real contra Postgres — ninguno lo detectaban los tests con mocks

Otro agente levantó la app contra Postgres real y probó los endpoints en vivo (no `EventoServiceTest`, que mockea todos los puertos `out` — por diseño nunca iba a pisar ni la deserialización JSON real ni la query SQL real). Encontró tres defectos, los tres corregidos en esta pasada:

- **Defecto 1 — `EventoController` no tenía `@Valid` en NINGÚN `@RequestBody`.** Los 6 endpoints con cuerpo (`POST`/`PUT` de evento, `rsvp`, `cancel-occurrence`, `portada/upload-url`, `portada/confirm`) no validaban el DTO de entrada — todos los `@NotBlank` de `EventoRequest`/`RsvpRequest`/`CancelarOcurrenciaRequest`/etc. eran letra muerta. Consecuencia real medida: `PUT .../rsvp` y `POST .../cancel-occurrence` con `occurrenceStart` ausente devolvían **500** (`NullPointerException` en `Instant.parse(null)`) en vez de 400 — exactamente el nivel 1 de validación que CLAUDE.MD §5.4.3 exige y que nunca corría. Corregido: `@Valid` en los 6 `@RequestBody` de `EventoController`. Cubierto por `EventoControllerValidationTest` (`@WebMvcTest`, nuevo — primer test de capa web del módulo, ver nota abajo).
- **Defecto 2 — `EventoRequest.notifyOnCreate`/`remindByEmail` eran `boolean` primitivo, así que en la práctica eran obligatorios.** Si el cliente los omitía (el propio javadoc del record ya documentaba que `withEventDefaults()` del cliente puede omitir varios campos), Jackson respondía 400 con un error interno (`Cannot map \`null\` into type \`boolean\``) en vez de aplicar un default. Corregido: pasaron a `Boolean`, con default `false` en el constructor compacto — mismo patrón que `audienceType`/`timezone`/`targetRoles`/`recurrenceByWeekday` en el mismo record. El default `false` se confirmó contra el código viejo, no se asumió: `schema.ts` (`CreateEventInput`/`UpdateEventInput`) — `notifyOnCreate: z.boolean().default(false)`, `remindByEmail: z.boolean().default(false)`.
- **Defecto 3 — el calendario exigía fila en `participantes_programa` incluso para ADMIN/ALCHEMIST.** `ConsultarProgresoParticipanteCalendarPersistenceAdapter` hacía `FROM participantes_programa JOIN usuarios` (INNER): un actor SIN fila en `participantes_programa` desaparecía de `deParticipante` entero, y `AccesoEventoService.requireProgreso` tiraba 404 "Participante no encontrado" — para CUALQUIER operación, incluidas las administrativas (`GET /events`, `DELETE /events/{id}`, `POST .../portada/upload-url`). El baseline (`V1__baseline_renaser.sql`, comentario sobre `participantes_programa`) es explícito: el programa de 90 días es obligatorio solo para APRENDIZ, opcional para el resto — un ADMIN que nunca se inscribió puede legítimamente no tener esa fila, y aun así tiene que poder administrar el calendario. **Confirmado contra el código viejo** (`repository.ts`): `findViewerProgressPercent`/`findViewerCellId` solo consultan `traineeProfile`/`mentorProfile` cuando el rol es TRAINEE/MENTOR y devuelven `0`/`null` sin tocar la base para el resto de roles — el rol del actor viaja siempre desde `usuarios` (vía el JWT/sesión), nunca depende de tener perfil de programa. Corregido: la query pasó a `FROM usuarios LEFT JOIN participantes_programa` — `rol`/`estado` (suspendido) salen siempre de `usuarios`; `diaPrograma` cae a `0` y `celulaId` a `null` cuando no hay fila de programa (mismos defaults que el código viejo); `zona` cae a `'America/Lima'` (el default de la propia columna en el baseline) — hoy ningún caso de uso de `calendar` consume `zona` todavía, el fallback existe solo para que el adaptador no tenga que inventar un `ZoneId` nulo. El puerto ahora solo devuelve `Optional.empty()` cuando el `UserId` no existe en `usuarios` — nunca por falta de perfil de programa. Cubierto por `ConsultarProgresoParticipanteCalendarPersistenceAdapterTest` (nuevo, Testcontainers): admin sin fila de participante aparece con los defaults en vez de desaparecer.

**Nota sobre `EventoControllerValidationTest`:** es el primer test `@WebMvcTest`/`MockMvc` de todo el repo (no solo de `calendar`) — no había convención previa para probar la capa web en aislamiento. Se usó `@WebMvcTest(EventoController.class)` + `@AutoConfigureMockMvc(addFilters = false)` (sin tocar el filtro de seguridad, que hoy permite todo bajo `/api/v1/**`) con los 9 casos de uso mockeados vía `@MockitoBean`. Es exactamente el nivel donde vivían los Defectos 1 y 2 — ninguna prueba con mocks del servicio (`EventoServiceTest`) podía haberlos visto, porque el servicio nunca ve un `@RequestBody` sin validar ni una deserialización JSON real.

**Lo que NO cambió y no había que tocar:** `Evento.rehydrate()` ya tenía la guarda contra `EnumSet.copyOf` con colección vacía (arreglada en una pasada anterior) — se le sumó cobertura explícita (`EventoTest.rehydrateConRolesDestinoVacioNoRevienta` y dos variantes más) porque no tenía ningún test que ejercitara ese camino, que es el más común en producción (solo la audiencia `ROLES` llena `roles_destino_evento`).

### 7.3 Cierre de la brecha de pruebas (2026-08-31)

Una auditoría midió `calendar` como el módulo peor cubierto del repo en las dos reglas duras de CLAUDE.MD §0.2/§0.3: **autorización negativa al 38 %** y **9 de 10 adaptadores de persistencia sin prueba de integración**. El diagnóstico era exacto: los guards existían — lo que faltaba era verificarlos. Se había probado un método representativo por servicio y no sus hermanos.

**No se encontró ningún guard genuinamente ausente.** Las 31 pruebas de autorización nuevas pasan contra el código de producción sin tocarlo: cada caso de uso ya rechazaba al rol sin permiso y al actor `SUSPENDIDO`. La única observación de seguridad que quedó abierta está en §7.4, y no es un guard faltante.

Total: **76 pruebas nuevas** — 31 de autorización negativa, 37 de integración con Testcontainers y 8 unitarias de adaptadores que no tocan la base. El módulo pasó de 74 a 150 pruebas; la suite completa, de 1670 a 1746. Cero cambios en `src/main`.

#### Autorización negativa — matriz completa

`NotAuthorizedException` es lo que `GlobalExceptionHandler` traduce a **403**. El guard vive en el servicio (no en el controller), así que la prueba vive en el servicio.

| Caso de uso | Guard | Rol sin permiso → 403 | Actor `SUSPENDIDO` → 403 |
|---|---|---|---|
| `ListarEventosParaVisorUseCase.listar` | `requireProgreso` + filtro de audiencia | ✅ omite el evento ajeno (nuevo) | ✅ nuevo |
| `ObtenerEventoUseCase.obtener` | `requireProgreso` + `puedeAcceder` | ✅ audiencia y elegibilidad (nuevos) | ✅ nuevo |
| `CrearEventoUseCase.crear` | `requireRolCreador` | ✅ ya existía (TRAINEE) + `MENTOR_LEAD` (nuevo) | ✅ nuevo |
| `ActualizarEventoUseCase.actualizar` | `requireRolCreador` + `requirePropioSiMentor` | ✅ ya existía (mentor ajeno) + rol (nuevo) | ✅ nuevo |
| `EliminarEventoUseCase.eliminar` | ídem | ✅ nuevos (rol + mentor ajeno) | ✅ nuevo |
| `CancelarOcurrenciaUseCase.cancelar` | ídem | ✅ nuevos | ✅ nuevo |
| `SolicitarUrlPortadaUseCase.solicitar` | ídem | ✅ nuevos | ✅ nuevo |
| `ConfirmarPortadaUseCase.confirmar` | ídem | ✅ nuevos | ✅ nuevo |
| `ConfirmarAsistenciaUseCase.confirmar` | `requireProgreso` + `puedeAcceder` | ✅ audiencia y elegibilidad (nuevos) | ✅ ya existía |
| `points.api.ProximoEventoFinder.proximoEventoDe` | `requireProgreso` + `puedeAcceder` | ✅ nuevo | ✅ ya existía |

`EventoServiceAutorizacionTest` (nuevo, 28 pruebas) recorre las 8 operaciones de `EventoService` con `@ParameterizedTest`, de modo que **un caso de uso nuevo no pueda quedarse sin las pruebas de sus hermanos**: se agrega una línea a la `@MethodSource` y las tres reglas (rol sin permiso, mentor sobre evento ajeno, actor suspendido) se le aplican solas. Vive aparte de `EventoServiceTest` — que sigue cubriendo el comportamiento funcional — para que ninguna de las dos clases pase el techo de 300 líneas de CLAUDE.MD §5.4.8.

> **Corregido 2026-09-26 (D-186).** Las filas de arriba nombran `requirePropioSiMentor` y «mentor ajeno»: ese guard ya no existe. Desde D-186 `EventoServiceAutorizacionTest` rechaza a MENTOR en las 6 operaciones como rol sin permiso (junto a TRAINEE y MENTOR_LEAD), y el caso «mentor sobre evento ajeno» pasó a «mentor aun sobre el evento de célula que él creó» (`mentorRechazadoAunSobreSuPropioEventoDeCelula`). También fija que ADMIN y ALCHEMIST siguen creando. Son 36 pruebas.

`MENTOR_LEAD` recibe 403 en las 6 operaciones administrativas. Es el comportamiento deliberado de la pregunta abierta #5 de §6 (no se le inventó alcance), ahora **fijado por una prueba**: si el negocio define su alcance, el test falla y obliga a revisitar la decisión en vez de dejarla derivar en silencio.

#### Integración — los 10 adaptadores de `adapter/out`

| Adaptador | Prueba | Qué verifica que un mock no puede |
|---|---|---|
| `EventoPersistenceAdapter` | `EventoPersistenceAdapterTest` (nuevo) | agregado multi-tabla completo; reemplazo de hijos al re-guardar, incluido el CASCADE `dias_semana_recurrencia → recurrencias_evento`; traducción `rol_id ↔ RolUsuario` contra `renaser.roles` (`RolesCatalogoCache`); convención de día de semana (ISO 1..7 en dominio, 0..6 en Postgres); filtros de `candidatosParaVisor`/`candidatosParaRecordatorios`, incluido el de `estado = 'PUBLICADO'`; CASCADE del baseline al eliminar |
| `ExcepcionPersistenceAdapter` | `ExcepcionPersistenceAdapterTest` (nuevo) | el UNIQUE `(evento_id, inicio_ocurrencia)` y el upsert que lo respeta reutilizando el id ya guardado en vez de intentar una segunda fila |
| `ConfirmacionPersistenceAdapter` | `ConfirmacionPersistenceAdapterTest` (nuevo) | upsert sobre la PK compuesta sin id propio (P-28), conservación de `creado_en`, y la clave `eventoId\|inicioOcurrencia` que `EventoService.listar` da por sentada |
| `RecordatorioPersistenceAdapter` | `RecordatorioPersistenceAdapterTest` (nuevo) | `INSERT ... ON CONFLICT DO NOTHING` idempotente y su conteo real de filas creadas (batch de pgjdbc); alcance exacto de cada cancelación; `borrarPendientesFuturos` respetando lo que ya estaba por salir |
| `NivelMembresiaPersistenceAdapter` | `NivelMembresiaPersistenceAdapterTest` (nuevo) | el orden por rango que `ProgresoNivel.resolverRango` da por sentado, y el mapeo de columnas (la tabla sigue sin seed, CL-2: el test siembra las suyas) |
| `ConsultarMiembrosCelulaCalendarPersistenceAdapter` | `ConsultarMiembrosCelulaCalendarPersistenceAdapterTest` (nuevo) | que el MENTOR de la célula entre en la audiencia aunque NO tenga fila en `participantes_programa` — el motivo entero de que este adaptador componga dos contratos públicos |
| `ResolverAudienciaMasivaPersistenceAdapter` | `ResolverAudienciaMasivaPersistenceAdapterTest` (nuevo) | la traducción de tres vocabularios (`RolUsuario` → `users.api.UserRole` → enum nativo `renaser.rol_usuario`), la misma clase de fallo que E-47 de `docs/BITACORA_ERRORES.md` |
| `ConsultarProgresoParticipanteCalendarPersistenceAdapter` | ya existía | ver §7.2, defecto 3 |
| `ResolverAudienciaCursoAdapter` | `ResolverAudienciaCursoAdapterTest` (nuevo, Mockito) | no toca la base — es un puente hacia `academy.api`; lo propio del adaptador es el filtrado en memoria de `filtrarConAcceso` |
| `ElegibilidadEventoNoOpAdapter` | `ElegibilidadEventoNoOpAdapterTest` (nuevo, sin Spring) | fija el NoOp deliberado de la pregunta abierta #1 de §6: si algún día se implementa el cálculo real, este test debe FALLAR — es su recordatorio, no un contrato a preservar |

> **Corregido 2026-09-27 (E-362).** La fila de arriba describe el NoOp que ya no existe: lo reemplaza `ElegibilidadSegunAudienciaAdapter`, fijado por `ElegibilidadSegunAudienciaAdapterTest` (debe fallar si el dueño define un criterio extra).

**Trampa registrada, respetada:** las migraciones `V4`/`V6`/`V9`/`V10` siembran catálogo de producción, así que la base de un test **no está vacía**. Toda aserción sobre listados usa `contains`/`doesNotContain` filtrando por el id creado en el propio test — nunca por índice ni `containsExactly` sobre la lista entera.

#### Lo que sigue pendiente

- **`FOR UPDATE SKIP LOCKED` con dos instancias del scheduler en paralelo.** `RecordatorioPersistenceAdapterTest` cubre la cola (encolado idempotente, vencidos, marcado de enviados, las tres cancelaciones) pero **no** la concurrencia real: hace falta un test con dos hilos y dos transacciones simultáneas para probar que nunca se despacha la misma fila dos veces. Es la garantía central de la cola y sigue sin verificar.
- **Test de reflexión de `@RequiresPermission`/`@PublicEndpoint`** (CLAUDE.MD §0.3, §12): sigue sin poder existir para este módulo — ver hallazgo 1 de la auditoría de arquitectura, más abajo. Los 9 endpoints de `EventoController` no declaran la anotación; la autorización es correcta como *mecanismo* (y ahora está probada) pero no es auditable a nivel de endpoint. Adoptar la anotación es un cambio de código de producción, fuera del alcance de una pasada de pruebas.

### 7.4 Observación de seguridad abierta — NO es un guard faltante

`ConfirmarPortadaUseCase.confirmar(actor, eventoId, ruta)` acepta la `ruta` tal como la manda el cliente y no verifica que corresponda al prefijo que `SolicitarUrlPortadaUseCase` acaba de generar (`calendar/{eventoId}/portada-*`). El guard de autorización SÍ está y ahora está probado (`requireRolCreador` + `requirePropioSiMentor`), pero un MENTOR — rol deliberadamente acotado a su propia célula — puede fijar como portada de su evento cualquier objeto del bucket `renaser-files` y después leerlo por la URL prefirmada que devuelve `EventoService.coverUrlDe`.

**No se corrigió**, por dos razones. Primera: no es un olvido de `calendar`. Ningún módulo de los que usan `AlmacenamientoPort` valida el prefijo de la ruta confirmada — `community`, `habits`, `onboarding`, `phasecontracts`, `rocks`, `support` y `users` siguen el mismo patrón (búsqueda de validación de prefijo en `src/main/java`: sin resultados). Segunda: arreglarlo solo acá dejaría el resto igual, y es un cambio de producción fuera del alcance de esta tarea. Se reporta para que se decida una vez, para todos los módulos a la vez.

> **Corregido 2026-09-26 (D-186).** Esta sección quedó vieja por dos lados. (1) En `calendar` el agujero ya está cerrado desde el 2026-09-18: `EventoService.exigirPortadaDeEsteEvento` rechaza toda ruta que no empiece con `calendar/<eventoId>/` (pruebas `portadaDeOtroEventoSeRechaza`/`portadaDelPropioEventoPasa`). (2) El actor que describe —un MENTOR sobre sus propios eventos— ya no existe: desde D-186 el mentor no administra el calendario. Lo que dice sobre los otros módulos no se revisó en este cambio.

## Auditoría de arquitectura (2026-08-28) — agente automático

Alcance: solo lectura sobre `src/main/java/com/renaser/os/calendar/`, sin correr `./mvnw`. Comparado contra CLAUDE.MD §5.1/§5.1.2/§5.4.

### Hallazgos

1. **Endpoints de `EventoController` sin `@RequiresPermission`/`@PublicEndpoint`** — `src/main/java/com/renaser/os/calendar/infrastructure/adapter/in/rest/evento/EventoController.java:52-189`. La anotación ya existe y se usa en el repo (`src/main/java/com/renaser/os/users/infrastructure/adapter/in/rest/accountrequest/AccountRequestController.java`), pero `calendar` no la adoptó en ninguno de los 9 endpoints. El test de reflexión que CLAUDE.MD §0.3/§12 exige ("falla si un endpoint no declara `@RequiresPermission` ni `@PublicEndpoint`") no puede existir todavía para este módulo sin que falle. Autorización real hoy vive en `AccesoEventoService`/`EventoService` (guard clauses de rol + `NotAuthorizedException`), que es correcto como *mecanismo*, pero no está declarada de forma auditable a nivel de endpoint.

2. **`RecordatorioService.generarParaEvento` supera el techo de 40 líneas** — `src/main/java/com/renaser/os/calendar/application/services/RecordatorioService.java:112-160` (49 líneas). Concentra: expansión de ocurrencias, resolución de destinatarios, anuncio, cálculo de instantes de recordatorio por ocurrencia y encolado — varias responsabilidades en un único método privado. Candidato a extraer, p. ej., el bloque de las líneas 137-158 (recordatorios por ocurrencia) a un método con nombre propio (`encolarRecordatoriosDeOcurrencia(...)`).

3. **`EventoService` agrupa 8 casos de uso en una sola clase** (`ListarEventosParaVisorUseCase`, `ObtenerEventoUseCase`, `CrearEventoUseCase`, `ActualizarEventoUseCase`, `EliminarEventoUseCase`, `CancelarOcurrenciaUseCase`, `SolicitarUrlPortadaUseCase`, `ConfirmarPortadaUseCase`) — `src/main/java/com/renaser/os/calendar/application/services/EventoService.java:48-51`. 340 líneas de archivo / ~293 de clase, todavía bajo el techo duro de 300 pero por encima del objetivo de 150, y en tensión directa con CLAUDE.MD §5.4.8 ("una clase por caso de uso, no un `Service` con 30 métodos"). No es una violación de línea de código sino de SRP: los 8 casos de uso comparten mucha lógica de autorización (`requireRolCreador`, `requirePropioSiMentor`), que ya está bien extraída — pero eso mismo sugiere que se podría partir en clases más chicas que reciban esos helpers compartidos (o promoverlos a un colaborador, similar a como ya se hizo con `AccesoEventoService`) en vez de una clase que implementa 8 interfaces `port/in`.

4. **`domain/model/evento/` tiene 16 clases sueltas**, por encima de la señal de alarma de ~10 (CLAUDE.MD §5.1.2): `EstadoEvento`, `Evento`, `EventoId`, `Excepcion`, `ExpansorOcurrencias`, `FrecuenciaRecurrencia`, `Ocurrencia`, `Recurrencia`, `ReglaRecordatorio`, `ReglasPorTipoEvento`, `ResolverAudiencia`, `RolUsuario`, `TipoAudiencia`, `TipoEvento`, `TipoReglaRecordatorio`, `TipoUbicacion`. Aplicando la regla corregida de §5.1.2 (subcarpeta = agregado, no capa), la mayoría de estas clases sí son legítimamente parte de un solo agregado (`Evento` + sus value objects/enums de recurrencia y ocurrencia) y no ameritan partirse. La excepción real es `RolUsuario` (y en menor medida `TipoAudiencia`): se usan también fuera del agregado `Evento` — en `application/services/AccesoEventoService.java`, `application/ports/out/participante/ConsultarProgresoParticipanteCalendarPort.java`, `infrastructure/adapter/out/persistence/participante/RolUsuarioSqlMapper.java` — es decir, son vocabulario compartido del módulo (rol del participante), no un detalle del agregado `Evento`. Vale evaluar si `RolUsuario` debería vivir en un lugar más neutral (p. ej. junto a `nivelmembresia`/`recordatorio`, o en la raíz de `domain/model/`) en vez de en `domain/model/evento/`. No es una violación de la regla de subcarpetas (sigue siendo plano, sin subdividir por capa), es una observación de ubicación.

5. **Sin MapStruct en todo el módulo** — `grep -rl org.mapstruct` no encontró nada bajo `calendar/`. `EventoPersistenceMapper.java` (146 líneas) mapea `EventoJpaEntity ↔ Evento` completamente a mano. CLAUDE.MD §5.4.5/§6 fija MapStruct como la herramienta decidida para esa frontera específica en los 14 módulos. No es un error funcional (el mapeo a mano es más verboso pero igual de seguro), pero es una inconsistencia con la convención documentada — vale una decisión explícita: ¿se porta `calendar` a MapStruct en esa frontera, o se deja constancia de que el mapeo multi-tabla del agregado (`eventos` + `recurrencias_evento` + `dias_semana_recurrencia` + `roles_destino_evento` + `reglas_recordatorio_evento`) es un caso legítimo de excepción?

### Verificado sin hallazgos

- **`domain/` no importa `org.springframework.*` ni `jakarta.persistence.*`** en ningún archivo del módulo (`grep` limpio).
- **`domain/` no loguea** — sin `Logger`/`log.` en ningún archivo de `domain/`.
- **Lombok en `domain/`** limitado al subconjunto permitido: `Evento.java:26-29` y `RecordatorioEvento.java:24-27` usan solo `@Getter @Accessors(fluent = true) @AllArgsConstructor(access = AccessLevel.PRIVATE) @EqualsAndHashCode(of = "id")`. Sin `@Data`/`@Setter`/`@NoArgsConstructor` público en ningún archivo de dominio.
- **Nombres prohibidos** (`Util`/`Helper`/`Manager`/`Processor`/`Data`/`Info` sueltos): ninguno encontrado (los únicos matches de `find -iname "*Info.java"` son los dos `package-info.java`, que es la convención estándar de Java, no una clase de negocio).
- **`domain/model/` sí está correctamente separado por agregado**: `evento/`, `confirmacion/` (`Confirmacion`, `EstadoConfirmacion`), `nivelmembresia/` (`NivelMembresia`, `ProgresoNivel`) y `recordatorio/` (`RecordatorioEvento`, `CalculadoraRecordatorios`, `InstanteRecordatorio`) son 4 agregados independientes, cada uno con su propio puerto/repositorio — cumple la regla corregida de §5.1.2.
- **`EventoController` es "tonto" por endpoint**: los 9 métodos de ruta miden entre 3 y 4 líneas cada uno, ninguno inyecta un puerto `out` ni un repositorio, ninguno tiene `@Transactional` ni un `if` de regla de negocio. Sí concentra ~40 líneas de mapeo wire→comando en métodos privados (`aComandoCrear`/`aComandoActualizar`/`recurrenciaDe`/`rolesDestinoDe`/`reglasDe`) — es "Full Mapping" a mano tal como exige §5.4.1/§5.4.5 para la frontera web, no lógica de negocio, así que no viola la regla de controller tonto, pero es la parte más larga del archivo.
- **Ningún otro método relevado supera 40 líneas** salvo el de hallazgo 2 (`EventoService.actualizar` con 36 líneas es el segundo más largo, dentro del techo).
- **Ningún archivo del módulo supera 300 líneas** (`EventoService.java` con 340 líneas de archivo es el más grande, pero cuenta imports/comentarios; el cuerpo de clase real es ~293 líneas).

## 8. Eventos entre dos días locales, para los huecos de horario (spec 015, D-289, 2026-10-29)

`EventosDelParticipanteFinder.entre(persona, desde, hasta)` (nuevo) devuelve las ocurrencias visibles entre dos DÍAS LOCALES
de la persona, pasados o por venir: `proximosDias` solo mira hacia adelante desde hoy y los huecos necesitan también los
días ya vividos de la semana. Mismo caso de uso que `GET /calendar/events` (audiencia, recurrencias, excepciones y respuesta
«Voy»/«No voy»), mismo tope de 90 días. Vienen las ocurrencias que EMPIEZAN dentro del rango (como `proximosDias`): quien
necesite el pedazo de un evento que cruza la medianoche pide un día antes. `mentoring` descarta las de «No voy».

## Eventos por formación (spec 024, D-301, 2026-10-31)

Spec 024 (D-301, 2026-10-31): contrato completo en `specs/024-comunidad-por-formacion/contracts/comunidad-api.md`. `eventos.formacion` (V137); «Voy», recordatorios y asistencia la heredan del evento. La lista, el detalle, «Voy», la asistencia, «Próximo evento» y «Mi agenda» filtran por el alcance (lo de otra formación es inexistente) y la audiencia (todos, nivel, curso, roles, grupo) se resuelve dentro de la formación del evento. Administración elige la formación al crear. El aviso push de un evento no cambia de ruta.

## Enlace de Meet automático (spec 040, D-321, 2026-11-04)

Un evento puede pedir `crearEnlaceMeet` (la sala queda siempre abierta, `accessType=OPEN`: corregido 2026-11-05, ya no hay `accesoSalaMeet`; si un cliente lo manda se ignora) en lugar de que alguien pegue el link a mano.
Todo vive en `calendar/` y se prende con la funcionalidad `eventos.meet` (Soporte TI), que **nace apagada**.

- **Flujo.** `EventoConSalaDeMeetService` (no transaccional) envuelve los casos de uso de siempre: guarda el evento, y DESPUÉS le pide a Google las salas
  (`SincronizadorDeSalas` → `PasosConGoogle` → `SalaDeReunionPort`). Nada de lo que falle en Google pierde el evento; la fila de `eventos_meet` queda con su
  estado (`CREADO`, `PENDIENTE`, `FALLIDO`, `PENDIENTE_DE_SINCRONIZAR`, `BORRADO`) y el proceso de fondo reintenta (1, 2, 4… hasta 15 minutos, máximo 8).
- **Una sala por fecha.** `PlanDeSalas` (dominio, puro) compara las fechas deseadas (`OcurrenciasDeseadas`, ventana de 60 días, zona del evento) con las
  filas existentes y dice qué crear, actualizar, ajustar o borrar. El id del evento de Google se deriva del de Renaser (`IdDeEventoDeGoogle`): reintentar
  no duplica y un 409 toma la sala que ya existe.
- **Acceso.** Se pide a la Meet REST API (`config.accessType` OPEN/TRUSTED) y se LEE de vuelta; el evento muestra `accesoAplicado` solo si Google lo confirmó.
- **Cuenta.** `integracion_google` (una fila): permiso permanente cifrado con AES-256-GCM (`AesGcmCifrado`, clave en SSM), calendario propio «Renaser 90 días».
  Conectar/desconectar/ver: `/api/v1/admin/integraciones/google` (solo ADMIN y ALCHEMIST); regreso de Google: `/api/v1/integraciones/google/callback`
  (público, protegido por el `state` de un solo uso, hash en la base, 15 minutos, PKCE S256).
- **Qué ve la app.** `GET /api/v1/calendar/events/meet/status` (disponibilidad y motivo), `meet` en la respuesta de un evento (solo ADMIN y ALCHEMIST),
  el link de cada fecha en el listado de ocurrencias y `POST /{id}/meet/retry`.
- **Privacidad.** A Google solo viajan el id, el título, el inicio, el fin y la zona; nunca invitados, audiencia ni descripción.

## Avisos de mensaje en la misma cola (spec 041, D-322, 2026-11-04)

`recordatorios_evento` lleva también los **avisos de mensaje** (chat de soporte y WhatsApp): 1 día, 1 hora, 30 y 10 minutos antes de cada ocurrencia, por persona y solo los que todavía llegan a tiempo (`renaser.eventos.mensajes.antelaciones-min`). Son independientes de las reglas del aviso del teléfono: `calendar` solo decide QUÉ y CUÁNDO (`PlanDeMensajesDelEvento`); `notifications` decide a quién y por dónde. Dos columnas nuevas (V167): `aviso_en_app` (`true` para todo lo anterior) y `mensaje_min_antes`; si una regla del teléfono cae en el mismo instante, es **una fila** con las dos marcas. El evento publicado (`RecordatorioEventoDebidoEvent`) suma `avisoEnApp`, `avisoDeMensajeMin`, `formacion`, `enlace` y `lugar` (el enlace o la dirección se leen del evento al despachar). Ni el formulario del evento ni la tabla `eventos` cambian. Detalle y decisiones en `docs/MODULOS_A_AVANZAR.md` §8, D-322.
