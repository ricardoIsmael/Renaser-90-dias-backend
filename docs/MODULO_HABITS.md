# Módulo `habits` — hábitos, Santuario, Día sin celular, radar, espíritu, diario

**Fecha:** 2026-08-24
**Ola:** 2 (núcleo del producto) — depende de `users` (via query propia, sin import Java) y `points` (via `points.api`)
**Documentos hermanos:** `CLAUDE.MD` (cómo), `docs/historial/PLAN_DE_MODULOS.md` §"3. habits" (semilla), `docs/MODULOS_A_AVANZAR.md` (qué y en qué orden), `docs/MODULO_POINTS.md` / `MODULO_PHASECONTRACTS.md` / `MODULO_SUPPORT.md` (ejemplos vivos de convención)

**Alcance real de esta pasada:** este es, con diferencia, el módulo más grande del backend (9 agregados, 21 tablas). Dado el tamaño, se priorizó explícitamente — ver §0.6 de CLAUDE.MD ("decidir, avanzar y avisar qué se asumió") — en este orden: (1) el esqueleto de los 9 agregados, (2) `registro/` y `santuario/` (SesionBloqueo + RachaSinCelular) **100% implementados con tests exhaustivos**, por ser el mayor riesgo y mayor valor, (3) el resto con CRUD básico o solo dominio. El detalle de qué quedó en cada nivel está en §6.

**Actualización 2026-08-24 (D-41 — dejar de depender de Supabase):** el agregado `radar/` (Código Renaser) pasó de "solo dominio" a **completo** (puertos, `RadarService`, controller, persistencia, tests unitarios + integración + seguridad). Ver §8. El resto de lo dicho arriba (qué quedó en cada nivel para los otros 8 agregados) no cambió.

**Actualización 2026-08-24 (D-43 — % de hábitos EN LOTE para el ranking general):** nuevo `habits.api.PorcentajeHabitosFinder`, que expone el % de cumplimiento de hábitos de Ley VI en una sola consulta para N participantes (evita el N+1 que tumbaba el ranking general viejo). Ver §9.

---

## 0. Paso 0 — reglas exactas extraídas del código viejo (D-33)

Repo viejo clonado en `C:\Users\Usuario\Documents\Backend90dias\RenaserBack`. Todas las citas son archivo:línea contra ese clon.

### 0.1 Puntos por hábito (`src/features/habits/points.ts`)

Ya extraído literal en `docs/MODULO_POINTS.md` §2.1 — se implementó en `habits/domain/model/registro/ResultadoOtorgamiento.java`, no en `points` (esa es la responsabilidad de `habits`, `points` solo aplica el delta):

- `HABIT_FULL_POINTS=10` (points.ts:38), `GRACE_WINDOW_MINUTES=10` (points.ts:41), `GRACE_POINT_STEP_MINUTES=2` (points.ts:44), `GRACE_MIN_POINTS=5` (points.ts:47): `max(5, 10 − floor(minutosTarde/2))` (points.ts:112-117).
- `EXTENSION_WINDOW_HOURS=3` DEFAULT, por-hábito via `evidenceExtensionHours` (points.ts:59), `EXTENSION_POINTS=3` fijos (points.ts:62).
- Pasado gracia+extensión: EXPIRED, 0 puntos, bloqueado.
  > **Corregido 2026-10-06 (D-259).** Esa línea es la regla del repo viejo y ya no rige. Hoy, pasada gracia+extensión,
  > el registro **sigue PENDIENTE** y se completa con **0 puntos** (`LATE_HABIT`) hasta el fin de **su día local**;
  > recién al terminar ese día el barrido lo pasa a `EXPIRADO` (E-534), y un `EXPIRADO` ya no se registra ni acepta
  > evidencia (409 «Este hábito era del 5 de octubre; ese día ya cerró y no se puede registrar.»). Regla confirmada
  > por el dueño: «un hábito se puede registrar durante su día aunque se le haya pasado la hora; solo los del día».
- `resolveHabitAward(deadline, deliveredAt, extensionWindowMinutes)` (points.ts:100-125) → `ResultadoOtorgamiento.calcular(instanteAncla, entregadoEn, extension)`, 1:1.

### 0.2 Ventana de entrega (`service.ts:280-420`)

- `HabitWindow.anchorInstant` (service.ts:310-322): hora FIN si existe, hora INICIO si no ("sin hora de fin, el ancla es la hora de inicio" — fallback del cliente móvil que el backend viejo no tenía hasta el 2026-08-07, corregido porque "16 de los 21 hábitos activos" no tenían hora fin).
- `limitInstantFor` (service.ts:285-299): ventanas que cruzan medianoche (22:00→02:00) ponen la hora fin al día siguiente si `triggerTime` no es anterior a `limitTime`.
- `effectiveExtensionMs` (service.ts:355-371): la extensión configurada se recorta contra `medianocheSiguiente − GRACIA`, nunca promete más de lo que el cron nocturno (barrido ciego de PENDING) va a respetar.
- Traducido 1:1 a `habits/domain/model/registro/VentanaEntrega.java` — **100% pure domain** (solo `java.time.*`, sin Spring/JPA), con `VentanaEntregaTest` cubriendo cada borde (sin horario, solo inicio, hora fin como ancla, cruce de medianoche, recorte de extensión, extensión nunca negativa, borde exacto de `vencida()`).

### 0.3 Máquina de estados del track (`service.ts:1549-1734`, `completeTrackWithOptions`)

- PENDING/IN_PROGRESS/COMPLETED/FAILED/EXPIRED (comentario cabecera service.ts:1-27).
- "FAILED and EXPIRED tracks cannot be completed" (service.ts:11, guards en 1594-1608).
- La ventana vencida marca EXPIRED de forma **lazy** al intentar completar (`requireHabitWindowOpen`, service.ts:459-470) — traducido a `RegistroHabito.expirar()` llamado desde `RegistroService.completar()` antes de rechazar.
- `applyHabitAward` (service.ts:497-529): **sin ventana (`window == null`), NO se otorgan puntos** — ni siquiera los 10 de "a tiempo". Traducido literal: `RegistroService.completar()` deja `puntos=0` y no llama a `AjustarPuntosPort` cuando `resolverVentana()` devuelve `null`.
- Motivo de puntos: `EXTENDED → HABIT_EXTENDED`, cualquier otro (`ON_TIME`/`GRACE`) `→ HABIT_COMPLETED` (service.ts:521) — `LATE_HABIT` es legado, no se usa.

### 0.4 Santuario / BLOQUEO (`blocking.ts`, completo)

Ver §2 de la investigación previa a este documento. Constantes: `DEFAULT_MIN_DURATION_MIN=30` (blocking.ts:16), `BREAK_PENALTY_POINTS=10` (blocking.ts:17), `COMPLETE_GRACE_MS=5min` (blocking.ts:18). `startBlockSession`/`completeBlockSession`/`breakBlockSession` (blocking.ts:99-232) traducidos 1:1 a `SesionBloqueo` (domain) + `SantuarioService` (application), con las mismas guardas: no antes de `triggerInstant`, mínimo de duración, gracia de 5 min tras `limitInstant`, idempotencia (completar ya-completada / romper ya-rota devuelven éxito sin re-ejecutar).

> **Corregido el 2026-09-22.** Esta línea terminaba en «penalización de −10 puntos SIEMPRE al romper
> (`penaltyApplied: true` sin excepción)». Ya no: romper el Santuario **no descuenta puntos**. Era la
> única resta automática del backend y el dueño decidió que no se resta nada — el registro queda
> `FALLIDO` y eso es todo, igual que la racha sin celular (§1.5, honor-based). La constante
> `SesionBloqueo.PENALIZACION_ROTURA_PUNTOS` se eliminó; `MotivoPuntos.SANCTUARY_BREAK` se conserva
> solo para poder leer las filas históricas de `ajustes_puntos`.

### 0.5 Día sin celular (`phoneFree.ts` + `phoneFreeLadder.ts`, completo)

Ver la investigación previa. `MILESTONES=[3,6,9,12,15,18,21,24]` (phoneFreeLadder.ts:27), `FULL_CYCLE_MINUTES=1440`, `MIN_CLOSABLE_MINUTES=180` (phoneFree.ts:57), `milestoneFor`/`isFullCycle`/`closeDeadlineFor` (phoneFreeLadder.ts:51-152) traducidos 1:1 a `RachaSinCelular`. Honor-based: romper NUNCA penaliza (phoneFree.ts:23-28, "Fallar un hito parcial no castiga"). Solo el ciclo completo (≥1440 min) otorga 10 puntos fijos, **medido por duración, no por puntualidad** — nunca pasa por `ResultadoOtorgamiento` (comentario explícito, phoneFree.ts:328-331). `releaseTrack` (phoneFree.ts:441-450): el track vuelve a PENDIENTE si es el track de HOY, EXPIRADO si no — traducido a `RegistroHabito.liberar(esDeHoy, ahora)`.

### 0.6 Áreas investigadas para las que se optó por una simplificación deliberada

Un agente de investigación en background analizó completos, con citas exactas, `habitStaggering.ts`+`staggerService.ts` (escalonamiento por lotes, ~1470 líneas), `weeklyChoice.ts` (elección de día semanal), `blocking.ts`+`limits.ts` (topes de edición), `renameableKeys.ts` (renombre de claves del catálogo), el cron `daily-reset` completo paso a paso, y `attachmentMedia.ts`/`attachmentStorage.ts`/`attachmentUrl.ts` (adjuntos de guía). El detalle completo con cita archivo:línea de cada regla quedó en el hallazgo del agente (no se transcribe entero acá por espacio) — se resume qué se decidió hacer con cada uno en §6.

---

## 1. Qué se construyó — estructura real

```
habits/
├── package-info.java                          @ApplicationModule("Habits")
├── api/                                        @NamedInterface("api")
│   ├── HabitoCompletadoEvent.java
│   ├── SantuarioRotoEvent.java
│   └── RachaCompletadaEvent.java
├── domain/model/
│   ├── habito/           Habito, HabitoId, AmbitoHabito, TipoHabito, TipoDia, ExigenciaEvidencia, PlantillaHabitoPersonal
│   ├── horario/          HorarioHabito, HorarioHabitoId
│   ├── guia/              GuiaHabito, AdjuntoGuia, SeccionGuia, TipoMedioGuia, *Id           (solo dominio, ver §6)
│   ├── registro/          RegistroHabito, EstadoRegistro, VentanaEntrega, ResultadoOtorgamiento, FaseOtorgamiento, RegistroHabitoId
│   ├── preferencia/       PreferenciaHorario, CambioHorarioPendiente, CuotaEdicionHorario     (completo desde §12.1/§20)
│   ├── santuario/         SesionBloqueo, EstadoSesionBloqueo, MotivoSalidaBloqueo, RachaSinCelular, EstadoRacha, RachaSinCelularId
│   ├── espiritu/           RegistroEspiritu, EstadoRegistroEspiritu, RegistroEspirituId        (solo dominio, ver §6)
│   ├── radar/              RegistroRadar, RegistroRadarId                                       (COMPLETO — ver §8)
│   └── diario/             EntradaDiario, TipoEntradaDiario, EntradaDiarioId                    (solo dominio, ver §6)
├── application/
│   ├── ports/in/registro/     ConsultarTracksDelDiaUseCase, GenerarTracksDelDiaUseCase, CompletarRegistroUseCase, ExpirarRegistrosVencidosUseCase
│   ├── ports/in/santuario/    Iniciar/Completar/RomperSesionBloqueoUseCase, Iniciar/Cerrar/RomperRachaUseCase, ExpirarRachasVencidasUseCase
│   ├── ports/in/radar/        RegistrarCheckInRadarUseCase, ConsultarUltimoRadarUseCase, ConsultarHistorialRadarUseCase
│   ├── ports/out/{registro,habito,horario,preferencia,santuario,espiritu,radar,diario}/  Load/Save por agregado
│   ├── ports/out/participante/  ConsultarProgresoParticipanteHabitsPort, ListarParticipantesActivosPort
│   └── services/    RegistroService, SantuarioService, RachaService, RadarService
└── infrastructure/adapter/
    ├── in/rest/{registro,santuario,racha,radar}/    HabitTrackController, SantuarioController, RachaController, RadarController
    ├── in/scheduler/    ExpirarRegistrosScheduler (+ HabitsSchedulingConfig)
    └── out/persistence/{registro,santuario,habito,horario,preferencia,participante,radar}/    JPA + mapper a mano + adapter
```

Tests: `domain` (unit puro, sin Spring — `ResultadoOtorgamientoTest`, `VentanaEntregaTest`, `RegistroHabitoTest`, `SesionBloqueoTest`, `RachaSinCelularTest`, `RegistroRadarTest`), `application/services` (unit con Mockito — `RegistroServiceTest`, `SantuarioServiceTest`, `RachaServiceTest`, `RadarServiceTest`), `infrastructure/.../persistence` (IT con Testcontainers — `RegistroHabitoPersistenceAdapterTest`, `SantuarioPersistenceAdapterTest`, `RegistroRadarPersistenceAdapterTest`).

---

## 2. Decisiones propias de este módulo

- **H-1 — `MotivoPuntos` ya vivía en `points.api` al construir `habits`.** El encargo me autorizaba a mover `points.domain.model.ajuste.MotivoPuntos` a `points.api` si hacía falta para no romper `ArchitectureTest` (mismo problema de fuga que documentaron `phasecontracts`/`support` con `users.api.UserSummary`). Al llegar a esa parte, el módulo `rocks` (construido en paralelo, primer consumidor real según su propio javadoc, decisión RK-1) ya lo había hecho — de forma más limpia que mi plan (un solo enum en `points.api`, sin copia paralela en `domain`). `habits` simplemente consume `com.renaser.os.points.api.MotivoPuntos` directamente. No hizo falta ningún cambio en `points/**` de mi parte.
- **H-2 — Completar Santuario SÍ otorga puntos, con la misma escala que un hábito común.** El repo viejo (`blocking.ts`, `completeBlockSession`) **no llama a `resolveHabitAward`/`awardTrackPoints`** al completar una sesión — solo `breakBlockSession` toca puntos (penalización). Esto puede ser un vacío real del sistema viejo o un award que ocurre en otro punto no localizado en el paso 0. Se decidió (menor, CLAUDE.MD §0.6) que `SantuarioService.completar()` SÍ otorgue puntos con `ResultadoOtorgamiento` sobre la hora límite del horario, por consistencia con el resto del sistema — **no confirmado por negocio**, ver pregunta abierta §5.
- **H-3 — `PHONE_FREE_DAY` como clave de sistema, verificada literal** contra `phoneFreeKeys.ts:12` (no asumida).
- **H-4 — `ConsultarProgresoParticipanteHabitsPort` es una copia PROPIA** del patrón de `phasecontracts` (query nativa sobre `participantes_programa`+`usuarios`, enum `RolParticipante` local), no una reutilización de la de `phasecontracts` ni de `users.api` — exactamente la instrucción del encargo, misma deuda documentada en 3 módulos ahora.
- **H-5 — Generación de tracks (`GenerarTracksDelDiaUseCase`) por participante, no por lote global.** El cron viejo (`dailyReset`, service.ts:2636-2820) procesa TODOS los aprendices activos en una sola pasada, agrupados por timezone, con Sunday/Intoxication resolution, filtro de elección semanal y filtro de escalonamiento. Implementar eso completo era el 60% del riesgo de todo el módulo. Se implementó en cambio un caso de uso por participante (`RegistroService.generar(participanteId, fecha)`) que resuelve catálogo+horario+idempotencia, y se documenta como **incompleto para uso en producción a escala** — el scheduler de expiración (`ExpirarRegistrosScheduler`) NO llama a este caso de uso todavía (solo expira, no genera). Ver deuda D-H1 en §6.
- **H-6 — `TipoDia` resuelto solo como DOMINGO/DISCIPLINA por día de calendario; la intoxicación es una regla de exigencia, no un tipo de día (D-169).** Los Ciclos de Intoxicación Consciente —días 8-10 (VER), 17-19 (CORTAR) y 26-28 (RENASER), de la especificación del cliente, confirmados por el dueño el 2026-09-25— viven en `CicloIntoxicacion` y los aplica `Habito.esOpcionalEnDia(diaPrograma)`: en esos días cada registro nace con `es_opcional = true` salvo los hábitos `obligatorio_en_intoxicacion` (POST DIARIO EN COMUNIDAD, ya marcado en V4). El día de programa es el que `users` deriva de las fechas en la zona de la persona, con `dias_ajuste_programa`. `TipoDia.INTOXICACION` sigue sin asignarse a propósito: el tipo del día decide qué horario rige y los registros lo reusan para volver a encontrarlo (ventana de puntos, avisos, Santuario); un día de intoxicación conserva su horario de siempre.
  > **Corregido 2026-09-25 (D-169).** Decía: «`INTOXICACION` (ciclos fijos del programa) no se implementó — el paso 0 no alcanzó a extraer `INTOXICATION_CYCLES` con precisión suficiente para no inventarlo. `TipoDia.INTOXICACION` existe en el enum (fiel al baseline) pero ningún caso de uso lo asigna todavía.» Los ciclos los trajo la especificación del cliente (`docs/CUMPLIMIENTO_REQUISITOS.md` §2), no el código viejo.
- **H-7 — Sin escalonamiento (`habitStaggering.ts`) ni elección de día semanal (`weeklyChoice.ts`) en `GenerarTracksDelDiaUseCase`.** Un hábito con `eleccionDiaSemanal=true` genera track TODOS los días que su horario aplique, no solo el día elegido — documentado explícitamente, no oculto (ver §6, D-H2/D-H3).

---

## 3. Endpoints construidos

Actor resuelto por header `X-Actor-Id` (temporal, D-29 de `users`, sin autenticación real por B-2 — mismo patrón que `points`/`phasecontracts`/`support`). Autoservicio estricto: el participante solo opera sobre sus propios tracks/sesiones/rachas.

| Método | Ruta | Descripción |
|---|---|---|
| GET | `/api/v1/habit-tracks/today` | Tracks del día del actor |
| GET | `/api/v1/habit-tracks/day?date=` | Tracks de un día YA CERRADO de la semana en curso del actor, misma forma que `/today`; solo lectura (D-288, §11.1) |
| POST | `/api/v1/habit-tracks/{id}/complete` | Completa un registro (no-BLOQUEO) |
| POST | `/api/v1/habit-tracks/{id}/santuario/start` | Inicia sesión de Santuario |
| POST | `/api/v1/habit-tracks/{id}/santuario/complete` | Completa la sesión (idempotente si ya COMPLETADA) |
| POST | `/api/v1/habit-tracks/{id}/santuario/break` | Rompe la sesión (−10 puntos, siempre) |
| POST | `/api/v1/habit-tracks/{id}/phone-free/start` | Inicia racha sin celular |
| POST | `/api/v1/habit-tracks/phone-free/complete` | Cierra la racha activa del actor |
| POST | `/api/v1/habit-tracks/phone-free/break` | Rompe la racha activa (sin penalización) |
| POST | `/api/v1/radar` | Registra un check-in de Código Renaser (§8) |
| GET | `/api/v1/radar/latest` | Timestamp del último check-in del actor (gating de horario, ver §8) |
| GET | `/api/v1/radar/history?cursor=` | Historial paginado por cursor, 84 por página desde D-286 (eran 20; §8) |

**Contrato viejo no verificado 1:1** contra `docs/API_CONTRACT.md`/`docs/MOBILE_HABITS_API.md` del repo viejo — no se abrieron esos archivos en esta pasada por límite de tiempo frente al tamaño del módulo. Las rutas se diseñaron por analogía con `blocking.ts`/`phoneFree.ts` (`POST .../phone-free/start|complete|break`, coincide con los comentarios de esos archivos) pero **esto es una desviación potencial sin verificar**, documentada explícitamente en vez de asumida como correcta.

---

## 4. Integración con `points` (CLAUDE.MD §9.1)

`RegistroService.completar()`, `SantuarioService.completar()`/`.romper()` y `RachaService.cerrar()` llaman a `points.api.AjustarPuntosPort.ajustar(...)` **sincrónicamente, dentro del mismo método `@Transactional`** que completa/rompe el registro — nunca por evento. Si la transacción hace rollback (p. ej. el `save` del ajuste de puntos falla), el cambio de estado del registro también se revierte (mismo `PlatformTransactionManager`, mismo datasource — igual garantía que documenta `MODULO_POINTS.md` Q-5).

Los eventos `HabitoCompletadoEvent`/`SantuarioRotoEvent`/`RachaCompletadaEvent` SÍ se publican (para `notifications`, Ola 3, que no existe todavía) pero **no** son el mecanismo de actualización de puntos.

**`radar` es la excepción: no toca `points` en absoluto.** Ni en el backend viejo (`daily-checkin/service.ts`, revisado completo en el paso 0 de §8) ni en `radar.ts` (cliente actual) hay ningún cálculo de puntos asociado al Código Renaser — es un registro de auto-observación, no una tarea puntuable. `RadarService` no inyecta `AjustarPuntosPort` ni publica eventos.

---

## 5. Preguntas abiertas (CLAUDE.MD §0.6)

1. **¿Completar el Santuario debe otorgar puntos?** (H-2). El repo viejo no lo hace explícitamente en `completeBlockSession`. Se asumió que sí, por consistencia — a confirmar.
2. ~~**¿Cuáles son los ciclos exactos de `INTOXICACION`?**~~ **Resuelta e implementada (D-169, 2026-09-25):** días 8-10, 17-19 y 26-28, todos los hábitos opcionales salvo la publicación diaria en comunidad (ver H-6). Quedan abiertas cuatro preguntas derivadas, registradas en D-169: si la bandera `obligatorio_en_intoxicacion` vuelve obligatorio a un hábito opcional de catálogo (se asumió que no), si los hábitos personales también se aflojan (se aplicó «todos», como dice la especificación), qué significan los horarios DISCIPLINA/INTOXICACION en esos días, y si se corrigen los registros de esos días generados antes del cambio.
   > **Corregido 2026-09-25.** Decía: «No se encontraron en el paso 0 con la precisión necesaria para implementarlos sin inventar. `TipoDia.INTOXICACION` queda sin ningún caso de uso que lo asigne.»
3. **¿El contrato REST viejo (`docs/API_CONTRACT.md`/`MOBILE_HABITS_API.md`) coincide con las rutas construidas en §3?** No verificado — ver la nota de §3.
4. **Roles permitidos por endpoint:** ningún endpoint de este módulo valida rol todavía más allá de "es el propio participante" (`requireSelf`) — no se replicó `requireActiveTrainee`/chequeo de rol TRAINEE explícito del repo viejo porque `ConsultarProgresoParticipanteHabitsPort.RolParticipante` está disponible pero no se usó para gatear (cualquier rol autoservicio puede operar sus propios tracks). A confirmar si corresponde restringir a TRAINEE. **Excepción: `radar` (§8) sí lo hace** — ahí el repo viejo era explícito (`requireRole(['TRAINEE'])` en ambas rutas) así que se replicó; queda como precedente para cuando se resuelva esta pregunta para el resto del módulo.
5. **(§8) ¿Un mentor/admin puede consultar el Código Renaser de un aprendiz?** El backend viejo tenía una ruta admin (`src/app/api/v1/admin/trainees/[id]/radar/route.ts`) fuera del alcance de este encargo (autoservicio estricto). No construida — ver D-H12.

---

## 6. Qué quedó explícitamente sin cubrir (honestidad de alcance, CLAUDE.MD §0.2/§0.6)

| # | Deuda | Detalle |
|---|---|---|
| D-H1 | `GenerarTracksDelDiaUseCase` no está wireado a ningún scheduler | Existe el caso de uso (por participante), pero `ExpirarRegistrosScheduler` solo expira — no genera los tracks del día siguiente. Falta un `GenerarTracksScheduler` que itere participantes activos, igual patrón que `ExpirarRegistrosScheduler` |
| D-H2 | Sin escalonamiento por lotes (`habitStaggering.ts`, ~1470 líneas) | `desbloqueos_habito` existe en el baseline sin entidad JPA en este módulo. Cualquier hábito de catálogo se ofrece completo desde el día 1 de su horario, sin escalera |
| D-H3 | Sin elección de día semanal (`weeklyChoice.ts`) | Un hábito `eleccionDiaSemanal=true` no filtra por el día elegido — genera track todos los días que su horario aplique |
| D-H4 | Sin renombre de hábitos del catálogo (`renameableKeys.ts`, tabla `renombres_habito`) | Sin dominio ni caso de uso — sería trivial de agregar (ver hallazgos: `RENAME_ALLOWED_UNTIL_PROGRAM_DAY=0`, claves `GREEN_JUICE`/`WARM_LEMON_WATER`) pero no se priorizó |
| D-H5 | `guia/`, `espiritu/`, `diario/` — solo dominio | Sin `ports/out`, sin `application/services`, sin persistencia, sin REST. `HabitoJpaEntity` tampoco mapea `grupo`/`tipo_entrada_diario`/`dia_limite_edicion_libre`/`orden` (columnas nullable/con DEFAULT — un `save()` de un `Habito` existente pisaría esas columnas con NULL/default si alguna vez tuvieran datos, riesgo aceptado y documentado en el javadoc de `HabitoJpaEntity`). **`radar/` salió de esta lista 2026-08-24 — ver §8, ahora completo** |
| D-H6 | **RESUELTO 2026-08-25** — ~~`SubirEvidenciaUseCase` no se construyó~~. El encargo permitía simplificar la validación IA (no bloquear finalización), pero **no se llegó a construir el flujo de subida de evidencia en sí** (vía `AlmacenamientoPort`, bucket `evidencias/`). Ningún endpoint de este módulo integra evidencia todavía. **Cerrado**: `evidence` ya existe (`docs/MODULO_EVIDENCE.md`). Nuevo `SubirEvidenciaRegistroUseCase` (`application/ports/in/registro/`), implementado por `EvidenciaRegistroService` (servicio separado de `RegistroService` por tamaño de clase, CLAUDE.MD §5.4.8), delega en `evidence.api.RegistrarEvidenciaPort`. Nuevo endpoint `POST /api/v1/habit-tracks/{id}/evidence`. No otorga puntos ni cambia el estado del registro — eso lo sigue haciendo `CompletarRegistroUseCase`, son dos pasos independientes (a diferencia de `rocks`, donde completar y subir evidencia son el mismo paso). Ver `docs/MODULO_EVIDENCE.md` §8. |
| D-H7 | `EditarHorarioUseCase`/`ElegirDiaSemanalUseCase`/`DesbloquearUseCase` no construidos | `PreferenciaHorario`/`CambioHorarioPendiente` tienen dominio completo y persistencia (`preferencia/`), usados INTERNAMENTE por `RegistroService`/`SantuarioService` para resolver la ventana — pero no hay caso de uso ni endpoint para que el aprendiz edite su propio horario |
| D-H8 | Sin `@RequiresPermission`/`@PublicEndpoint` ni test de reflexión | Mecanismo no existe todavía en el repo (bloqueado por B-5/R-2 de `users`, igual que todos los módulos anteriores) |
| D-H9 | `RevisionSemanalSinCelular` (penalización semanal −10 si ningún ciclo completo) no implementada | `phoneFreeWeekly.ts` completo (catch-up de 8 semanas, `MIN_PROGRAM_DAYS_IN_WEEK=4`) analizado en el paso 0, pero no traducido — no hay tabla ni caso de uso en este módulo. `MotivoPuntos.PHONE_FREE_WEEK_MISSED` existe en `points.api` sin ningún llamador desde `habits` |
| D-H10 | Migración Flyway propia: **no hizo falta** | Las 21 tablas de `habits` ya están completas en `V1__baseline_renaser.sql`, sin columnas faltantes detectadas |
| D-H11 | Seeds del catálogo (hábitos+horarios+guías+90 audios+13 audioterapias) | Fuera de alcance de esta tarea — es trabajo de migración de datos, no de código |
| D-H12 | `radar`: sin vista para mentor/admin del Código Renaser de un aprendiz | El backend viejo tenía `GET /api/v1/admin/trainees/[id]/radar` — fuera de alcance del encargo (autoservicio estricto, D-41). `RadarController` no tiene ningún endpoint que acepte un `participanteId` distinto del actor |
| D-H13 | `radar`: sin endpoint equivalente a `GET .../today` del contrato viejo (RC-02) | No construido porque el cliente actual (`radar.ts`) no lo usa — usa `/latest` + `/history` en su lugar (§8). Si algo del lado admin/mentor necesitara "los check-ins de hoy de este aprendiz", falta ese endpoint |

---

## 7. Estado / checklist DoD

- [x] `domain/` plano por agregado, sin imports de Spring/JPA/Jackson (verificado por lectura; `ArchitectureTest.domainIsFrameworkFree` debería confirmarlo)
- [x] Tests unitarios de dominio exhaustivos para `registro/` y `santuario/` (bordes de ventana, gracia, extensión, hitos de racha, transiciones de estado)
- [x] Casos de uso con comando self-validating (`CompletarRegistroCommand`, `Iniciar/Completar/RomperSesionBloqueoCommand`, `Iniciar/Cerrar/RomperRachaCommand`)
- [x] Controller tonto: sin repositorios, sin `@Transactional`, sin reglas de negocio
- [x] DTO de salida como proyección explícita (`RegistroHabitoResponse`, `SesionBloqueoResponse`, `RachaSinCelularResponse`)
- [x] Integración sincrónica con `points.api.AjustarPuntosPort` dentro de la misma transacción (§4)
- [x] Tests de integración con Testcontainers para `registro` y `santuario` (ambos agregados: SesionBloqueo y RachaSinCelular)
- [x] Pruebas de seguridad §0.3: actor ≠ participante → `NotAuthorizedException` (`RegistroServiceTest`, `SantuarioServiceTest`), cuenta suspendida → `NotAuthorizedException` (`RachaServiceTest`)
- [ ] Test de reflexión `@RequiresPermission`/`@PublicEndpoint` — no aplica, mecanismo no existe (D-H8)
- [ ] `ArchitectureTest` — no ejecutado por este agente (regla del encargo: no correr Maven)
- [ ] `./mvnw clean test` — no ejecutado por este agente, mismo motivo. El supervisor lo corre
- [x] Avance documentado en este archivo, con honestidad explícita de lo que quedó afuera (§6)
- [ ] Bitácora de errores (`docs/BITACORA_ERRORES.md`) — no se encontró ningún error/bug real de configuración durante la construcción (solo decisiones de diseño, documentadas en §2); no se agregó entrada artificial

**`radar` (§8), agregado añadido 2026-08-24 — checklist propio:**

- [x] `RegistroRadar` (dominio) valida rango de energía (1-10) y longitud máxima de texto (2000) — antes solo validaba blank/rango de energía, se agregó el máximo de longitud en esta pasada
- [x] Comando self-validating (`RegistrarCheckInRadarCommand`) sin campo `participanteId` alcanzable desde el cliente (solo el actor del header, D-36/§5.3.3)
- [x] Controller tonto, DTOs de salida como proyección explícita (`RegistroRadarResponse`, `UltimoRadarResponse`, `RadarHistoryPageResponse`)
- [x] `RadarService` NO llama a `points.api` (§4) — confirmado que el check-in nunca fue puntuable, ni en el repo viejo ni en el cliente actual
- [x] Pruebas de seguridad §0.3: actor ≠ participante → `NotAuthorizedException`, cuenta suspendida → `NotAuthorizedException`, rol ≠ TRAINEE → `NotAuthorizedException` (`RadarServiceTest`, las tres)
- [x] Tests unitarios de dominio (`RegistroRadarTest`): rango de energía, blank, longitud máxima, trim, equals por id
- [x] Tests de integración con Testcontainers (`RegistroRadarPersistenceAdapterTest`): guardar/recuperar, orden descendente, paginación por cursor, aislamiento entre participantes
- [ ] `ArchitectureTest`/`./mvnw clean test` — no ejecutados por este agente (regla del encargo), el supervisor los corre

**Nota final de honestidad de alcance:** este módulo es, por tamaño, imposible de cerrar al 100% en una sola pasada con la misma profundidad que `points`/`phasecontracts`/`support`. Se priorizó explícitamente el corazón de valor y riesgo (`registro/` + `santuario/`, con sus dos agregados SesionBloqueo y RachaSinCelular) con el mismo nivel de rigor que esos tres módulos — tests exhaustivos, paso 0 verificado línea por línea, integración real con `points`. El resto del módulo (6 de 9 agregados) tiene el esqueleto de dominio construido y, en algunos casos (`horario`, `preferencia`), persistencia funcional usada internamente — pero sin casos de uso ni endpoints propios. La lista de §6 es exhaustiva a propósito: nada de lo que falta está escondido.

---

## 8. Agregado `radar` — Código Renaser (D-41, 2026-08-24)

**Encargo:** D-41 — "no quiero depender de Supabase, todo debe ser con nuestra API de Spring Boot". Hoy la app móvil escribe el check-in del Código Renaser **directo a Postgres via Supabase**, saltándose el backend por completo (`RenaserPlayStoreCopy/src/services/radar.ts:111,145,366`). Este agregado construye la API de Spring que reemplaza esa escritura directa.

### 8.0 Paso 0 — qué se encontró

**Repo viejo (`C:\Users\Usuario\Documents\Backend90dias\RenaserBack`) — la regla SÍ existía en servidor:**

- `src/app/api/v1/radar/route.ts` (RC-01, `POST /api/v1/radar`) y `src/app/api/v1/radar/today/route.ts` (RC-02, `GET /api/v1/radar/today`) — ambos con `requireRole(auth.data, ['TRAINEE'])` explícito. **Esto contradice la premisa inicial del encargo** ("puede que la lógica esté solo en la app") — no es así: el backend Next.js viejo sí validaba en servidor. Lo que pasó es que el cliente móvil actual (`radar.ts`) quedó escribiendo directo a Supabase en algún punto posterior y dejó de pasar por esa API — probablemente para no depender de que el backend Next.js estuviera desplegado, o por apuro. No se encontró comentario ni commit que explique el porqué del salto; se documenta el hecho, no se inventa el motivo.
- `src/features/daily-checkin/schema.ts` (`CreateRadarEntryInput`, zod): `whatAmIDoing`/`whatAmIThinking`/`whatAmIFeeling`/`whatAmIAvoiding` — cada uno `min(1).max(RADAR_TEXT_MAX_LENGTH)` con `RADAR_TEXT_MAX_LENGTH = 2_000`; `energyLevel: z.number().int().min(1).max(10)`. **Idéntico** a las constantes que ya vivían en el dominio Java (`RegistroRadar.registrar`, ya validaba 1-10) y en `radar.ts:65-91` del lado cliente (`RADAR_TEXT_MAX_LENGTH = 2_000`, mismo `validate()`). Tres capas, mismos números — se tomaron como confirmados, no inventados.
- `src/features/daily-checkin/service.ts` — `submitRadarEntry` es un passthrough directo al repositorio (sin cálculo de puntos, sin efectos secundarios). `getTodayRadarEntries`/`getRadarEntriesForDate` calculan `avgEnergy`/`minEnergy`/`maxEnergy` por día (uso admin/mentor, ver D-H12/D-H13) — no usado por el cliente actual.
- `src/features/daily-checkin/repository.ts` — Prisma `radarEntry.create`/`findMany` planos, sin `unique` compuesto por día. **Confirma: no hay "uno por día"** — es un log append-only, tantos check-ins como el usuario quiera enviar (el gating de horario en `radar.ts:169-338` es UX del cliente, nunca una restricción de servidor ni de base).
- **Tabla `registros_radar`** (baseline `V1__baseline_renaser.sql:623-634`): `id`, `participante_id` (FK a `participantes_programa.usuario_id` ON DELETE CASCADE), `que_hago`/`que_pienso`/`que_siento`/`que_evito` (`text NOT NULL`), `nivel_energia` (`smallint NOT NULL CHECK BETWEEN 1 AND 10`), `creado_en` (`timestamptz DEFAULT now()`). Sin `actualizado_en` — confirma append-only, sin UPDATE de negocio. Índice `radar_perfil_fecha_idx (participante_id, creado_en DESC)` — a medida para "último" y "historial paginado desc".
- **`RegistroRadar`/`RegistroRadarId`** (dominio) ya existían de una pasada anterior del módulo (esqueleto, D-H5 original) — solo le faltaba la validación de longitud máxima (2000), que no estaba y se agregó en esta pasada (antes solo validaba blank + rango de energía).
- **Cliente actual** (`RenaserPlayStoreCopy/src/services/radar.ts`, leído completo):
  - `saveRadarEntry` (línea 97-129): valida cliente-side (idéntico a `schema.ts` viejo) y hace `supabase.from("radar_entries").insert(...)`.
  - `getLatestRadarEntryTime` (línea 136-158): `select("created_at").order(desc).limit(1).maybeSingle()` — solo usado para calcular el próximo horario habilitado (`getNextRadarAvailability`/`getNextRadarAvailabilityForSlots`, lógica pura de UI que no toca el backend).
  - `getRadarHistory` (línea 357-390): `select("*").order(desc).limit(20)`, con cursor `.lt("created_at", cursor)` si se pasa uno — página completa (=20) implica "puede haber más", sin conteo extra.
  - No hay ningún tercer `select`/`insert` contra `radar_entries` en el archivo.

### 8.1 Decisiones propias de este agregado

- **RD-1 — Nombres de campo REST en inglés, literales del contrato viejo (`CreateRadarEntryInput`/`RadarEntryItem`), no en español ni el `snake_case` de la tabla Supabase.** D-36 pide "el idioma que la app ya consume, sacado literal, no inventado". La app hoy habla `snake_case` con Supabase (`what_am_i_doing`) porque así expone PostgREST las columnas — pero eso es un detalle de Supabase, no un contrato HTTP real. El contrato HTTP real que sí existió (`RC-01`/`RC-02`, backend viejo) usaba `camelCase` (`whatAmIDoing`, `energyLevel`) — igual a como Jackson serializa por convención en el resto de este backend (ningún otro DTO del repo usa `snake_case`). Se tomó ese contrato HTTP viejo como la fuente de verdad de nombres, no la tabla Supabase — es la interpretación más literal de "la app ya consume" que sigue siendo coherente con el resto del código Java.
- **RD-2 — Rutas `/api/v1/radar` (POST) igual al contrato viejo; `/latest` y `/history` son nuevas.** El contrato viejo exponía `/today` (RC-02); el cliente actual no usa nada parecido a "hoy" — usa "último timestamp" + "historial paginado". Construir `/today` habría sido inventar un endpoint que nadie consume; se construyó lo que los dos `select()` reales piden. `/today` queda como deuda documentada (D-H13) si algún día hace falta para uso admin/mentor.
- **RD-3 — Restricción a rol TRAINEE, tomada literal del `requireRole(['TRAINEE'])` de ambas rutas viejas.** Es el primer endpoint de todo el módulo `habits` que sí gatea por rol explícitamente (ver pregunta abierta #4 en §5, que seguía sin resolverse para el resto del módulo). `RadarService.requireParticipanteHabilitado` reutiliza `ConsultarProgresoParticipanteHabitsPort` (mismo puerto que `SantuarioService`) para chequear `suspendido` y ahora también `rol == TRAINEE`.
- **RD-4 — `RegistroRadar.registrar` gana validación de longitud máxima de texto (2000).** Ya validaba blank y rango de energía; la cota de longitud faltaba en el dominio y solo existía como `@Size` a nivel DTO/REST en el plan original. Corregido para que la regla real de negocio (§5.4.3 nivel 3 de CLAUDE.MD, "en el dominio, nunca solo anotaciones") viva donde corresponde — el `@Size(max=...)` en `RegistrarCheckInRadarRequest`/`RegistrarCheckInRadarCommand` queda como fail-fast de nivel 1/2, no como la única barrera.
- **RD-5 — `actorId`/`participanteId` separados en los tres casos de uso, aunque el controller siempre pase el mismo valor para ambos.** Mismo patrón que `ConsultarTracksDelDiaUseCase` (§1): no hay forma de pedir el Código Renaser de otro desde el cliente hoy (D-H12), pero la separación deja el guard `requireSelf` testeable por unidad y lista para el día que exista una vista mentor/admin.
- **RD-6 — Historial pagina con la misma heurística "página llena ⇒ puede haber más" del cliente viejo**, no un `COUNT` ni un fetch de `limite+1`. Es deliberadamente la misma imprecisión que ya tenía `getRadarHistory` (radar.ts:384-387): si el total de registros es un múltiplo exacto del tamaño de página, el cliente pedirá una página más de la cuenta que volverá vacía. Se replicó por fidelidad al contrato, no por ser la solución "mejor" — está documentado, no oculto.

### 8.2 Endpoints construidos

Actor por header `X-Actor-Id` (D-29, temporal). Autoservicio estricto — sin parámetro de URL para pedir el Código Renaser de otra persona.

| Método | Ruta | Descripción | Restricción de rol |
|---|---|---|---|
| POST | `/api/v1/radar` | Registra un check-in (`RegistrarCheckInRadarRequest`: `whatAmIDoing`, `whatAmIThinking`, `whatAmIFeeling`, `energyLevel`, `whatAmIAvoiding`) | TRAINEE únicamente (RD-3) |
| GET | `/api/v1/radar/latest` | `{ "createdAt": <instant> \| null }` — timestamp del check-in más reciente del actor | TRAINEE únicamente |
| GET | `/api/v1/radar/history?cursor=<instant opcional>` | `{ "entries": [...], "nextCursor": <instant> \| null }`, 20 por página, orden descendente | TRAINEE únicamente |

### 8.3 Preguntas abiertas de este agregado

Ver también la pregunta #5 agregada en §5. Resumen:

1. **¿Vista de mentor/admin sobre el Código Renaser de un aprendiz?** Existía en el backend viejo (`/admin/trainees/[id]/radar`), fuera de alcance de este encargo (D-H12).
2. **¿Hace falta el equivalente a `/today` (RC-02)?** El cliente actual no lo usa; si un futuro flujo admin/mentor lo necesita, falta construirlo (D-H13).
3. **¿Por qué el cliente móvil dejó de pasar por la API vieja y empezó a escribir directo a Supabase?** No se encontró el motivo en el repo (sin commit ni comentario) — se documenta el hecho, no se especula la causa.

### 8.4 Mi Radar — el Código Renaser desde el día 8 (D-286, spec 012, 2026-10-29)

> **Corregido 2026-10-30 (D-292, spec 019, decisión del dueño).** Lo que sigue de las horas elegidas a mano (`horas_mi_radar`,
> `dias_mi_radar` con horas, «de 1 a 12 horas», `MiRadar(horas, dias)`, `horasDelDia`, `HorasDeMiRadarPort`) **ya no es cierto y
> nunca llegó a producción**. Mi Radar es **automático o personalizado**: la persona solo guarda si está encendido y, por día de la
> semana, el modo (`AUTOMATICO`: cada hora en punto entre el Despertar y el Dormir de ese día, de 03:00 a 23:00 y sin tope de 12;
> `PERSONALIZADO`: cuántas veces, repartidas parejo), las veces y «Sin Radar». Las horas las calcula `HorarioDelRadar` con
> `HorarioDelDiaFinder` (`claveSistema` `WAKE_UP` / `SLEEP`, `horaDisparo`, sin apagados ni pausados); un día sin Despertar o sin Dormir
> no tiene Radar y no se inventa un horario. **V122**: `mi_radar_encendido boolean` (nueva), `dias_mi_radar jsonb` con
> `[{dia, modo, veces, sinRadar}]` solo para los días que no son de fábrica, y `horas_mi_radar` se elimina. Hoy y los días pasados no se
> editan: el servidor responde 409. `MiRadar(encendido, dias)`, `DiaDeMiRadar`, `PlanDeMiRadar`/`DiaDelRadar`, `AgendaDelRadar` y
> `users.api.MiRadarGuardadoPort`. Contrato en `docs/api/CONTRATO_DIA_A_DIA.md` y `specs/019-radar-automatico/`.

> **Corregido 2026-10-29 (cuarta ronda de la spec 012, pedido del dueño).** Esta sección decía que Mi Radar eran «de 1 a 12 horas… (las
> mismas todos los días)», con la columna `horas_mi_radar`, `{ "encendido", "horas" }` y `HorarioDelRadar` por hora. Ahora es **por día
> de la semana**, igual que los hábitos en Planificar: `horas` valen para todos los días y `dias` trae los días con horas propias o
> «Sin Radar ese día». V119 se modificó (no se creó V120) porque todavía no se publicó. Ver la forma, la base y las reglas abajo.
>
> **Corregido 2026-10-29.** §8.2 decía que `GET /api/v1/radar/history` pagina de a 20 y que el Radar es «TRAINEE únicamente»; la
> página es hoy de **84** (desde el día 8 un día puede tener 21 registros) y la puerta es la de siempre desde E-169 (el aprendiz, o
> quien tiene su programa activado). §8.3 (1) tampoco es cierta ya: el mentor lee el Radar de su aprendiz desde D-126, y desde
> esta spec también el líder de mentores, Administración y el alquimista.

**Qué es.** Los días 1 a 7 el Código Renaser son doce franjas fijas (08:00 a 19:00) que la app abre sola. Desde el día 8 queda
**apagado** y la persona lo enciende por su cuenta en Yo → Mi Radar, eligiendo de 1 a 12 horas en punto entre las 03:00 y las
23:00 para todos los días y, por día de la semana, horas propias o «Sin Radar ese día». Es opcional: no encenderlo nunca cuenta como falta, ni toca puntos, racha, semáforo ni coherencia.

**Datos (V119, sin tablas nuevas).**

| Tabla | Columna | Significado |
|---|---|---|
| `participantes_programa` | `horas_mi_radar smallint[]` | Las horas de TODOS los días. `NULL` = apagado. Si no, 1 a 12 horas entre 3 y 23 (CHECK). Apagar guarda `NULL` |
| `participantes_programa` | `dias_mi_radar jsonb` | Los días con horas propias: `[{"dia": 6, "horas": [11]}, {"dia": 7, "horas": []}]`, lunes = 1; `horas: []` = «Sin Radar ese día»; `NULL` = ningún día propio. CHECK: es un arreglo y hay `horas_mi_radar`. El resto de la forma lo valida el dominio |
| `registros_radar` | `hora_prevista smallint` | La hora local (0–23) a la que respondía; `NULL` = registro libre o anterior a V119 (no se rellenó) |
| `registros_radar` | `dictado boolean NOT NULL DEFAULT false` | (V132, spec 030, D-297) `true` si al menos una de las cuatro respuestas se dictó con el reconocimiento de voz del teléfono; lo declara la app, el audio nunca se guarda ni viaja. Registros anteriores y los de SER: `false` |

**Por qué jsonb y no una tabla de días.** El dueño pidió no crear tablas, y son a lo sumo siete elementos que siempre se leen y se
escriben juntos (no se consulta «quién tiene Radar los sábados»). El costo: la base no ve dentro del arreglo, y lo impone `MiRadar`.
Si algún día hay que consultar por día de la semana, ese día se normaliza a una tabla.

Las columnas son de una tabla de `users`: `habits` llega a ellas por `users.api.HorasDeMiRadarPort` (la implementa
`HorasDeMiRadarJdbcAdapter`, en `users`; devuelve y recibe `HorasDeMiRadar(horas, dias)`), detrás de `LoadMiRadarPort` /
`SaveMiRadarPort` (`MiRadarPersistenceAdapter`).

**Dominio.** `MiRadar(horas, dias)` (valor: `horas` ordenadas, 1–12, de 3 a 23, sin repetir; sin horas es apagado y sin días;
`dias` son `DiaPropio(dia 1–7 sin repetir, horas con las mismas reglas)`, y encendido exige horas para todos los días) con
`horasDelDia(DayOfWeek)` —las propias del día o las de todos los días— y `HorarioDelRadar` (funciones puras con el día del programa
y el momento LOCAL de la persona, `ZonedDateTime`: de ahí salen la hora y el día de la semana, que con el reloj en la madrugada UTC
puede ser el anterior):

| Día del programa | `puedeRegistrar` | `horaPrevista` |
|---|---|---|
| 0–7 | siempre, como hoy | la hora local, si está entre 8 y 19 |
| ≥ 8, apagado | no | — |
| ≥ 8, encendido, día de la semana sin horas (`horas: []`, «Sin Radar ese día») | no | — |
| ≥ 8, encendido | si la hora local está entre 3 y 23 | la hora local, si es una de las `horasDelDia` de ese día de la semana |

`RadarService.registrar` calcula el momento local con el `Clock` en la zona de la persona (regla 02) y, si no puede registrar, responde
**409** (`IllegalStateException`: «Mi Radar está apagado», «Hoy no tienes Mi Radar» o «Mi Radar funciona de 03:00 a 23:59») y no 403. La regla de un registro por hora (comprobación + índice V52) sigue igual. `AccesoAlRadar`
es la puerta de la propia persona (y la que responde el **403 con `codigo`**: `PROGRAMA_NO_ACTIVADO` para el personal sin Día 1, con o sin fila de programa —antes un 404 «Participante no encontrado» si no tenía fila—, y `CUENTA_SUSPENDIDA`; el filtro de permisos suma `SIN_PERMISO` y `CUENTA_SUSPENDIDA`; ver D-292 y `docs/api/CONTRATO_DIA_A_DIA.md`) (antes eran dos métodos privados de `RadarService`) y `LecturaDelRadar` arma la página del
historial para la persona, su mentor y liderazgo; en esa página `miRadar` es `null` mientras el `dia_programa` es menor que 8.

**Endpoints.**

| Método | Ruta | Descripción |
|---|---|---|
| GET | `/api/v1/radar/mi-radar` | `{ "encendido": bool, "horas": [9, 14, 20], "dias": [{ "dia": 6, "horas": [11] }, { "dia": 7, "horas": [] }] }` (apagado: `horas` y `dias` vacíos) |
| PUT | `/api/v1/radar/mi-radar` | Mismo cuerpo (sin `dias` equivale a `dias: []`). Con `encendido: false` se ignoran las horas y los días. 400 con el mensaje del dominio si no cumplen las reglas (horas de todos los días o de un día, día fuera de 1–7 o repetido, `horas` ausente en un día) |
| GET | `/api/v1/leadership/groups/{g}/people/{p}/radar?cursor=` | Líder de mentores, administrador y alquimista (`AccesoDeLiderazgo`, grupo con mentor, persona de ese grupo hoy); `no-store`; de a 84; misma forma que `/radar/history` |

`POST /radar` suma `horaPrevista` a su respuesta; `/radar/history` y la lectura del mentor suman `miRadar` (`{ encendido, horas, dias }`;
`null` en la semana 1) y `horaPrevista` por registro. `leadership` lee por `habits.api.CodigoRenaserDePersonaFinder` y no deja registro de consulta propio.

**Código Renaser con la voz (spec 030, D-297).** `POST /radar` acepta `dictado` (opcional; ausente o `null` = `false`) y, junto con `/radar/history`, la lectura del mentor y la de `leadership`, devuelve `dictado` (booleano) en cada registro. Sin rutas ni permisos nuevos: el dato viaja en las mismas filas, así que lo ve exactamente quien ve el Código Renaser (y se oculta con él si la spec 034 lo oculta). El segundo intento de la misma hora devuelve el primer registro con su propio `dictado`. Contrato en `specs/030-codigo-renaser-con-audio/contracts/api.md`.

**Pruebas.** `MiRadarTest`, `HorarioDelRadarTest`, `RegistroRadarTest`, `RadarServiceTest` (con el reloj en la madrugada UTC),
`MiRadarServiceTest`, `AcompanamientoDeAlumnoServiceTest`, `RadarDePersonaServiceTest`, `RadarControllerMiRadarTest` y
`CumplimientoDelLiderControllerTest`; de integración (Testcontainers) `HorasDeMiRadarJdbcAdapterTest`, `MiRadarPersistenceAdapterTest`,
`RegistroRadarPersistenceAdapterTest`, `RadarMiRadarIT` y `CumplimientoDelLiderIT`.

---

## 9. `PorcentajeHabitosFinder` — % de hábitos EN LOTE para el ranking general (D-43, 2026-08-24)

**Encargo:** D-43 (`docs/MODULOS_A_AVANZAR.md` §8) — el ranking general viejo (50% hábitos + 35% rocas + 15% cursos) hacía **una consulta por aprendiz** para cursos y con ~30 cuentas activas devolvía *"Too many database connections opened"* (verificado en vivo el 2026-08-12). Decisión del dueño: cada módulo expone su % **EN LOTE** por su `api/`; `points` combina los pesos en su dominio. Esta sección documenta la parte de `habits`.

### 9.0 Paso 0 — la fórmula, verificada contra el código, no contra el comentario

Repo viejo clonado en `C:\Users\Usuario\Documents\Backend90dias\RenaserBack`. Fuente de verdad: `src/lib/coherence.ts` (no la cabecera de la función SQL, aunque coincidan — ver abajo).

- **Ventana — 7 días UTC cerrados incluyendo hoy**: `src/app/api/cron/coherence-score/route.ts:56-63` (`getLast7UtcDates`, `from = today - 6`, 7 fechas hasta `today` inclusive). El propio `coherence.ts` no fija la ventana — la recibe del llamador (`averageCompletionForDates(habitTracks, dailyRocks, dates)`, `coherence.ts:114-131`); el cron es quien arma esas 7 fechas.
- **Un hábito opcional no completado no entra ni al numerador ni al denominador**: `coherence.ts:61-68` (`if (h.isOptional && !done) continue`) dentro de `computeDailyCompletionHistory` (`coherence.ts:45-100`).
- **Cada día se redondea a entero PRIMERO y LUEGO se promedia** (doble redondeo deliberado): redondeo por día en `coherence.ts:97` (`score: total > 0 ? Math.round((completed/total)*100) : 0`); promedio con **1 decimal** en `coherence.ts:130` (`Math.round(avg * 100 * 10) / 10`) — el promedio **no** se redondea a entero.
- **Ventana sin días calificables → 100**: `coherence.ts:127` (`if (dayScores.length === 0) return 100`), "recién empezó", no se castiga.
- **Hábitos personales cuentan igual que los globales, nunca opcionales**: `coherence-score/route.ts:106-113` (`withPersonalTracks`) mezcla ambas fuentes en el mismo array antes de llamar a `computeDailyCompletionHistory` — en el repo viejo esto exigía unir dos tablas (`habit_tracks` + `personal_habit_tracks`). **En este backend Java no hace falta replicarlo**: el baseline SQL (`V1__baseline_renaser.sql:385-386,554-555`) ya fusionó `habitos`/`registros_habito` en una sola tabla cada uno (comentario literal: *"UNIFICA habits + personal_habits (P-12)"*, *"Fusiona habit_tracks + personal_habit_tracks (P-12)"*), y `es_opcional` vive directo en `registros_habito` (denormalizado al crear el track) — la consulta en lote no necesita distinguir `ambito` para saber si un registro es opcional.

**Comentario de la función SQL vieja (`prisma/migrations/general_ranking_scores_function.sql:18-24`) vs. el código TypeScript — SÍ coinciden para hábitos.** Se verificó cada CTE de `habit_day_totals`/`habit_day_scores`/`habitos_pct` (líneas 79-113 de ese archivo) contra `coherence.ts` línea por línea: mismo filtro de opcionales, mismo doble redondeo, misma ventana de 7 días, mismo default de 100. No se encontró ninguna divergencia — a diferencia de lo que el encargo advertía como posible, acá el comentario SQL sí es fiel al código de producción. (No se auditó la parte de `cursos_pct` de esa función — fuera del alcance de `habits`.)

### 9.1 Corrección del coordinador sobre la firma (2026-08-24)

El encargo original sugería `Map<UserId, Integer>`. Se cambió a **`Map<UserId, BigDecimal>` con 1 decimal** — el redondeo real es DOBLE (por día a entero, **luego el promedio con 1 decimal**, `coherence.ts:130` y `general_ranking_scores_function.sql:110` `round(avg(day_score) * 10) / 10`), no un solo redondeo a entero. Devolver `Integer` habría agregado una TERCERA vuelta de redondeo que el sistema viejo nunca tuvo, violando la instrucción explícita de D-43 de portar la fórmula literal sin recalibrar ningún criterio. `rocks` y `academy` exponen el mismo contrato (`BigDecimal` escala 1) para que `points` los combine de forma consistente.

### 9.2 Qué se construyó

```
habits/
├── api/
│   └── PorcentajeHabitosFinder.java                     porcentajePorParticipante(Collection<UserId>, LocalDate hasta) -> Map<UserId, BigDecimal>
├── domain/model/registro/
│   ├── ConteoDiarioHabitos.java                          tally cruda de UN dia (totalRegistros, completados, opcionalesNoCompletados) — value object, sin logica de negocio propia mas alla de validar invariantes
│   └── PorcentajeHabitos.java                            PorcentajeHabitos.calcular(List<ConteoDiarioHabitos>) — la regla de negocio completa (doble redondeo, exclusion de opcionales via calificables(), ventana vacia -> 100), 100% testeable sin Postgres
├── application/
│   ├── ports/out/registro/ContarRegistrosDiariosHabitsPort.java    puerto EN LOTE — una sola consulta para N participantes
│   └── services/PorcentajeHabitosService.java            implementa el Finder: arma la ventana [hasta-6, hasta], llama al puerto UNA vez, aplica PorcentajeHabitos.calcular por participante
└── infrastructure/adapter/out/persistence/registro/
    ├── ConteoDiarioHabitosProjection.java                 proyeccion Spring Data de la fila agregada (participante, dia)
    └── ContarRegistrosDiariosHabitsPersistenceAdapter.java  + query JPQL agregada en SpringDataRegistroHabitoRepository (GROUP BY participante+dia, enum bindeado como parametro — mismo motivo que documenta SpringDataRankingAprendizRepository sobre el cast de enums nativos de Postgres)
```

**Por qué la agregación es SQL puro y la regla de negocio es Java:** la consulta JPQL solo cuenta filas por condición sobre columnas ya almacenadas (`COUNT`, `SUM(CASE WHEN estado = :completado ...)`, `SUM(CASE WHEN es_opcional AND estado <> :completado ...)`) — nunca decide qué "cuenta". La resta `calificables = totalRegistros - opcionalesNoCompletados` y el doble redondeo viven en `PorcentajeHabitos` (dominio), así el criterio de negocio se testea sin Testcontainers.

**Qué pasa con un participante sin ningún registro en la ventana:** el `Map` que devuelve `PorcentajeHabitosFinder.porcentajePorParticipante` trae **una entrada por cada participante pedido, sin excepción** — nunca lo omite. Un participante sin datos aparece con el valor explícito `100.0` (`PorcentajeHabitos.SIN_DIAS_CALIFICABLES`). Es distinto del `COALESCE(hp.pct, 100)` de la función SQL vieja (ahí el `LEFT JOIN` simplemente no trae fila y el caller debe saber aplicar el default) — acá `points` puede confiar en que `resultado.get(participanteId)` nunca es `null` para ningún id de la colección pedida.

### 9.3 Tests

- **Dominio** (`PorcentajeHabitosTest`, `ConteoDiarioHabitosTest` — sin Spring, sin Postgres): doble redondeo con resultado que diverge de un solo redondeo (67/17 por día → 42.0, distinto de promediar las fracciones crudas → 41.7), redondeo de mitad exacta (37.5% → 38, igual que `Math.round` de JS), opcional no completado sin castigar, día sin nada calificable excluido del promedio, ventana vacía → 100.0, promedio con decimal significativo (`.3`, `.7`) y sin decimal (100,100,67 → 89.0) — el caso que `Integer` hubiera perdido en silencio.
- **Aplicación** (`PorcentajeHabitosServiceTest`, Mockito): varios participantes en una sola llamada al puerto, participante ausente del mapa del puerto → 100.0 explícito, colección vacía no consulta el puerto.
- **Integración** (`ContarRegistrosDiariosHabitsPersistenceAdapterTest`, Testcontainers): agregación correcta por participante+día con datos reales, registro fuera de la ventana excluido, participante sin registros no aparece, y **una sola consulta SQL para N participantes** (aserción vía `Statistics.getQueryExecutionCount() == 1` de Hibernate, con `hibernate.generate_statistics=true` activado solo en esa clase de test vía `@TestPropertySource` — no se tocó `application.yaml` compartido).

### 9.4 Qué quedó abierto

- **No verificado contra `rocks`/`academy` en vivo**: se siguió la corrección del coordinador de que los tres exponen `BigDecimal` escala 1, pero no se leyó el código de esos dos módulos (fuera del alcance de este agente — reglas duras del encargo).
- **`points` (consumidor) no existe todavía** en este repo — el contrato de `PorcentajeHabitosFinder` es especulativo hasta que se construya y se confirme que encaja.

---

## 10. "Espíritu" (audioterapia diaria) — completado 2026-08-26

**Encargo:** D-H5 tenía `espiritu/` como solo-dominio (`RegistroEspiritu`, `EstadoRegistroEspiritu`, `RegistroEspirituId`, y ya existían los puertos `Load/SaveRegistroEspirituPort`). Esta pasada cierra el agregado de punta a punta: casos de uso, persistencia, controller y el catálogo de audios detrás de un puerto (sin integrar Drive — pedido explícito del encargo).

### 10.1 Paso 0 — reglas verificadas contra el repo viejo (`C:\Users\Usuario\Documents\Backend90dias\RenaserBack`, `src/features/spirit-audio/service.ts`)

- **Hora de desbloqueo 7:00, hora límite 12:00**, hora local del participante (`UNLOCK_HOUR`/`DEADLINE_HOUR`, service.ts:55-56).
- **`AUDIO_UNLOCK_START_DAY = 7`**: `audioDay = diaPrograma - 7` → diaPrograma 8 da audioDay 1 (confirmado con el cliente 2026-08-10 según el comentario del repo viejo; verificado, no asumido).
- **State machine lazy (`ensureAdvanced`)**: se evalúa en cada lectura de estado y en cada entrega, nunca por un cron dedicado — auto-sanador. Sin track → crea el primero si `audioDay >= 1` y el catálogo tiene ese día. Con track: si el último es de hoy, no-op; si es de un día anterior, resuelve PENDIENTE→PERDIDO (si corresponde) y aplica el bloqueo de exactamente un día tras un PERDIDO antes de desbloquear el siguiente.
- **`RegistroEspiritu.entregar()` — CORREGIDO Y CONFIRMADO** (ver §10.2): una entrega fuera de plazo queda PENDIENTE, no lanza excepción.
- **Fuera de alcance, decisión explícita (CLAUDE.MD §0.6):** el espejo hacia "Pastilla Renacer" (repo viejo: una entrega a tiempo completa además ese hábito JOURNALING, `completePastillaRenacerTrack`, best-effort/no-fatal) **no se replicó**. No estaba en el encargo explícito de esta pasada, y hacerlo bien en Spring exige aislar esa escritura en su propia transacción (`REQUIRES_NEW`) para no arriesgar marcar la transacción principal como rollback-only ante un fallo en un hábito ajeno — se prefirió no improvisarlo. Pregunta abierta para una pasada futura.
- **Catálogo de audios (`audios_espiritu`) detrás de `AudioCatalogPort`**, con `NoOpAudioCatalogAdapter` (mismo patrón que `NoOpAlmacenamientoAdapter`/`NoOpEvidenciaValidacionIAAdapter`) — sin credenciales de Drive, el catálogo devuelve vacío y el aprendiz queda "al día", nunca en error.

### 10.2 Corrección confirmada por el dueño del producto (2026-08-26)

**La regla "una entrega fuera de plazo queda PENDIENTE, no se rechaza" fue confirmada explícitamente por el dueño del producto (Luis/Ricardo) el 2026-08-26** — no es una inferencia de este agente ni un simple "portado del repo viejo": es la corrección de un bug real que tenía `RegistroEspiritu.entregar()` (tiraba `IllegalStateException` fuera de plazo). Con esta confirmación, la regla queda **cerrada** — no hay que volver a preguntarla. `RegistroEspirituTest` la fija con casos explícitos (a tiempo, justo en el límite, tarde con sobreescritura, ya entregado).

### 10.3 Qué se construyó

```
habits/
├── domain/model/espiritu/
│   └── RegistroEspiritu.java                    entregar() corregido (§10.2), devuelve boolean aTiempo
├── application/
│   ├── ports/in/espiritu/
│   │   ├── ConsultarEstadoEspirituUseCase.java   vista día-por-día (LOCKED/CURRENT/SUBMITTED/MISSED)
│   │   └── EntregarResumenEspirituUseCase.java
│   ├── ports/out/espiritu/
│   │   ├── LoadRegistroEspirituPort.java         + ultimoDe/todosDe (nuevos, para el state machine y la vista)
│   │   ├── SaveRegistroEspirituPort.java         (ya existía)
│   │   └── AudioCatalogPort.java                 nuevo — puerto al catálogo (Drive en producción)
│   └── services/EspirituService.java             state machine lazy + vista + entrega, exclusivo TRAINEE (mismo criterio que radar, RD-3)
└── infrastructure/adapter/
    ├── in/rest/espiritu/EspirituController.java  GET /api/v1/spirit-audio/status, POST /api/v1/spirit-audio/submit (rutas literales del contrato viejo, D-36)
    ├── out/espiritu/NoOpAudioCatalogAdapter.java  placeholder — sin Drive en esta pasada
    └── out/persistence/espiritu/                 JPA entity + mapper + Spring Data repo + adapter para `registros_espiritu`
```

Tests: `RegistroEspirituTest` (dominio, sin Spring) y `EspirituServiceTest` (Mockito) — seguridad (suspendido, rol≠TRAINEE), desbloqueo del primer audio, no-desbloqueo si `diaPrograma - 7 < 1`, entrega a tiempo, entrega a un día no desbloqueado (404), vista LOCKED para un día del catálogo sin track.

### 10.4 Preguntas abiertas de este agregado

1. **Espejo hacia "Pastilla Renacer"** (ver §10.1) — no implementado, decisión explícita.
2. **Sin scheduler dedicado de avance** — fiel al repo viejo (`ensureAdvanced` se llama en cada lectura/escritura, "self-healing", sin cron de por medio). Si el negocio pide notificar el desbloqueo antes de que el aprendiz abra la app, hace falta un scheduler nuevo.

---

## 11. Hueco #10 — catálogo resuelto en `GET /habit-tracks/today` — completado 2026-08-26

**Problema:** el endpoint devolvía solo el registro crudo (`RegistroHabitoResponse`) — la pantalla principal de la app necesita, por cada registro, el título del hábito, su tipo, la guía vigente y el horario resuelto (preferencia del participante si existe, si no el del catálogo).

**Solución — una proyección de lectura, nunca N+1** (`TracksDelDiaProyeccionService`, `ConsultarTracksDelDiaConCatalogoUseCase`): delega la autorización en `ConsultarTracksDelDiaUseCase` (ya probada, sin repetir esa lógica) y agrega UN batch por tabla — `LoadHabitoPort.porIds`, `LoadHorarioHabitoPort.porHabitos`, `LoadPreferenciaHorarioPort.porParticipanteYHabitos` (los tres nuevos, agregados a los puertos existentes) y `LoadGuiaHabitoPort.porHabitos` (agregado nuevo — `guia/` era solo-dominio, D-H5; esta pasada le suma persistencia completa: JPA entity, mapper, Spring Data repo, adapter, todo de solo lectura). La resolución de "horario vigente" y "guía vigente" reutiliza los mismos criterios que `RegistroService.resolverVentana` (`HorarioHabito.aplicaEnDia`) y agrega `GuiaHabito.aplicaEnDia` (nuevo método de dominio, mismo criterio) — la guía vigente es la de mayor `diaInicio` que todavía aplica.

**Contrato preservado:** `RegistroHabitoConCatalogoResponse` tiene los mismos campos que `RegistroHabitoResponse` (mismo nombre, misma forma) más `tituloHabito`, `tipoHabito`, `guia` (objeto anidado o `null`), `horaDisparo`, `horaLimite`. `POST /{id}/complete` sigue devolviendo el DTO viejo sin cambios — no se tocó.

Tests: `TracksDelDiaProyeccionServiceTest` — sin registros no consulta ningún puerto de catálogo, resuelve título/tipo/guía/horario con una sola consulta por tabla (verificado con `verify(..., times(1))`), la guía más específica (mayor `diaInicio` que aplica) gana sobre una más genérica, la preferencia del participante gana al horario del catálogo cuando está seteada.

**Qué quedó fuera:** el `GuiaResumen` expuesto es un subconjunto (mantra + qué hacer/cómo hacerlo) — no incluye ciencia/renaser/alquimia/resultados ni los adjuntos de `adjuntos_guia` (sin persistencia propia todavía). Ampliar es agregar campos al record, no un cambio de arquitectura.

### 11.1 `GET /habit-tracks/day?date=` — los registros de un día ya cerrado (D-288, spec 014 «Training por hora») — 2026-10-29

Training pasa a mostrar la semana: los días anteriores enseñan lo que la persona hizo (✓) y lo que no (candado), sin
botones. Hasta hoy el servidor solo entregaba «hoy» hábito por hábito (`/today`).

- **Qué devuelve:** el mismo arreglo de `RegistroHabitoConCatalogoResponse` que `/today` (título, tipo, guía, horario…),
  armado por la MISMA proyección (`TracksDelDiaProyeccionService.proyectar`, `consultarDiaCerradoDe`): una consulta de lote
  por tabla del catálogo, nunca una por hábito. Dos campos van siempre en `null` porque un día cerrado no los tiene:
  `puntosEnJuego` (nada que ganar ni perder; D-259 rechaza registrar ese día) y `rachaDias` (no se calcula: una consulta de
  lote menos y la pantalla no la muestra).
- **Qué fechas (`DiasCerradosDeLaSemana`, dominio puro):** de AYER hacia atrás hasta el LUNES de la semana en curso, en la
  zona de la PERSONA (`Clock` + `timezone` del participante, nunca `now()` estático ni la fecha del servidor: a las 22:00 en
  Lima ya es el día siguiente en UTC), y nunca antes de su Día 1 (`fecha_inicio`). Hoy, el futuro, otra semana, una fecha
  anterior al Día 1 y una persona sin Día 1 son `400` (`IllegalArgumentException`, con el motivo en el mensaje). Sin `date` o
  mal formada, también `400`. La semana es de lunes a domingo, la que muestra Training; el lunes no hay ningún día válido.
- **Solo lectura:** `RegistroService.consultarDiaCerrado` lee el progreso (autoriza con `requireSelf`: otra persona o cuenta
  suspendida → `403`; sin participación → `404`, como `/today`), valida la fecha y lee los registros. No pasa por la red de
  seguridad de `/today`: un día sin registros devuelve `[]` y no crea ninguno.
- **Autorización:** `@RequiresPermission(USE_APP)` y `@Funcionalidad("habitos")` heredada de la clase (interruptor `habitos`).
- **Caché:** `Cache-Control: private, max-age=300` (un día cerrado no cambia y el teléfono no repite el pedido) y
  `Vary: X-Auth-Token, Authorization`, para que otra cuenta en el mismo navegador no reciba el día de la anterior. Un rechazo
  no lleva esa cabecera.
- **Sin** migración, tabla, permiso ni scheduler. Pruebas: `DiasCerradosDeLaSemanaTest`, `DiaCerradoConsultaTest` (reloj en la
  madrugada UTC), `DiaCerradoControllerTest`; `DiaCerradoIT` (base real: no crea tracks y no crece con los hábitos) quedó
  escrita sin correr.

---

## 12. Hueco #12 — personalización de hábitos — completado 2026-08-26

Cuatro piezas nuevas, todas construidas sobre lo que ya existía en `preferencia/` (dominio completo, sin caso de uso — D-H7) o sobre tablas del baseline sin ningún dominio todavía. **Todas simplificadas deliberadamente respecto al repo viejo** — el detalle de qué se dejó afuera está en cada subsección; nada está escondido.

### 12.1 `habit-preferences` — editar el horario personal de un hábito

> **Corregido 2026-09-26 (D-170, E-278).** Las dos primeras viñetas de abajo describen `limits.ts` del
> repo viejo: 7 días libres y después 3 hábitos distintos por semana. El dueño aclaró que esa regla no
> existe. Hoy `CuotaEdicionHorario.DIAS_DE_ACOMODO_LIBRE = 90`: los 90 días son periodo libre (`FREE`)
> y no se consulta el historial. El código de la cuota semanal queda, pero sin efecto.

> **Actualizado 2026-09-07 (D-121):** Plan envía una fecha exacta y el horario solo rige ese día.
> La descripción histórica de abajo corresponde a peticiones sin `date`. El contrato nuevo está en §22.

`PATCH /api/v1/habit-preferences/{habitId}` (ruta literal del contrato viejo, D-36), `EditarPreferenciaHorarioUseCase`/`PreferenciaHorarioService`. Traducción de `updateHabitPreference` (repo viejo, `service.ts:2021`, `limits.ts`):

- **`FREE_SCHEDULE_EDITS_UNTIL_DAY = 7`**: hasta el día 7 de programa (o el propio `Habito.diaLimiteEdicionLibre` si es mayor — columna `dia_limite_edicion_libre` del baseline, **ahora mapeada** en `Habito`/`HabitoJpaEntity`/`HabitoPersistenceMapper`, cerrando parte de D-H5), los cambios inmediatos son ilimitados.
- **`WEEKLY_SCHEDULE_EDIT_LIMIT = 3`**: pasada la semana libre, hasta 3 hábitos DISTINTOS reacomodables por semana de programa. Se cuenta con una bitácora append-only nueva (`historial_cambios_horario`, tabla ya existente en el baseline sin dueño hasta ahora — puerto `HistorialCambioHorarioPort`) — reeditar un hábito ya tocado esa semana no gasta cupo nuevo.
- **"No se improvisa el día"**: si la ventana de HOY de ese hábito ya arrancó (la hora de disparo vigente ya pasó), el cambio nunca se rechaza — queda PROGRAMADO para mañana vía `CambioHorarioPendiente` (dominio ya existía, **ahora con persistencia**: `LoadCambioHorarioPendientePort`/`SaveCambioHorarioPendientePort`, tabla `cambios_horario_pendientes`). Un cambio programado no gasta cupo **al pedirlo** (igual que el repo viejo).
  > **Corregido 2026-08-31 (§20).** Esta línea decía "un cambio programado NO gasta cupo" a secas. Sigue siendo cierto en el momento del PATCH, pero **sí lo gasta el día en que pasa a regir** — si no, diferir sería la vía para saltarse la cuota semanal entera. Ver §20.2.

**Simplificación deliberada:** la cuota reportada en la respuesta no excluye a OTROS hábitos que hoy tengan su propia ventana extendida (el repo viejo lo hace vía `readExtendedFreeWindows`, una lista de todos los hábitos con ventana propia) — solo se resuelve la ventana extendida DEL hábito que se está editando. El campo `horaDisparo`/`horaLimite` de la respuesta es lo que se acaba de guardar (inmediato o programado), no un "vigente hoy" recalculado aparte — simplificación respecto al repo viejo, que separaba ambas cosas. `isProgramCompleted` (post-programa, cupo libre para siempre) no existe todavía en `ConsultarProgresoParticipanteHabitsPort` — no implementado.

Tests: `PreferenciaHorarioServiceTest` — orden de horas inválido, semana libre sin consultar historial, cupo agotado lanza, reeditar un hábito ya tocado no gasta cupo nuevo, ventana de hoy ya arrancada difiere el cambio a mañana.

> **El camino diferido de esta sección tenía dos defectos, corregidos el 2026-08-31 — ver §20 (E-53, E-54).** El cambio programado no se aplicaba nunca, y el propio INSERT del pendiente violaba una FK la primera vez.

### 12.2 `weekly-habit-days` — elegir el día de la semana

`PUT /api/v1/weekly-habit-days/{habitId}` (ruta literal, D-36), `ElegirDiaSemanalUseCase`/`EleccionDiaSemanalService`. Nuevo agregado `domain/model/eleccion/EleccionDiaSemanal` + persistencia completa sobre `dias_semanales_habito`. Traducción de `chooseWeeklyHabitDay` (`weeklyChoice.ts`): ancla de semana **MONDAY** (lunes de calendario, no semana de programa — el repo viejo migró de PROGRAM a MONDAY el 2026-08-07 por un bug de desalineamiento, documentado en `weeklyChoice.ts`; se portó directamente la versión vigente, MONDAY), elegir un día reemplaza (borra+guarda) cualquier elección previa de esa semana, solo se puede elegir hoy o un día futuro de la semana vigente, día 0 de programa rechazado (vista previa).

**Fuera de alcance, ambas decisiones explícitas y documentadas ya en D-H2/D-H3 antes de esta pasada:**
- No valida el desbloqueo escalonado (`isHabitUnlocked`) — D-H2, el algoritmo de staggering no está portado.
- No genera el track de HOY cuando se elige hoy (`seedTrackForChosenDay` del repo viejo) — y, más de fondo, **`GenerarTracksDelDiaUseCase` sigue sin filtrar por elección semanal (D-H3 sigue abierto)**: un hábito de elección semanal hoy genera track TODOS los días que su horario aplique, no solo el elegido. Esta pasada agrega la persistencia de la elección pero no cierra D-H3 — la plumbing (`LoadEleccionDiaSemanalPort`) ya existe para cuando se aborde.

Tests: `EleccionDiaSemanalTest` (dominio) y `EleccionDiaSemanalServiceTest` — día 0 rechazado, hábito sin elección semanal rechazado, fecha fuera de la semana rechazada, elección reemplaza la anterior.

### 12.3 Renombre de hábitos (`GREEN_JUICE`/`WARM_LEMON_WATER`)

`PUT`/`DELETE /api/v1/habits/{habitId}/rename` (ruta literal, D-36), `RenombrarHabitoUseCase`/`QuitarRenombreHabitoUseCase`/`RenombreHabitoService`. Nuevo agregado `domain/model/renombre/RenombreHabito` + persistencia sobre `renombres_habito`. Traducción literal de `renameableKeys.ts`: **solo** `GREEN_JUICE`/`WARM_LEMON_WATER` (las dos bebidas), emparejado por `claveSistema` — nunca por título (el título es editable desde el panel y emparejar por texto haría desaparecer la función en silencio, mismo motivo documentado ya para Pastilla Renacer/Día sin celular). Solo hasta el **día 0** de programa (`RENAME_ALLOWED_UNTIL_PROGRAM_DAY = 0`) — después el hábito ya generó tracks con su nombre. Topes de longitud: título 60, motivo 200 (`RENAME_TITLE_MAX_LENGTH`/`RENAME_REASON_MAX_LENGTH`, validados en el dominio, no solo en el DTO — CLAUDE.MD §5.4.3 nivel 3).

**Simplificación:** la respuesta no incluye `originalTitle` (el título del catálogo) — el repo viejo lo agregaba para que la app ofrezca "volver al original"; acá el cliente ya lo tiene del catálogo. El nombre resuelto (custom si existe, si no el del catálogo) **no se aplica todavía** en `RegistroHabitoConCatalogoResponse` (§11) — `resolveHabitTitle` del repo viejo no se portó a la proyección del hueco #10; sigue mostrando el título del catálogo sin importar el renombre. Pendiente de una pasada futura que cruce ambos huecos.

Tests: `RenombreHabitoTest` (dominio — título/motivo vacíos o demasiado largos, actualizar) y `RenombreHabitoServiceTest` — hábito no renombrable rechazado, fuera de la ventana del día 0 rechazado, renombra en el día 0, quitar borra el renombre, suspendido rechazado.

### 12.4 `habit-unlocks` — plan de desbloqueo escalonado (SOLO LECTURA)

`GET /api/v1/habit-unlocks` (ruta literal, D-36), `ConsultarDesbloqueosHabitoUseCase`/`DesbloqueoHabitoService`. Nuevo agregado `domain/model/desbloqueo/DesbloqueoHabito` (solo `rehydrate`, sin caso de uso de escritura) + persistencia de solo lectura sobre `desbloqueos_habito`.

**Alcance deliberadamente reducido:** el repo viejo (`habitStaggering.ts`/`staggerService.ts`, ~1470 líneas, D-H2) reparte el catálogo completo en lotes (días 1/3/5/7) y deja que el aprendiz reacomode lotes — ese ALGORITMO sigue sin portarse, es la deuda más grande documentada del módulo. Esta pasada solo expone, en lectura, lo que ya esté guardado en `desbloqueos_habito` — sin escribir ni reorganizar nada. `enabled` es una aproximación: `true` si hay al menos un desbloqueo guardado, en vez del campo propio del perfil (`staggeredHabitsAt`) que este backend no tiene todavía.

Tests: `DesbloqueoHabitoServiceTest` — suspendido rechazado, sin desbloqueos → `enabled=false`, con desbloqueos → `enabled=true` y los items.

> **Corregido 2026-09-04 (D-87 y D-88).** El título de esta sección decía **SOLO LECTURA** y el párrafo de arriba decía "sin escribir ni reorganizar nada": las dos cosas dejaron de ser ciertas y se corrigen acá en vez de más adelante. Hoy `habit-unlocks` **escribe**:
>
> - `PUT /api/v1/habit-unlocks/{habitId}` — agrega el hábito al plan. Cuerpo **opcional** `{"unlockDay": n}` (1–90): para qué día del programa quiere el aprendiz que arranque. **Sin cuerpo se comporta como antes** (arranca hoy), así que ningún cliente ya publicado cambia. Pedir un día **anterior** al día actual del aprendiz devuelve **400** — los días ya vividos ya generaron o no sus registros, y desbloquear hacia atrás le mentiría a la coherencia de esos días. Idempotente por la PK compuesta: volver a elegir con otro `unlockDay` **no** mueve la fila; para cambiar el día hay que `DELETE` y volver a elegir.
> - `PATCH /api/v1/habit-unlocks/{habitId}` — interruptor ACTIVO/PAUSADO **de ese aprendiz** (`pausado_en`, V23). Nunca toca `habitos.activo`, que es del catálogo compartido y es de admin.
> - `DELETE /api/v1/habit-unlocks/{habitId}` — lo saca del plan. Idempotente.
>
> Lo que sigue **sin** portarse es el ALGORITMO de escalonamiento por lotes (D-H2), que es otra cosa: esto es alta/baja autoservicio de a un hábito.
>
> **`dia_desbloqueo` ya no es un número decorativo.** `RegistroService.generarInterno` saltea los hábitos cuya fila tenga `dia_desbloqueo > diaPrograma` (además de los pausados). Antes de D-88 el número se guardaba y el hábito generaba track igual esa misma noche. Se mantiene la compatibilidad de D-87: un hábito **sin fila** en `desbloqueos_habito` se sigue generando como siempre.
>
> Tests que lo cubren: `DesbloqueoHabitoServiceTest` (día futuro, día actual, día ya vivido → 400, fuera de rango → violación de constraint) y `RegistroServiceTest` (`generarSalteaElHabitoElegidoParaMasAdelante`, `generarIncluyeElHabitoCuandoLlegaSuDia`).

> **Corregido 2026-09-06 (E-138 / D-116).** El bloque de arriba —y el `PUT` que describe— daba por
> sentado que el plan es solo del catálogo. **No lo es: un hábito `PERSONAL` del propio aprendiz
> también entra en `desbloqueos_habito`.** Hasta este cambio `PUT /api/v1/habit-unlocks/{habitId}`
> rechazaba con **400 `"Solo se eligen habitos del catalogo, no habitos personales"`** cualquier
> hábito que no fuera de SISTEMA, y como el móvil asegura la fila con ese `PUT` antes de mandar el
> `PATCH` (D-99), **el interruptor ACTIVO/PAUSADO no funcionaba sobre ningún hábito propio.**
>
> - Ahora el `PUT` acepta: hábitos del catálogo **activos**, y hábitos `PERSONAL` **del actor**. El
>   hábito personal de **otro** aprendiz responde **404** (no 403: un 403 confirmaría que ese id
>   existe), y uno dado de baja (`activo = false`) responde 400.
> - `PATCH` y `DELETE` **no cambiaron**: nunca discriminaron por ámbito. Un hábito personal siempre
>   es `desactivable`, así que nunca recibe el 409 de "hábito obligatorio".
> - La pausa de un hábito personal es **la misma** que la de uno de catálogo: rango
>   `pausado_en`/`pausado_hasta` en la zona del aprendiz, con reanudación derivada de la fecha (V31).
>   No hay una regla distinta para los hábitos propios, y **no hizo falta ninguna migración**.
>
> Tests: `DesbloqueoHabitoServiceTest` (propio aceptado, ajeno → 404, dado de baja → 400, y la
> secuencia completa PUT+PATCH de pausa y reactivación) y `PausaHabitoPersonalIT` (Testcontainers:
> la fila entra en Postgres con un `habito_id` de ámbito PERSONAL, el hábito pausado no genera track,
> y vuelve solo al día siguiente del último día de la pausa).

### 12.5 «Solo esta semana» y repetir la semana (spec 028, D-296) — 2026-10-31

`PlanDeLaSemanaUseCase` y `RepetirSemanaUseCase` (controladores `PlanDeLaSemanaController` y `RepetirSemanaController`, bajo `/api/v1/habit-preferences`). Un cambio «solo esta semana» es una fila
de `horarios_habito_por_fecha` (V37/V38) ampliada con varios avisos y «Cómo suena» (V130/V131); repetir una semana en la siguiente es escribir, en la semana destino, las mismas filas por
fecha que tiene la modelo (función pura `RepeticionDeSemana`, idempotente, todo o nada). Reglas: solo fechas posteriores a hoy, solo hábitos que le corresponden a la persona, sin cupo, un obligatorio no se
apaga, las pausas no se repiten. Contratos y decisiones: `specs/028-planificacion-semana-y-mes/` y D-296. Tests: `CambioDeFechaTest`, `PlanDeLaSemanaTest`, `RepeticionDeSemanaTest` (dominio), `PlanDeLaSemanaServiceTest`,
`RepeticionDeSemanaServiceTest`, `FechaPropiaPersistenceAdapterTest`, `PlanificacionDeLaSemanaIT` (Testcontainers) y los dos controladores con su 403 para la cuenta suspendida.

---

## 13. Hueco #13 — evidencia al cerrar la racha "Día sin celular" — completado 2026-08-26

**Problema:** `POST /habit-tracks/phone-free/complete` no aceptaba evidencia — el repo viejo (`phoneFree.ts`, `completePhoneFreeRun`) exige SIEMPRE evidencia (foto/audio/nota) para cerrar, precisamente porque "marcar tareas a mano no existe" y el catálogo pide "declaración + foto del cuaderno".

**Solución:** `CerrarRachaCommand` ahora exige `tipoEvidencia` (FOTO/AUDIO/TEXTO — espejo de `TipoEvidencia` de `evidence.api`, mismo enum que usa el resto del módulo) + `bucket`/`rutaStorage` (no-TEXTO) o `contenidoTexto` (TEXTO) + `timestampExif` opcional. `RachaService.cerrar()` registra la evidencia vía `evidence.api.RegistrarEvidenciaPort`, colgada del **registro en que ARRANCÓ la racha** (no del de hoy — es el que se completa y el que lleva los puntos, mismo criterio que el repo viejo). Se agrega también `SolicitarUrlAdjuntoRachaUseCase` (`POST /habit-tracks/phone-free/evidence/upload-url`) siguiendo el mismo patrón upload-url→PUT→confirm que ya usan `rocks`/`onboarding`/`habit-tracks/{id}/evidence` — bucket propio `dia-sin-celular/`, mismo bucket físico `renaser-files` que el resto del backend.

**No se tocó** `sesiones_bloqueo.evidencia_salida_bucket/ruta` — esas columnas son de un concepto distinto (evidencia de SALIDA TEMPRANA del Santuario/`SesionBloqueo`, no del cierre de la racha "Día sin celular"/`RachaSinCelular`) y no correspondían a este hueco.

Tests: `RachaServiceTest` extendido — `cerrarConEvidencia` ahora exige evidencia en todos los casos, nuevo test que verifica el `RegistrarEvidenciaComando` exacto (destino = el registro que arrancó la racha, no el de hoy), nuevos tests de `solicitarUrl` (URL firmada para la racha activa, sin racha activa lanza).

---

## 14. Bonus — "Bitácora Nocturna" (Diario Nocturno) — completado 2026-08-26

Fuera del encargo A-D, agregado a pedido explícito del coordinador tras confirmar con el agente de `rocks` que el "Diario Nocturno" del hueco #16 **es el mismo concepto que `habits.domain.model.diario.EntradaDiario`** (dominio, puertos y persistencia ya completos, incluido `TipoEntradaDiario.BITACORA_NOCTURNA`) — solo faltaba el caso de uso de escritura y el controller.

`GET`/`PUT /api/v1/journal/today` (ruta literal del contrato viejo, R-05/R-06 — vivía en la feature `rocks` de Next.js, pero `entradas_diario` es tabla de `habits` en este backend, así que el endpoint se construyó acá). `EscribirBitacoraNocturnaUseCase`/`ConsultarBitacoraNocturnaUseCase`/`BitacoraNocturnaService`: upsert por (participante, fecha de HOY en su timezone, `BITACORA_NOCTURNA`) — escribir dos veces el mismo día pisa el contenido anterior, no acumula. Al menos uno de `textContent` o `audioBucket`+`audioPath` es obligatorio (mismo `refine` que `UpsertJournalEntryInput` del repo viejo). El audio ya debe estar subido vía `AlmacenamientoPort` (patrón upload-url del backend, no una URL directa como en el repo viejo — P-03, nunca persistir una URL).

**Fuera de alcance:** `transcripcion` (el dominio tiene el campo pero ningún mutador público — se llena por un proceso de transcripción async que no existe en este backend todavía). Sin endpoint de upload-url dedicado para el audio de esta bitácora — reutiliza el patrón, pero no se construyó un endpoint propio (`/api/v1/journal/today/evidence/upload-url` o similar) en esta pasada; el cliente tendría que usar otro camino existente para conseguir bucket/ruta antes de llamar al PUT.

Tests: `BitacoraNocturnaServiceTest` — suspendido rechazado, comando sin texto ni audio rechazado en el constructor, primera escritura crea la entrada, escribir de nuevo el mismo día pisa el contenido.

Esto desbloquea, del lado de `habits`, el Espejo Sombra de `rag` (`habits.api.EntradaDiarioFinder`/`EntradaDiarioSummary`, D-50) — ese consumidor ya podía leer entradas existentes, pero hasta ahora nada las escribía.

---

## 15. Estado / checklist DoD — actualizado 2026-08-26

- [x] `domain/` de los agregados nuevos (`eleccion/`, `renombre/`, `desbloqueo/`) plano, sin imports de Spring/JPA/Jackson
- [x] Tests unitarios de dominio para las reglas nuevas (`RegistroEspirituTest`, `EleccionDiaSemanalTest`, `RenombreHabitoTest`)
- [x] Comandos self-validating para los casos de uso nuevos
- [x] Controllers tontos: sin repositorios, sin `@Transactional`, sin `if` de negocio
- [x] DTOs de salida como proyección explícita (`RegistroHabitoConCatalogoResponse` agrega campos sin romper el contrato viejo)
- [x] Pruebas de seguridad §0.3 en los servicios nuevos: suspendido → `NotAuthorizedException` en los 6 servicios nuevos/tocados (`EspirituService`, `TracksDelDiaProyeccionService` vía `ConsultarTracksDelDiaUseCase`, `PreferenciaHorarioService`, `EleccionDiaSemanalService`, `RenombreHabitoService`, `DesbloqueoHabitoService`, `BitacoraNocturnaService`); rol≠TRAINEE → `NotAuthorizedException` en `EspirituService` (mismo criterio que `radar`, RD-3)
- [ ] `ArchitectureTest`/`./mvnw clean test` — no ejecutados por este agente (regla del encargo: nunca correr Maven), el supervisor los corre
- [x] Avance documentado en este archivo (§10-14), con honestidad explícita de lo que quedó afuera en cada sección
- [x] Bitácora de errores (`docs/BITACORA_ERRORES.md`) — revisada; no se encontró ningún error/bug de configuración real durante esta pasada (correcciones de diseño ya documentadas en §10.2, con fuente y fecha)

**Preguntas abiertas nuevas de esta pasada (CLAUDE.MD §0.6), consolidadas:**

1. Espejo Espíritu→Pastilla Renacer, no implementado (§10.4).
2. `isProgramCompleted` (post-programa, cupo de edición libre para siempre) no existe en `ConsultarProgresoParticipanteHabitsPort` (§12.1).
3. Ventanas de edición extendida de OTROS hábitos no se excluyen de la cuota reportada — solo la del hábito que se edita (§12.1).
4. D-H3 sigue abierto: `GenerarTracksDelDiaUseCase` no filtra por elección semanal (§12.2, ya documentado antes de esta pasada, sigue sin cerrar).
5. Renombre de hábito no se refleja todavía en la proyección del hueco #10 (§12.3).
6. Staggering (D-H2) sigue sin portarse — `habit-unlocks` es de solo lectura (§12.4).
7. Sin endpoint de upload-url dedicado para el audio de la Bitácora Nocturna (§14).

---

## 16. `CompletarClaseDiariaHabitoUseCase` — cierre del gap #23 con `academy` (DAILY_CLASS) — completado 2026-08-26

**Encargo:** el gap #23 de `docs/historial/PLAN_INTEGRACION_FRONTEND.md` (`POST /classroom/clase-diaria`
completar) estaba diferido a coordinar con `habits` — `academy` no sabía si el hábito
`DAILY_CLASS` ya existía en este backend ni cómo se relacionaba con "ver la clase de hoy".

**Investigación contra el repo viejo, con cita exacta** (`RenaserBack`,
`clase-diaria/service.ts:55-90` + `habits/service.ts:1542-1811`): completar la Clase Diaria son
**dos escrituras relacionadas, no un solo concepto**.

```ts
// Se guarda antes de completar el hábito. Ambos pasos son idempotentes: si una red se corta
// entre ellos, repetir la acción termina el segundo sin duplicar progreso ni puntos.
const completed = await habitService.completeTodayDailyClassWithSummary(userId, resumen)
if (!completed.success) return completed
await repo.markLeccionCompleted(userId, clase.leccionId)
```

`DAILY_CLASS` **sí es** un hábito de catálogo real (`claveSistema`), verificado contra
`DAILY_CLASS_SYSTEM_KEY`/`isDailyClassHabit` (`habits/service.ts:1542-1546`) — y ya estaba citado
como ejemplo en el javadoc de `SelectorHabito`/`PoliticaHabito` de este mismo backend, aunque
todavía no tenía ningún caso de uso que lo resolviera por su clave.

**Qué se construyó, sin tocar BD (D-40):**

- `LoadHabitoPort.porClaveSistema(String)` — nuevo lookup por `clave_sistema` (columna ya existía,
  `UNIQUE`, sin usar todavía desde ningún puerto). Implementado en `HabitoPersistenceAdapter` +
  `SpringDataHabitoRepository.findByClaveSistema`.
- `habits.api.CompletarClaseDiariaHabitoUseCase` (nuevo, `@NamedInterface`) — localiza el registro
  de HOY del hábito `DAILY_CLASS` sin exponer su `RegistroHabitoId` al llamador, y delega el
  cálculo de puntos/ventana/evento de dominio en el `CompletarRegistroUseCase` ya existente (no se
  duplica esa lógica — sigue viviendo en un solo lugar, `RegistroService`, tal como exige el
  javadoc de `PoliticaHabito`). Idempotente: si el registro de hoy ya está `COMPLETADO`, devuelve
  el resultado ya otorgado sin volver a completar. Implementado en `ClaseDiariaHabitoService`.
- **Deliberadamente NO es un "completar cualquier hábito por clave" genérico.** El repo viejo
  cierra el bypass de evidencia de `completeDailyClassTrack` a `DAILY_CLASS` únicamente — la ruta
  pública de completar hábitos (H-02) no puede activarlo para ningún otro. Generalizar este puerto
  abriría, para cualquier módulo futuro que importe `habits.api`, un atajo para completar hábitos
  con evidencia obligatoria sin subirla.
- Defensa propia dentro de `ClaseDiariaHabitoService`: aunque hoy el único llamador (`academy`) ya
  valida cuenta suspendida antes de llegar acá (resolviendo la Clase Diaria del día), el puerto es
  público y no confía en que todo futuro llamador repita ese chequeo.

**Del lado de `academy`:** `CompletarClaseDiariaUseCase` (nuevo puerto), implementado en
`ClaseDiariaService` junto a la resolución de lectura ya existente. Revalida en servidor que la
lección pedida coincide con la Clase Diaria real de hoy (403 si no), delega en el puerto de
`habits` y recién después llama al `CompletarLeccionUseCase` de `academy` ya existente — mismo
orden que el repo viejo. Envuelto en una única `@Transactional` (CLAUDE.MD §9.1): ambos pasos ya
son idempotentes por separado, así que la transacción local no cambia el comportamiento ante un
reintento, solo lo hace atómico (ventaja real del monolito frente al repo viejo, que dependía de
la idempotencia de cada paso porque no tenía una transacción compartida). Nuevo endpoint
`POST /api/v1/classroom/clase-diaria`. Detalle completo en `docs/MODULO_ACADEMY.md` §6 (AC-13).

**Tests (unitarios, Mockito, sin Spring/Postgres):** `ClaseDiariaHabitoServiceTest` — camino feliz
delegando en `CompletarRegistroUseCase`, idempotencia si ya estaba `COMPLETADO`, suspendido →
`NotAuthorizedException`, sin hábito `DAILY_CLASS` en catálogo → `NoSuchElementException`, sin
registro de hoy → `NoSuchElementException`, resumen corto rechazado en el constructor del comando.
Del lado de `academy`, `ClaseDiariaServiceTest` extendido con los mismos casos más "lección que no
es la de hoy" (403).

**Qué quedó fuera:** no se tocó `RegistroService`/la matriz de políticas (`PoliticaHabito`) — no
hizo falta una `PoliticaHabito` propia para `DAILY_CLASS` porque el nuevo puerto no pasa por la
ruta genérica de completar (H-02); si el día de mañana se necesita bloquear el completado directo
de `DAILY_CLASS` vía H-02, ese es un cambio aparte, en `RegistroPoliticasHabito`.

---

## 17. Panel admin de catálogo — hueco #11 — completado 2026-08-26 (adjuntos ENLACE solamente)

**Encargo:** `docs/historial/PLAN_INTEGRACION_FRONTEND.md` #11 — `habitsAdmin.ts` (cliente ya escrito,
`C:\renaserPlayStore\src\services\habitsAdmin.ts`) esperaba un backend admin de catálogo, horarios
y guías/adjuntos que todavía no existía. La capa de LECTURA de estos tres agregados ya existía
(usada por `TracksDelDiaProyeccionService`); lo que faltaba era la capa de ESCRITURA
administrativa.

### 17.1 Invariantes de `Habito` protegidos deliberadamente (y por qué)

Antes de exponer un endpoint de edición se revisaron los invariantes de `Habito` contra el resto
del código que ya lo consume:

- **`claveSistema` — inmutable, ni antes ni ahora tenía setter.** `SelectorHabito.PorClaveSistema`
  (usado hoy por `PoliticaHabito`/`RegistroPoliticasHabito`, ej. `PASTILLA_RENACER`, `DAILY_CLASS`
  del §16) resuelve políticas por esta clave — cambiarla en caliente deja una política ya indexada
  apuntando a un hábito distinto sin que nada lo note. El DTO de creación/edición del panel admin
  (`CreateHabitRequest`/`UpdateHabitRequest`) ni siquiera tiene este campo — el panel admin no crea
  claves funcionales, esas las siembra la migración baseline.
- **`tipo` — se hizo explícitamente inmutable post-creación, aunque el tipo TS del cliente
  (`UpdateHabitInput`) técnicamente permite mandar `habitType` en la edición.** `SelectorHabito.PorTipo`
  usa `tipo` para reglas estructurales (`BLOQUEO` = Santuario, ver §0.4) y el significado de un
  `registro_habito` ya generado depende de qué tipo tenía el hábito al crearse (Santuario vs
  completar directo). Reclasificar un `CHECKBOX` en `BLOQUEO` después de que ya existan tracks es
  un cambio de regla de negocio no confirmado por nadie — se decidió **no implementarlo**:
  `UpdateHabitRequest.habitType` se acepta en el JSON (para no romper si el cliente lo manda) pero
  se ignora al construir el comando, documentado explícitamente en el javadoc del DTO y de
  `Habito.actualizarDetalles`.
- **`ambito`/`participanteId` — identidad del agregado, nunca se reasignan.** No expuesto en ningún
  DTO de escritura.
- **Categoría/exigencia de evidencia/opcionalidad — sí editables**, no tienen ningún consumidor que
  dependa de que permanezcan fijas tras la creación.

Se agregó `Habito.actualizarDetalles(DetallesHabito, Instant)` (value object nuevo,
`domain/model/habito/DetallesHabito.java`) y `Habito.activar(Instant)` (faltaba el inverso de
`desactivar`). Un test de dominio (`HabitoTest.tipoYClaveSistemaNoTienenNingunMetodoMutadorPublico`)
documenta la garantía: ningún método de instancia toca `tipo` ni `claveSistema` fuera del
constructor privado.

### 17.2 Qué se construyó

```
habitoadmin/    (nuevo) — ConsultarCatalogoAdminUseCase, Crear/Actualizar/CambiarActivo/EliminarHabitoUseCase
                HabitoAdminService, HabitoAdminGuard (compartido por los 3 servicios de este hueco)
                HabitoAdminController — /api/v1/admin/habits (GET, POST, POST /{id}, POST /{id}/toggle, DELETE /{id})
horarioadmin/   (nuevo) — Consultar/Crear/Actualizar/EliminarHorarioHabitoUseCase, HorarioHabitoAdminService
                HorarioHabitoAdminController — /api/v1/admin/habits/{id}/schedules, /schedules/{id}
guiaadmin/      (nuevo) — Consultar/Upsert/EliminarGuiaHabitoUseCase, Crear/EliminarAdjuntoGuiaUseCase
                GuiaHabitoAdminService, GuiaHabitoAdminController + GuiaAdjuntoAdminController
```

- **Corregido 2026-10-31 (E-659, issue #44).** `HabitoAdminService.crear` no escribía el horario del hábito y
  `RegistroService` solo genera el registro del día si algún horario lo cubre: un hábito creado desde el panel
  quedaba activo, con audiencia y invisible para todos. Ahora el alta crea su fila de `horarios_habito` en la misma
  transacción (`HorarioHabito.todoElPrograma`: Día 1 en adelante, todos los días, sin día final ni cierre; la hora
  de disparo es opcional y sin ella el hábito vale todo el día, como DESPERTAR) y la migración `V123` completó los
  hábitos del programa que ya estaban activos y sin horario. Activar desde el panel uno inactivo que no tenga
  ninguna fila (los cuatro heredados de `V9`) repite el síntoma: queda anotado en E-659 como pendiente.
- **`HorarioHabito` ganó `actualizarRango` y `diaInicio` pasó a mutable** (antes `final`) — el panel
  admin puede correr el rango de días de un horario existente; no hay ningún consumidor que
  dependiera de que `diaInicio` fuera inmutable (a diferencia de `tipo`/`claveSistema` en `Habito`).
- **`GuiaHabito` ganó `actualizarContenidoCompleto`, `cerrarEn` y `establecerDiaFin`** (value object
  nuevo `ContenidoGuia`). El endpoint de guías (`UpsertGuiaHabitoUseCase`) es un upsert real por
  `(habitoId, diaInicio)` — mismo `UNIQUE` de `guias_habito` — con `closePrevious`: si viene en
  `true`, cierra en `diaInicio-1` la guía abierta (`diaFin IS NULL`) más reciente del hábito, salvo
  que sea la misma que se está editando (test `upsertConClosePreviousNoSeCierraASiMisma`).
- **`AdjuntoGuia` NO tenía NINGUNA persistencia** (solo dominio, documentado en §1 de este archivo
  como pendiente) — se construyó el stack completo (`AdjuntoGuiaJpaEntity`, mapper con los dos
  enums espejo `SeccionGuiaJpa`/`TipoMedioGuiaJpa`, `SpringDataAdjuntoGuiaRepository`,
  `AdjuntoGuiaPersistenceAdapter`) más los puertos `Load/SaveAdjuntoGuiaPort`.
- **Traducción de vocabulario en la frontera REST** (CLAUDE.MD §5.4.1, a mano): el dominio habla
  español (`CALIFICACION`, `BLOQUEO`, `CUERPO`/`MENTE`/`CONSCIENCIA`/`ESPIRITU`, `OPCIONAL`/
  `OBLIGATORIA`, `QUE_HACER`/`COMO_HACERLO`/..., `ENLACE`/`IMAGEN`/`AUDIO`) y `habitsAdmin.ts` habla
  inglés (`RATING`/`BLOCKING`, `BODY`/`MIND`/`CONSCIENCE`/`SPIRIT`, `OPTIONAL`/`REQUIRED`,
  `WHAT_TO_DO`/`HOW_TO_DO`/..., `LINK`/`IMAGE`/`AUDIO`) — el mapeo de categorías está tomado literal
  del comentario de la propia siembra SQL (`V1__baseline_renaser.sql`: "BODY→CUERPO, MIND→MENTE,
  CONSCIENCE→CONSCIENCIA, SPIRIT→ESPIRITU"), no inventado.
- **`PATCH` real para horarios** (`ActualizarHorarioHabitoUseCase`): `UpdateScheduleInput` del
  cliente distingue "clave ausente" (no tocar) de "clave presente en `null`" (limpiar, ej. volver el
  horario abierto quitando `endDay`) — un record normal no puede distinguir eso, así que
  `HorarioHabitoAdminController.actualizar` lee el body como `JsonNode` (única excepción al mapeo a
  mano con DTOs tipados de esta pasada) vía `PartialUpdateScheduleRequest.from(JsonNode)`.
- **`updateHabit` (catálogo) SÍ es reemplazo completo, no merge parcial** — decisión de alcance
  documentada en el javadoc de `UpdateHabitRequest`: aunque el tipo TS del cliente marca todo
  opcional, se asumió que el panel siempre reenvía el formulario completo ya hidratado (patrón
  estándar de una pantalla de edición), evitando construir la misma capa de "ausente vs. null" que
  sí hizo falta para horarios.
- **Borrado de hábito (`DELETE /api/v1/admin/habits/{id}`) es físico, no lógico** — `SaveHabitoPort.eliminar`
  deja que la FK `RESTRICT` de `registros_habito.habito_id` (P-02, "el catálogo no arrastra
  historial") frene el DELETE con una violación de integridad si el hábito ya tiene tracks; el
  `GlobalExceptionHandler` ya traducía `DataIntegrityViolationException` a 409 (nada nuevo que
  escribir ahí). Un hábito sin historial se borra de verdad; uno con historial se da de baja lógica
  con el toggle (`activo=false`).

### 17.3 Autorización

Mismo criterio que `CategoriaMuroService` (`community`)/`EvidenciaService`/etc.: ADMIN/ALCHEMIST,
`SUSPENDED` → 403. Extraído a una clase compartida DENTRO del módulo (`HabitoAdminGuard`, package-
private) en vez de duplicado 3 veces en los 3 servicios nuevos — la duplicación *entre* módulos es
deliberada (CLAUDE.MD §4.3), pero duplicar dentro del mismo módulo no protege ningún límite de
Modulith. El actor viaja por `X-Actor-Id` (patrón temporal de todo este backend mientras B-2 sigue
bloqueante) — el cliente ya escrito (`habitsAdmin.ts`) manda `Authorization: Bearer` (JWT de
Supabase), que este backend todavía no valida; es la misma deuda conocida de siempre, no una nueva.

### 17.4 Qué quedó explícitamente sin cubrir

1. **Subida de archivo para adjuntos IMAGEN/AUDIO** (`POST .../guide-attachments/upload`,
   multipart). Solo se construyó el adjunto tipo ENLACE (`CrearAdjuntoGuiaEnlaceUseCase`) — cubre
   el caso de uso real documentado en el propio cliente ("el vídeo se queda como enlace de YouTube,
   decisión de Luis 2026-08-11"). Subir un archivo de verdad necesita (a) manejo de multipart —
   sin precedente en este backend, ningún controller usa `MultipartFile` todavía — y (b) un puerto
   de almacenamiento que reciba bytes directos: `shared.application.ports.out.AlmacenamientoPort`
   solo firma URLs de subida/lectura (patrón presign-and-PUT), no acepta un archivo. Construir esto
   a medias bajo presión de tiempo, sin poder correr los tests contra un bucket real, parecía peor
   que dejarlo documentado.
2. **CRUD de `categorias_habito`/`iconos_habito`** (las tablas-catálogo, P-23) no se tocó — el
   encargo pedía catálogo de hábitos/horarios/guías, no administrar las categorías en sí. El mapeo
   de categorías (`HabitCategoryDto`) asume las 4 claves ya sembradas; si se agrega una 5ª
   categoría a la tabla sin actualizar este enum, la respuesta de listado explota con
   `IllegalStateException` (409) — riesgo bajo porque el propio cliente (`HabitCategory` en
   `habitsAdmin.ts`) tampoco soporta una 5ª categoría hoy.
3. **`icono_clave` no es editable desde el panel** — `AdminHabit`/`CreateHabitInput` del cliente no
   tienen ningún campo de ícono; se deja `null` en la creación, igual que antes de esta pasada.

### 17.5 Tests

- Dominio (sin Spring): `HabitoTest`, `HorarioHabitoTest`, `GuiaHabitoTest` — invariantes de rango,
  el invariante protegido de `tipo`/`claveSistema`, `cerrarEn`/`establecerDiaFin`.
- Aplicación (Mockito): `HabitoAdminServiceTest`, `HorarioHabitoAdminServiceTest`,
  `GuiaHabitoAdminServiceTest` — mentor rechazado, admin suspendido rechazado (test de autorización
  negativa exigido por CLAUDE.MD §0.3), 404 sobre ids inexistentes, semántica de `closePrevious`
  (incluida "no se cierra a sí misma"), semántica PATCH de horarios (omitido vs. limpiar).
- Integración (Testcontainers): `GuiaHabitoPersistenceAdapterTest`, `AdjuntoGuiaPersistenceAdapterTest`
  (adaptador enteramente nuevo) — guardar/recuperar, `masRecienteAbierta`, cascada de borrado
  `guía → adjuntos`.
- No se agregó el "test de reflexión que falle si un endpoint no declara `@RequiresPermission` ni
  `@PublicEndpoint`" que pide CLAUDE.MD §0.3: ese mecanismo de anotaciones **todavía no existe en
  este backend** (confirmado — ver `docs/BITACORA_ERRORES.md`/comentario en
  `AccountRequestController`, "NO todavía con @RequiresPermission + AccessGuard"); el criterio real
  usado hoy en todo el código (`requireAdmin` a mano en el servicio) es el que se replicó aquí,
  igual que en `community`/`evidence`/`rag`/`support`.

---

## 18. Verdugo y hábitos personales — hueco #18, mitad de `rocks` — investigado 2026-08-26

**Encargo:** confirmar si `rocks.DestinoVerdugo` acepta hábitos personales por FK, y si falta un
valor para "Código Renaser". No se tocó ningún archivo de `rocks` — los dos hallazgos fueron de
solo lectura.

- **Hábitos personales: YA funciona, verificado contra la base real, sin cambio de código.**
  `registros_habito.habito_id` referencia la tabla unificada `habitos` (P-12 — SISTEMA y PERSONAL
  conviven en la misma tabla, discriminados por `ambito`). `rocks.VerificarDestinoVerdugoPersistenceAdapter.registroHabitoPerteneceA`
  hace `SELECT COUNT(*) FROM registros_habito WHERE id = ? AND participante_id = ?` — nunca
  joinea `habitos.ambito`. Un evento Verdugo contra el track de un hábito PERSONAL pasa exactamente
  igual que contra uno SISTEMA. Se agregó `VerificarDestinoVerdugoPersistenceAdapterTest` (nuevo,
  con Testcontainers) en `rocks` para dejarlo probado, no solo leído.
- **Código Renaser (`RADAR`): sigue sin valor en `DestinoVerdugo`, y no se agregó.** Dos bloqueantes
  reales, no uno solo de esquema: (1) `eventos_verdugo` tiene el CHECK `verdugo_un_destino` atado a
  exactamente dos columnas (`registro_habito_id`/`roca_diaria_id`) — agregar un tercer destino
  necesita una columna nueva, y la BD está congelada (D-40) sin una razón de negocio confirmada
  todavía; (2) más de fondo, **Verdugo dispara sobre un plazo vencido y `registros_radar` no tiene
  ningún plazo**: es un log append-only (`RegistroRadar`, sin `diaFin` ni estado pendiente), y el
  propio §8.0 de este documento ya dejó citado que el gating de horario del Código Renaser "es UX
  del cliente, nunca una restricción de servidor ni de base". Sin una regla de negocio confirmada
  de qué cuenta como "Código Renaser vencido", implementar el valor del enum sería inventar la
  regla que CLAUDE.MD prohíbe. Queda como pregunta abierta para quien confirme esa regla, documentado
  también en `docs/historial/PLAN_INTEGRACION_FRONTEND.md` #18.

## 19. Hueco detectado — "hábitos por rol": no existe, análisis de reutilización antes de construir (2026-08-28)

**Encargo:** el dueño del proyecto notó, probando el frontend, que falta algo de "hábitos por rol"
y preguntó si ya existe el endpoint. Investigado antes de escribir una sola línea: **no existe, en
ninguna de sus dos formas posibles**, y no hay ambigüedad de nombres con algo ya construido.

### 19.1 Qué existe hoy, y qué no

- **`habitos` no tiene ninguna noción de rol.** Ni columna en la tabla (`V1__baseline_renaser.sql`,
  línea 385), ni campo en el dominio (`Habito.java`: `ambito`, `tipo`, `categoriaClave`, sin
  `rolesPermitidos`), ni en las proyecciones REST del catálogo (`AdminHabitResponse`,
  `CreateHabitRequest`).
- **Lo único parecido a "rol" en este módulo es `HabitoAdminGuard`** (ADMIN/ALQUIMISTA) — autorización
  de **quién administra el catálogo**, no de qué hábito ve o completa cada rol. No hay que confundirlos.
- **Ya estaba anotado como pregunta abierta**, §5 punto 4 de este mismo documento: *"ningún endpoint
  de este módulo valida rol todavía más allá de 'es el propio participante'"* — con la única
  excepción ya construida, `radar` (RD-3), que restringe a TRAINEE porque el sistema viejo lo hacía
  explícito.
- **Sí existe el patrón equivalente en otros dos módulos**, y es la referencia real para no inventar
  una forma nueva: `roles_permitidos_curso (curso_id, rol_id)` en `academy` y
  `roles_destino_evento (evento_id, rol_id)` en `calendar` — ambas tablas junction chicas,
  PK compuesta, con índice explícito sobre `rol_id` ("qué X ve tal rol"), referenciando la tabla
  `roles` ya existente (D-21).

### 19.2 Análisis de reutilización (pedido explícito: evitar tabla nueva si se puede)

Depende de cuál de las dos cosas es "hábitos por rol" — son necesidades distintas, con costo distinto:

| Necesidad real | ¿Hace falta tabla nueva? | Por qué |
|---|---|---|
| **(a) Catálogo de hábitos visible según el rol** (ej. un TRAINEE ve unos hábitos, un MENTOR ve otros) | **Sí, inevitable** — no hay ninguna tabla genérica/polimórfica que ya cubra esto. `roles_permitidos_curso`/`roles_destino_evento` son dos tablas ad-hoc idénticas en forma, no una tabla compartida — no hay un mecanismo genérico para "reutilizar" sin tocar esas dos tablas también. La opción de generalizarlas en una sola `roles_permitidos (entidad_tipo, entidad_id, rol_id)` polimórfica existe en teoría, pero **se descarta**: obligaría a migrar `academy` y `calendar`, que ya funcionan y están probados — exactamente el "romper lógica" que se pidió evitar. Lo que sí se reutiliza es la tabla `roles` (ya existe, D-21) y el patrón de forma — la tabla nueva sería `roles_permitidos_habito (habito_id, rol_id)`, mínima, sin tocar ninguna fila existente. |
| **(b) Restricción de quién puede operar/ver sus propios tracks de hábito** (ej. solo TRAINEE completa hábitos, igual que ya pasa en `radar`) | **No, cero tablas nuevas.** Es agregar un guard de rol al servicio existente (mismo patrón que `HabitoAdminGuard` o el chequeo que ya usa `radar`), leyendo el rol que `ActorAutenticado`/`ConsultarProgresoParticipanteHabitsPort` ya resuelven. Puro cambio de código de aplicación. |

**Conclusión de este paso:** no hay forma de evitar una tabla nueva si lo que hace falta es (a); sí se puede evitar por completo si es (b). Falta confirmar cuál de las dos es la necesidad real antes de tocar código — sigue como pregunta abierta de este documento hasta que se confirme.

---

## 20. Cambios de horario diferidos: se aplican de verdad, y el GET que faltaba — completado 2026-08-31

Auditoría del camino diferido de §12.1 (`PATCH /api/v1/habit-preferences/{habitId}`). Tres defectos
confirmados; los dos primeros quedaron en la bitácora (E-53, E-54) porque son bugs reales, no
decisiones de diseño.

### 20.1 Defecto 1 (E-53) — el cambio diferido no se aplicaba nunca

`PreferenciaHorarioService.aplicarEdicion`, rama `if (contexto.diferido())`, solo hacía
`saveCambioPendientePort.save(pendiente)`. Del otro lado no había nadie: `LoadCambioHorarioPendientePort`
no lo inyectaba ningún servicio, `CambioHorarioPendiente.rigeEn(fecha)` no lo llamaba nadie, y
`TracksDelDiaProyeccionService` — el que arma el día del aprendiz — resuelve el horario con
`LoadHorarioHabitoPort` + `LoadPreferenciaHorarioPort`, sin mirar los pendientes. La API respondía
`deferred: true` con su `deferredEffectiveDate`, y al día siguiente no pasaba nada: la fila quedaba
huérfana para siempre.

**Solución — un barrido nocturno, no el camino de lectura.** `PromoverCambiosHorarioProgramadosUseCase`
(puerto in) + `PromocionCambioHorarioService` + `PromoverCambiosHorarioScheduler`
(`infrastructure/adapter/in/scheduler/`, décimo scheduler del repo). El puerto de salida suma
`LoadCambioHorarioPendientePort.queYaRigenEn(fecha)` — `fecha_efectiva <= fecha`, de todos los
participantes en una sola consulta, mismo criterio que `CambioHorarioPendiente.rigeEn`.

Por cada pendiente vencido, dentro de una transacción: escribe las horas en `preferencias_horario`,
registra en `historial_cambios_horario` y borra el pendiente.

- **Por qué un job y no la lectura:** el RNF principal del proyecto es latencia (CLAUDE.MD §3) y
  `TracksDelDiaProyeccionService` es hot path. Resolver los pendientes ahí sería una consulta más por
  hábito, en cada request, para un evento que ocurre como mucho una vez por hábito por día.
- **Por qué un `@Scheduled` propio y no una línea dentro de `ExpirarRegistrosScheduler`:** cerrar el día
  anterior y abrir la configuración del día nuevo son responsabilidades distintas (SRP, §5.4.8) — juntas,
  un fallo de una arrastra a la otra.
- **Hora: `0 40 4 * * *` UTC.** El barrido de `habits` corre a las 05:00 UTC (~00:00 Lima, hora heredada
  del cron viejo) y la promoción tiene que correr **antes**
  (**corregido 2026-10-05, E-534:** el barrido de registros ya corre cada hora en el minuto 0 y vence según el día
  local de cada participante; para Lima sigue venciendo a las 05:00 UTC, así que este orden se mantiene) — el orden conceptual del amanecer es
  "primero queda vigente el horario nuevo, después se cierra lo vencido". Dos `@Scheduled` con el mismo
  cron no garantizan orden (el pool de Spring puede correrlos en paralelo), así que la separación es
  explícita en la hora; 04:40 además no pisa las 04:30 de la purga de `notifications`.
  > **Corregido 2026-10-06 (E-557).** Todo este punto (la hora 04:40 UTC, el orden por margen entre crons y la
  > contrapartida de abajo) quedó superado: el barrido corre **cada hora** (minuto 0) y compara cada `fecha_efectiva`
  > contra el día local de SU participante; el orden con la generación del día es por participante
  > (`GeneracionDeJornadasService` promueve los cambios de esa persona antes de generarle el día), no por la hora de
  > dos crons. Para Lima el cambio rige a las 05:00 UTC, no a las 04:40.
  Contrapartida asumida (ya no aplica): `fecha_efectiva` se calcula en la zona del participante y el barrido compara
  contra la fecha UTC del reloj — para Lima eso adelanta el cambio ~20 minutos (23:40 local), una franja
  donde ninguna ventana de hábito está viva.
- **Idempotencia:** borrar el pendiente en la misma transacción en que se escribe el historial es lo que
  la garantiza — una segunda corrida el mismo día no encuentra nada que promover, así que no duplica
  historial ni falla. `SaveCambioHorarioPendientePort.borrar` ya era idempotente de antes.

### 20.2 Decisión: el cambio diferido SÍ cobra cupo, pero el día que empieza a regir

`historial_cambios_horario` **es** el contador de la cuota semanal (lo dice el javadoc de
`HistorialCambioHorarioPort`), y `requireCupoDisponible` deliberadamente no cobra cuando `diferido` es
true. Eso está bien en el momento del pedido: "no se improvisa el día" no puede convertirse en "perdiste
la decisión", así que el PATCH nunca rechaza un cambio diferido. Pero si la promoción tampoco cobrara,
**diferir sería la vía para saltarse la cuota semanal entera**: bastaría con pedir todos los cambios con
la ventana ya arrancada.

**Se cobra al promover.** Razones:

1. Mantiene la invariante que le da sentido al contador: *una fila de `historial_cambios_horario` = un
   cambio de horario que efectivamente rigió*. Un cambio programado que el aprendiz pisa con otro antes
   de que llegue su fecha no llega a costar nada — correcto, nunca rigió.
2. Cobra en la **semana correcta**: se registra con `cambiado_el = fecha_efectiva`, o sea contra la
   semana de programa en la que el cambio pasa a regir, no contra la del pedido.
3. **La promoción nunca rechaza por falta de cupo.** Puede dejar la cuota de esa semana al tope (o
   pasada); el efecto es que no se pueden reacomodar hábitos *nuevos* hasta la semana siguiente, no que
   se pierda una decisión ya confirmada al aprendiz.

Consecuencia visible en el contrato: la respuesta del PATCH diferido sigue informando la cuota **sin**
contar ese cambio (no hay drift respecto de §12.1) — el cliente lo ve igual, explícito, en el
`pendingChange` del nuevo GET, y la cuota lo refleja al día siguiente.

### 20.3 Defecto 2 (E-54) — la rama diferida violaba una FK la primera vez

`cambios_horario_pendientes` tiene
`FOREIGN KEY (participante_id, habito_id) REFERENCES preferencias_horario (participante_id, habito_id)`
(V1 del baseline). La rama diferida no creaba la fila padre, así que un aprendiz que nunca había editado
ese hábito y lo intentaba con la ventana ya arrancada chocaba contra la FK.

**Reproducido de verdad**, no solo predicho por lectura: `CambioHorarioPendientePersistenceAdapterTest.
sinFilaEnPreferenciasHorarioLaFkRechazaElPendiente` lo dispara contra Postgres real (SQLState 23503).

**Solución:** `asegurarPreferenciaVigente` crea la fila padre antes de guardar el pendiente, **con los
valores vigentes HOY** (si ya hay preferencia propia no hay nada que crear; si no, las horas del
`horarios_habito` que aplica hoy). Nunca con las horas pedidas: el día en curso no se toca. Si el
catálogo no tiene horario aplicable, la fila se crea con `NULL`, que en `preferencias_horario` significa
exactamente "sin override". La congelación del valor del catálogo dura como mucho un día: la promoción
de la mañana siguiente sobrescribe ambas horas.

De paso, el cálculo de "qué rige hoy" quedó en un solo lugar (`resolverVentanaVigenteHoy` →
`VentanaVigenteHoy`), que antes resolvía solo la hora de disparo y ahora resuelve también la hora límite
y si ya existe fila padre.

### 20.4 Defecto 3 — `GET /api/v1/habit-preferences` (solo existía el PATCH)

El aprendiz podía **escribir** su horario pero no leerlo: no había forma de saber qué rige, qué quedó
programado ni cuánto cupo le queda. Escribía a ciegas.

`ConsultarPreferenciasHorarioUseCase` / `ConsultaPreferenciasHorarioService`, aditivo (no toca el PATCH).
Devuelve, por cada hábito activo del aprendiz (mismo conjunto que usa `RegistroService.generar`: catálogo
activo + personales activos):

```json
{
  "habits": [{
    "habitId": "uuid", "title": "Jugo verde",
    "triggerTime": "07:00", "limitTime": "09:00",
    "customized": true,
    "pendingChange": { "triggerTime": "06:00", "limitTime": "08:00", "effectiveDate": "2026-09-01" }
  }],
  "scheduleEdits": { "used": 2, "remaining": 1, "limit": 3, "period": "WEEK" }
}
```

- `triggerTime`/`limitTime`: lo **vigente hoy** (preferencia propia si está seteada, si no el default del
  catálogo — misma resolución que `TracksDelDiaProyeccionService`).
- `customized`: si el horario sale de una fila propia en `preferencias_horario` o viene de fábrica.
- `pendingChange`: `null` salvo que haya un cambio diferido esperando; `effectiveDate` es el mismo dato
  que el PATCH devuelve como `deferredEffectiveDate`.
- `scheduleEdits`: **misma forma y mismos literales** (`FREE`/`WEEK`, D-36) que devuelve el PATCH — se
  reutiliza `HabitPreferenceResponse.ScheduleEditQuotaResponse`, el cliente no reconcilia dos formas del
  mismo dato.
- **Nunca N+1**: horarios, preferencias y pendientes se piden UNA vez cada uno por el conjunto completo
  de hábitos (verificado con `verify(..., times(1))`).

Autoservicio estricto, igual que el resto del módulo: actor de la sesión, `SUSPENDED` → `403`.
Documentado en `docs/api/CONTRATO_DIA_A_DIA.md` §1.7.

### 20.5 Refactors que trajo esta pasada

- **`domain/model/preferencia/CuotaEdicionHorario`** (nuevo, dominio puro): la regla de cuota
  (`DIAS_DE_ACOMODO_LIBRE=7`, `HABITOS_POR_SEMANA=3`, `inicioSemanaPrograma`, literales `FREE`/`WEEK`)
  > **Corregido 2026-09-26 (D-170).** `DIAS_DE_ACOMODO_LIBRE` vale 90: no hay tope de cambios.
  dejó de ser constantes privadas de un servicio, porque ahora la comparten tres caminos que tienen que
  decir lo mismo: el PATCH que la cobra, el GET que la informa y la promoción que la cobra al regir.
  `PreferenciaHorarioService.FREE_SCHEDULE_EDITS_UNTIL_DAY`/`WEEKLY_SCHEDULE_EDIT_LIMIT` siguen
  existiendo, ahora delegando en el dominio (una sola fuente de verdad).
- **`TipoDia.delDia(LocalDate)`** (nuevo, dominio): la regla "domingo → `DOMINGO`, si no `DISCIPLINA`"
  estaba a punto de quedar duplicada en un tercer lugar. `RegistroService.resolverTipoDia` ahora delega.

### 20.6 Tests

| Test | Qué cubre |
|---|---|
| `CambioHorarioPendientePersistenceAdapterTest` (**nuevo**, Testcontainers) | Faltaba, y CLAUDE.MD §0.2 lo exige — su ausencia es la razón por la que E-53 y E-54 sobrevivieron: la única prueba del camino diferido era con mocks, que no ven ni la FK ni las consultas reales. Guardar/recuperar, `deParticipante` filtra por participante, `queYaRigenEn` trae vencidos y de hoy pero no futuros, **la FK del defecto 2**, `borrar` idempotente y efectivo. 6 tests |
| `PromocionCambioHorarioServiceTest` (**nuevo**) | Sin pendientes no toca nada; escribe las horas programadas; recordatorio `null` no pisa el vigente y el explícito sí se aplica; registra en historial con la fecha efectiva (la decisión de cupo); borra el pendiente y una segunda corrida no duplica; sin preferencia previa la crea. 7 tests |
| `ConsultaPreferenciasHorarioServiceTest` (**nuevo**) | Suspendido → 403; sin hábitos no consulta el catálogo de horarios; catálogo vs. preferencia propia y `customized`; expone el cambio programado con su fecha; semana de acomodo no consulta historial; cuota consumida fuera de ella; nunca N+1. 8 tests |
| `CuotaEdicionHorarioTest` (**nuevo**, dominio puro) | Semana de acomodo, inicio de semana de programa (incluido día 0), restantes nunca negativos, literales del contrato. 5 tests |
| `PreferenciaHorarioServiceTest` (**+1**) | `elPrimerCambioDiferidoDeUnHabitoNuncaEditadoCreaLaFilaPadreConLoVigenteHoy` — la fila padre se crea con las horas del catálogo (08:00/10:00), no con las pedidas (07:00/09:00) |

Esta pasada suma **27 tests** (6 + 7 + 8 + 5 + 1). `./mvnw clean test` — **1697/1697 en verde**,
`BUILD SUCCESS` (27:16 min, 2026-08-31), `ArchitectureTest` y `ModuleDocumentationTest` incluidos.

### 20.7 Lo que quedó afuera, explícito

- **La promoción no filtra por zona horaria del participante** (§20.1): compara `fecha_efectiva` contra la
  fecha UTC del reloj, no contra "hoy" en la zona de cada aprendiz. Corregirlo bien implica agrupar por
  zona o mover la comparación a la consulta, y el desfase real (±20 min en Lima, en plena madrugada) no lo
  justifica todavía. Queda anotado, no escondido.
- **`GenerarTracksDelDiaUseCase` sigue sin filtrar por elección semanal** (D-H3) — sin relación con esta
  pasada, sigue abierto.
- **El GET no devuelve `originalTitle` ni aplica el renombre** (§12.3): expone `Habito.titulo` tal cual,
  igual que la proyección del hueco #10. Mismo pendiente de siempre, no uno nuevo.

---

## 21. Identidad por el puerto `IdGenerator` — `habits` migrado (D-59) — 2026-08-31

`domain/` debe ser puro y determinista (CLAUDE.MD §5.4.7: "sin I/O, sin reloj del sistema, sin
aleatoriedad"). El reloj ya estaba resuelto con el puerto `Clock`; la identidad no. `habits` era el
módulo más grande de la migración: **9 value objects de identidad** sorteaban su propio UUID.

**Qué cambió, mismo patrón que el piloto de `calendar` (commit `bb01bc1`):**

- Los 9 VOs — `HabitoId`, `HorarioHabitoId`, `GuiaHabitoId`, `AdjuntoGuiaId`, `RegistroHabitoId`,
  `RachaSinCelularId`, `RegistroRadarId`, `EntradaDiarioId`, `RegistroEspirituId` — **pierden
  `newId()`**; `of(UUID)` y su validación no se tocan.
- Las factorías de los agregados reciben el id como **primer parámetro**, con
  `Objects.requireNonNull(id, "id es obligatorio")`: `Habito.crearDeSistema` (las dos sobrecargas),
  `Habito.crearPersonal`, `HorarioHabito.crear`, `GuiaHabito.crear`, `AdjuntoGuia.deEnlace`/`deArchivo`,
  `RegistroHabito.generar`, `RachaSinCelular.iniciar`, `RegistroRadar.registrar`,
  `EntradaDiario.escribir`, `RegistroEspiritu.desbloquear`.
- Ocho casos de uso inyectan el puerto: `HabitoAdminService`, `HorarioHabitoAdminService`,
  `GuiaHabitoAdminService`, `RegistroService`, `RachaService`, `RadarService`,
  `BitacoraNocturnaService`, `EspirituService`. **El dominio no importa `IdGenerator`**: lo inyecta el
  caso de uso, nunca la entidad.
- **Los upserts no se tocaron**: `BitacoraNocturnaService.escribir` y `GuiaHabitoAdminService.upsert`
  /`guiaParaAdjunto` piden identidad nueva solo dentro del `orElseGet`, es decir solo en el camino de
  alta — la entrada o la guía que ya existe conserva su id.

**Beneficio concreto, no teórico:** en `GuiaHabitoAdminServiceTest` el mock
`loadHabitoPort.byId(habitoId)` devolvía un `Habito` con un id **distinto** al consultado, porque la
factoría lo sorteaba. Ahora devuelve uno con ese mismo id, como haría el adaptador de persistencia real.

**Queda dicho, no arreglado (§5.4.8, techo de 4 parámetros):** las factorías de este módulo ya estaban
por encima del techo antes del cambio y ahora suman uno más — `AdjuntoGuia.deArchivo` 10→11,
`Habito.crearPersonal` 7→8, `HorarioHabito.crear` 7→8, `RegistroHabito.generar` 7→8,
`AdjuntoGuia.deEnlace` 6→7, `Habito.crearDeSistema(String,…)` 5→6, `EntradaDiario.escribir` 5→6,
`RegistroEspiritu.desbloquear` 5→6, `RegistroRadar.registrar` 7→8, `RachaSinCelular.iniciar` 4→5 y
`Habito.crearDeSistema(…, DetallesHabito, …)` 4→5 (estas dos últimas cruzan el techo **con** este
cambio). Convertirlas a un `record` de comando es trabajo aparte, con su propia decisión.

**Pendiente que no es de este cambio:** `ArchitectureTest.MODULOS_SIN_MIGRAR_A_IDGENERATOR` todavía
lista `com.renaser.os.habits..`; sacarlo de esa lista corresponde a quien cierre la migración de los
módulos restantes (el archivo no se toca por módulo, para no pisar el trabajo en paralelo).


## 22. Horarios por fecha (D-121, E-156) — 2026-09-07

`PATCH /api/v1/habit-preferences/{habitId}` admite `date: "yyyy-MM-dd"`, junto con las horas y los
campos de recordatorio existentes. Con fecha guarda una excepción en `horarios_habito_por_fecha`
(V37), identificada por participante, hábito y fecha. Repetir el PATCH del mismo día reemplaza
solo esa fila. No modifica `preferencias_horario` ni `cambios_horario_pendientes`.

Solo acepta fechas posteriores a hoy en la zona del participante, hábitos activos y hábitos
personales del propio usuario. Mantiene el cupo de hábitos distintos por semana de programa,
contando también las fechas reservadas. La respuesta conserva `deferred: true` y devuelve la
fecha solicitada en `deferredEffectiveDate`: el horario está guardado para ese día futuro.

`GET /api/v1/habit-preferences?date=yyyy-MM-dd` devuelve las horas resueltas para esa fecha y la
repite en `date`. Sin parámetro consulta hoy. Precedencia: excepción de esa fecha, cambio general
cuya fecha efectiva ya llegó, preferencia general y, como respaldo por campo, horario de catálogo.
El día de programa y el tipo de día se calculan para la fecha consultada.

Tracks, avisos, generación con corte horario, completación y Santuario leen la preferencia usando
la fecha de ejecución. La excepción no se promueve al horario general durante la madrugada.
Los cambios generales antiguos siguen funcionando; no se intenta adivinar qué fechas pretendía
editar el usuario antes de esta corrección.

En Plan la selección semanal determina la fecha enviada en GET/PATCH. El selector conserva la
fecha capturada al abrirse y las respuestas tardías de otro día se descartan. Un error de lectura
no muestra horarios del día anterior. Si el backend no devuelve la fecha solicitada, no habilita
la edición, para evitar que un backend antiguo ignore `date` y guarde un cambio general.
Desplegar el backend con V37 antes del frontend.

Pruebas nuevas: `HorarioPorFechaTest`, `HorarioPorFechaPersistenceAdapterTest`,
`HabitPreferenceControllerTest` y regresiones de los servicios. En el frontend:
`npm run test:habits` y `npx tsc --noEmit`.

## 23. La Audioterapia y la clave del catálogo, hacia el acompañante (D-171) — 2026-09-26

Dos cosas nuevas en `habits.api`, las dos para el acompañante de `rag`
(`docs/MODULO_RAG.md` D-171). Ninguna cambia un endpoint ni la respuesta al móvil.

**`AudioterapiaDelAprendizPort`** (lo implementa `AudioterapiaDelAprendizService`):

- `deHoyDe(participante)`: el audio de la semana (`ConsultarAudioterapiaSemanalUseCase`: semana,
  título, día del próximo cambio; `null` si todavía no hay) y el registro de **hoy** de
  `AUDIO_THERAPY_WEEKLY` con su estado, sacado de la proyección del día (hoy en la zona de la persona).
- `entregarRespuestas(actor, registroId, texto)`: hace **lo mismo que la app** — sube `texto` como
  evidencia de `TEXTO` (`SubirEvidenciaRegistroUseCase`) y completa el registro
  (`CompletarRegistroUseCase`, todas sus guardas). **No** pasa por `/spirit-audio/submit`, que completa
  la Pastilla Renacer. Antes de subir nada exige que haya audio esta semana, que `registroId` sea el de
  hoy (si pasó la medianoche de la persona, `NoSuchElementException`) y que siga PENDIENTE o EN_CURSO
  (si no, `IllegalStateException`).
- **Sin `@Transactional` propio, a propósito:** la lectura sin cerrojo del registro de hoy y el
  `completar` con cerrojo quedarían en el mismo contexto de persistencia, y Hibernate no rehidrata una
  entidad ya gestionada (el bug que documenta `ClaseDiariaHabitoService`). El precio es el de la app:
  si `completar` falla después de subir, la evidencia queda subida; por eso se valida antes.
- Es un puerto cerrado a la Audioterapia por el mismo motivo que `CompletarClaseDiariaHabitoUseCase`:
  un «completar con texto cualquier hábito» sería un atajo para cerrar hábitos que piden foto.
- La clave `AUDIO_THERAPY_WEEKLY` vive ahora en el puerto; `AudioterapiaService` la reusa.

**`claveSistema` en la proyección del día.** `TrackDelDiaConCatalogo` y `HabitoEnJuegoResumen` llevan
la clave del hábito de catálogo (`null` en los personales). El acompañante la usa para no ofrecer la
cámara a la Clase diaria (`DAILY_CLASS`, que pide evidencia pero se cierra con su resumen) y para ubicar
la Audioterapia; nunca por título, que la persona puede renombrar (D-133). **No viaja al móvil:**
`RegistroHabitoConCatalogoResponse` no la mapea (la app ya la tiene en `MiHabitoResponse.systemKey`).

> **Corregido 2026-09-26.** El javadoc de `TrackDelDiaConCatalogo` decía «NO trae `claveSistema`, a
> propósito», con el argumento de la app. Ese argumento sigue valiendo para la respuesta HTTP, que no
> cambió; el registro interno sí la lleva.

Pruebas: `AudioterapiaDelAprendizServiceTest` (evidencia antes que completar, otro día, ya completada,
sin audio) y `TracksDelDiaProyeccionServiceTest.laProyeccionLlevaLaClaveDelCatalogo`.

> **Agregado 2026-10-29 (E-652).** «Todas sus guardas» incluye ahora `PoliticaAudioterapia`: el registro tiene que
> tener ya el texto de las dos respuestas. `entregarRespuestas` lo sube justo antes, así que sigue completando con el
> gesto genérico; lo que cambió es que ninguna otra persona (ni el ✓ del APK viejo) puede cerrar la Audioterapia sin
> ese texto. Ver §28.

---

## 24. `GET /habit-tracks/today` más barato (V-5, D-180) — 2026-09-26

Pedido del spec `docs/specs/RETROALIMENTACION_2026-09-26.md` §1 (Training tarda ~3 s). El servidor
estaba ocioso; lo que sobraba eran viajes a la base.

**Antes, camino normal (el día ya tiene registros):** ~10 consultas, cada una en su propia
transacción implícita (pedir conexión, `BEGIN`, consulta, `COMMIT`, devolverla), y el progreso del
participante leído **tres** veces: para saber qué día es hoy en su zona, dentro de `requireSelf` y para
la ventana de entrega.

**Ahora:** una transacción `readOnly` (`TransactionTemplate` en `TracksDelDiaProyeccionService`) con
ocho consultas y el progreso una sola vez. `ConsultarTracksDelDiaUseCase` suma `consultarHoy` y
`consultarEnSuZona`, que devuelven `RegistrosDelDia(registros, fecha, zona)`: la zona sale de la misma
lectura que autoriza, y la proyección ya no tiene puerto de progreso propio. "Hoy" se sigue resolviendo
en la zona del participante (E-91, E-105), ahora dentro de `RegistroService.consultarHoy`.

**La red de seguridad (día sin registros) no cambió de comportamiento:** sigue llamando a
`generarDisponiblesAhora` solo para el propio aprendiz y relee. *(Desde D-259, 2026-10-06, `generarDisponiblesAhora`
arma el día **completo**; solo el primer día del programa sigue sin los hábitos de hora ya cerrada.)* Cambian dos cosas:

- La generación corre en **su** transacción de escritura, **fuera** de la de lectura. Anidarla con
  `REQUIRES_NEW` habría pedido una segunda conexión teniendo ya una; con el pool lleno eso se traba.
- `RegistroService.generarInterno` (el mismo que usa el barrido nocturno) lee lo que ya existe ese día y
  los horarios de todo el catálogo en **dos consultas de lote** (`porParticipanteYFecha`, `porHabitos`)
  en vez de `porParticipanteHabitoYFecha` + `porHabito` por cada hábito. Con ~25 hábitos eran ~50
  consultas, y un día que no tenía nada que generar las repetía en **cada** GET. La decisión hábito por
  hábito (pausa, día de desbloqueo, apagado, ya existe, horario que aplica, hora de corte) es la misma;
  el `INSERT ... ON CONFLICT DO NOTHING` (E-230) sigue cuidando los pedidos simultáneos. El progreso
  entra por parámetro y ya no se relee.

Pruebas: `TracksDeHoyConsultasTest` conecta la proyección con el `RegistroService` real (solo los
puertos de salida son mocks) con el reloj a las 01:50 UTC (20:50 del día anterior en Lima, regla 02) y
verifica: progreso leído una vez, ninguna escritura en el camino normal, una sola transacción de solo
lectura, la generación fuera de la lectura, y que la generación a demanda y la nocturna decidan igual
que antes con las dos consultas de lote. Contra el código anterior fallan las cuatro primeras
aserciones de conteo y la de lote. Los tests viejos de la proyección se adaptaron al contrato nuevo sin
cambiar lo que verifican; el de E-105 del lado de la proyección ahora verifica que delega en
`consultarHoy`.

**Qué no se hizo:** caché del catálogo de hábitos (ver D-180: `Habito` es mutable y se compartiría entre
hilos) y la carga repetida del usuario en el interceptor de permisos + el servicio (2–3 lecturas por
pedido): queda anotada, no se tocó.


## 25. KILÓMETROS DIARIOS: el número del día y el total acumulado (D-226) — 2026-09-29

Pedido del dueño: hábito «Kilómetros diarios» para todos, **opcional** (si lo completa suma al promedio, si no,
no resta), que se registra como los rituales —cámara y después la pantalla partida— pero pidiendo
**«¿Cuántos km recorriste hoy?»** y mostrando el total recorrido; se cumple con cualquier km > 0. Con los km
acumulados desde el Día 1 hay un ranking nuevo en `points` (ver `MODULO_POINTS.md` §10).

**Sin tablas nuevas.** El hábito ya existía apagado desde V9 (`ea87fdec…`). `V84` le pone
`clave_sistema = 'DAILY_KM'`, lo prende (`activo`, global) y agrega a `registros_habito` dos columnas genéricas:
`valor_medido numeric(7,2)` y `origen_medicion` (texto con CHECK, hoy solo `MANUAL`), con CHECKs de fila (no
negativo, los dos o ninguno, solo en COMPLETADO). **La unidad no se guarda en `habitos`**: la declara la política
del hábito (`PoliticaHabito.unidadDeMedicion()`), el mismo lugar donde viven las demás reglas propias; una columna
de unidad en el catálogo sería la misma regla en dos lugares (lección de V22). Por lo mismo no se agregó
`meta_diaria`: el dueño definió «cualquier km > 0» y nadie la leería.
> **Corregido 2026-11-02 (spec 037, D-310).** Esa última frase ya no es cierta: con la lectura automática de los pasos el
> «cualquier km > 0» se cumpliría solo por existir, así que `V161` agrega `habitos.meta_medicion` (NULL = 5 km). **La captura con
> número a mano no cambia**: sigue valiendo cualquier km > 0 hasta 100. Ver la sección 30.

**Piezas:**

| Pieza | Qué hace |
|---|---|
| `domain/model/medicion/MedicionDiaria` | Valor + origen. Redondea a 2 decimales (HALF_UP) y rechaza lo que la columna no guarda (negativo, > 99 999,99). |
| `domain/model/medicion/UnidadMedicion`, `OrigenMedicion` | `KILOMETROS`; `MANUAL`. |
| `PoliticaHabito.unidadDeMedicion()` (default vacío) y `ContextoCompletar.medicion()` | El contrato de las políticas aprende que un hábito puede medir, y el contexto trae lo que escribió la persona. |
| `application/politica/PoliticaKilometros` | `DAILY_KM`: sin km, 0 o > 100 km → 400 con el motivo. El tope de 100 km/día lo **confirmó el dueño** (29/09). |
| `RegistroService.completar` | Un número en un hábito sin unidad → 400; si no, lo guarda con el registro al completar (mismos puntos, ventana y evento). |
| `CompletarRegistroRequest.valorMedido` → `CompletarRegistroCommand.medicion` | Aditivo. |
| `MedicionesDelDia` + `TracksDelDiaProyeccionService` | `GET /habit-tracks/today` trae `medicion {unidad, valorDelDia, total}` en el track de km (una consulta, solo si el día tiene un hábito medible). |
| `SumarMedicionesPort` / `SumarMedicionesJdbcAdapter` | Suma en lote por participante hasta una fecha (JdbcClient, tablas propias). |
| `KilometrosAcumuladosService` | Implementa `points.api.MedicionAcumuladaFinder` (DIP, como `PorcentajeHabitosService`). |
| `RegistrarMedicionDiariaUseCase` / `MedicionDiariaService` | Puerta de la **fase 2** por (participante, clave, fecha): delega en `CompletarRegistroUseCase`. Hoy sin llamador HTTP. |

```mermaid
flowchart LR
    subgraph App
        A[Registro con foto<br/>¿Cuántos km recorriste hoy?]
    end
    subgraph habits
        B[HabitTrackController<br/>POST /habit-tracks/id/complete<br/>valorMedido]
        C[RegistroService.completar]
        D[PoliticaKilometros<br/>DAILY_KM: > 0 y ≤ 100]
        E[(registros_habito<br/>valor_medido · origen_medicion)]
        F[KilometrosAcumuladosService]
        G[MedicionesDelDia<br/>GET /habit-tracks/today → medicion.total]
        H[RegistrarMedicionDiariaUseCase<br/>fase 2: Health Connect / HealthKit]
    end
    subgraph points
        I[points.api.MedicionAcumuladaFinder]
        J[RankingService.generar KILOMETROS]
        K[(ranking_aprendices<br/>tipo KILOMETROS)]
        L[GET /api/v1/ranking → kilometros]
        M[SnapshotRankingScheduler 05:05 UTC]
    end
    A -->|captura: upload-url → PUT S3 → evidence| B
    A --> B --> C --> D
    C -->|save| E
    H --> C
    G --> E
    M --> J --> I
    F -. implementa .-> I
    F --> E
    J --> K --> L --> A
```

**Cómo entra la fase 2 (pasos o lectura automática).** Health Connect (Android) y HealthKit (iOS) no tienen API de
servidor: los lee el teléfono. La app mandaría el dato a un endpoint nuevo de este módulo que llama a
`RegistrarMedicionDiariaUseCase` con un `OrigenMedicion` nuevo (p. ej. `HEALTH_CONNECT`, agregado también al CHECK
de V84 en una migración). Para pasos haría falta además una `UnidadMedicion.PASOS`, un hábito con su clave y su
política (tope propio). La lectura automática de la captura (IA/OCR) sería un puerto de salida detrás del cual el
número se propone y la persona lo confirma; **fuera de C-1**: nunca dentro de la transacción de `completar`.
Pendiente de decidir en la fase 2: actualizar el número de un registro ya completado (hoy la medición se escribe
solo al completar).

**Confirmado por el dueño (29/09):** tope de 100 km/día; sale prendido para todos al desplegar (V84); y el
hábito paga el **puntaje completo en cualquier momento del día local, hasta las 23:59**. Esto último lo hace `V86`
con datos: su fila de `horarios_habito` pasa de 07:00 sin límite (V9) a **07:00 – 23:59**. Con el ancla a las 23:59
la entrega es A_TIEMPO todo el día, la extensión se recorta a 0 contra la medianoche y el minuto final cae en la
gracia sin descuento; el cobro, los «puntos en juego» de la agenda y el aviso «por vencer» leen la misma fila, así
que dicen lo mismo. 23:59 pasa por encima del tope de `VentanaDelDia` (23:50, D-122) a propósito: con 23:50 el
registro de las 23:59 pagaría 6. Si un admin edita este horario desde el panel, el dominio lo vuelve a acotar a
23:50; y una preferencia del aprendiz con hora límite propia le gana al catálogo, como en todo hábito. El resto de
los hábitos no cambia. Prueba: `KilometrosPuntosTodoElDiaIT` (22:30 y 23:59 de Lima con el reloj en el día
siguiente en UTC → 10 puntos).

> **Corregido 2026-09-29.** Este párrafo decía: «**Supuestos (a confirmar con el dueño):** tope de 100 km/día; el
> horario del hábito sigue siendo el de V9 (disparo 07:00, sin límite): quien lo registra de noche lo cumple pero
> cobra 0 puntos por tarde, como cualquier hábito — se ajusta desde el panel de horarios». El dueño confirmó el tope
> y pidió lo contrario para el horario.

El agente (`marcar_habito_completado`) no puede cerrarlo porque no tiene el número (recibe el 400 con el motivo). **Compatibilidad:** el APK publicado no tiene el campo de km: al
registrar este hábito recibe el 400 «…Si no ves dónde, actualiza la app.» Como es opcional, no afecta su
porcentaje. Si se prefiere no mostrarlo hasta el APK nuevo, se apaga desde el panel (`habitos.activo`).

Pruebas: `MedicionDiariaTest`, `PoliticaKilometrosTest`, `RegistroServiceKilometrosTest`, `MedicionDiariaServiceTest`,
`MedicionesDelDiaTest` y `KilometrosDiariosIT` (Tomcat real + Postgres: completar con km, sin km/negativo/0/250 →
400, número en otro hábito → 400, otro aprendiz → 403, agenda con el total, ranking desde el Día 1, opcional no resta,
el barrido genera el track opcional).

## 26. La racha de cada hábito (D-254) — 2026-10-05

**Qué pidió el dueño.** Que el «🔥 N días» de cada tarjeta de Training sea real (la app lo fijaba en 0). Reglas
suyas, literales: **1A** «solo cuentan los días en que al hábito le toca (días programados). Un día en que no le
toca no corta la racha.» **2A** «si el hábito está en pausa, la racha se congela: los días en pausa no cortan ni
suman, y sigue al reanudar.» Y como la racha general: hoy pendiente no corta; un día programado vencido sin
cumplir la corta.

**Por qué alcanza con `registros_habito`.** Que exista la fila de un hábito en una fecha ES que ese día le tocaba:
el barrido no la genera en días no programados (días de la semana apagados, horario por fecha, desbloqueo que no
llegó) ni en pausa, y pausar borra lo que quedaba pendiente (`RetirarObligacionesPausadasPort`). Por eso 1A y 2A no
necesitan reconstruir la programación de cada día pasado, y cambiar los días de un hábito hoy no reescribe su
racha de ayer.

| Pieza | Qué hace |
|---|---|
| `domain.model.registro.RachaDelHabito` | La regla, pura. De hoy hacia atrás: `COMPLETADO` suma; hoy, lo que todavía se puede completar ni suma ni corta; cualquier otro día programado no cumplido corta. Ignora fechas futuras y anteriores al inicio. Devuelve además si es `definitiva` (encontró el corte) |
| `domain.model.registro.DiaProgramado` | `(fecha, estado, opcional)` de una fila |
| `application.services.RachasDeHabitos` | Pagina hacia atrás de a 35 días, UNA consulta por página para todos los hábitos todavía abiertos; para en `fecha_inicio` (o 90 días si no se conoce) |
| `ConsultarDiasProgramadosPort` / `DiasProgramadosJdbcAdapter` | `JdbcClient`, cuatro columnas, `registros_dia_idx`. Sin migración |
| `TracksDelDiaProyeccionService` | Una línea más: `rachasDeHabitos.de(participante, dia)` y `.conRacha(...)` en cada vista |
| `RegistroHabitoConCatalogoResponse.rachaDias` | El campo nuevo, aditivo |

`fecha_inicio` viaja en `ProgresoParticipanteHabits` → `RegistrosDelDia.inicioDelPrograma`, de la misma lectura de
progreso que ya autorizaba el pedido (V-5): no suma consultas.

**Decisiones del dueño (2026-10-05, literales).** (1) «Un día opcional sin cumplir NO corta la racha (ciclos de
intoxicación 8–10/17–19/26–28, Día sin celular, Km…): no suma ni corta, igual que un día no programado.» Un opcional
cumplido suma. (2) «Mostrar la racha congelada de un hábito que hoy no tiene track (no le toca hoy o está en pausa)»:
va en `rachaDias` de cada hábito de `GET /api/v1/habits` (ver abajo).

**Supuestos (a confirmar con el dueño; se eligió lo más conservador).** S-1: ~~un día opcional (intoxicación,
opcional del catálogo) sin cumplir corta~~ — **corregido 2026-10-05**, lo decidió el dueño al revés: (1). S-2: hoy solo corta `FALLIDO`; `PENDIENTE`/`EN_CURSO`/`EXPIRADO` de hoy
todavía se pueden completar. S-3: un día ya terminado sin `COMPLETADO` corta aunque siga `PENDIENTE` (barrido no
pasado); si se completa tarde, la racha se recompone sola. S-4: nada antes de `fecha_inicio`; programa sin empezar
→ 0. S-5: un día sin fila por falla del barrido no corta. Todos están en el javadoc de `RachaDelHabito` y fijados
por una prueba cada uno.

**La racha congelada (decisión 2).** `GET /api/v1/habits` trae `rachaDias` en cada hábito
(`ConsultarMisHabitosUseCase.consultarConRachas` → `RachasDeHabitos.de(participante, hábitos, hoy, inicio)`): la
misma regla y la misma lectura por páginas, para todos los hábitos del catálogo y los personales a la vez. Training
arma las tarjetas sin track de ese listado, así que ahí la toma. No va en `GET /habit-unlocks`: ese listado solo tiene
fila de los hábitos elegidos o pausados, y un hábito que hoy no toca por día de la semana no aparece.
`consultar` (sin racha) sigue igual para `PlanDeHabitosService`, que no la usa.

> **Corregido 2026-10-05 (mismo día).** Este párrafo se llamaba «Lo que no cubre» y decía: «El campo va en el track:
> un hábito sin track de hoy (no le toca hoy, o en pausa) no trae racha y la app no la dibuja. Si se quiere ver
> congelada durante la pausa, el lugar natural es `GET /habit-unlocks` (pendiente de decidir).» El dueño lo decidió.

**Costo.** Medido en una copia de `renaser_ui0210`: la consulta de la página, 0,10 ms (`EXPLAIN ANALYZE`, 159
filas de 15 hábitos). Lo normal es una página por pedido; una racha más larga que 35 días (o una pausa así de
larga) pide otra, solo para ese hábito.

Pruebas: `RachaDelHabitoTest` (27 casos: 1A, 2A, hoy, días terminados, bordes, opcionales y el reloj a las 03:00
UTC), `RachasDeHabitosTest` (paginación), `TracksDeHoyConsultasTest` (a las 01:50 UTC usa el hoy de Lima; una sola
consulta para todos los hábitos) y `RachaDelHabitoIT` (Tomcat real + Postgres, reloj a las 03:00 UTC: la dueña ve
sus rachas, otro aprendiz no ve lo ajeno y su racha del mismo hábito es la suya, sin sesión no hay nada, y la
respuesta conserva todos los campos que lee el APK publicado).

## 27. El barrido de expiración, por el día local de cada participante (E-534) — 2026-10-05

**Qué estaba mal.** `ExpirarRegistrosScheduler` corría a las 05:00 UTC y vencía todo lo `PENDIENTE` con fecha
anterior a la fecha **UTC**: la medianoche de Lima y de nadie más (regla 02 §1). Al oeste vencía lo de HOY antes de
tiempo (el track salía «vencido» y sin plazo aunque todavía pagaba); al este, lo de ayer horas tarde.

**Qué hace ahora.** Cada registro vence cuando termina el día de SU participante, en su zona:

| Pieza | Qué hace |
|---|---|
| `domain.model.registro.CorteDeExpiracion` | La regla, pura: `hoyEnSuZona = ahora.atZone(zona).toLocalDate()`; vence un `PENDIENTE` de una fecha anterior. Es la misma frontera con la que `VentanaEntrega` recorta la extensión, así que el barrido queda coherente con `plazoEvidencia` |
| `application.services.ExpiracionDeRegistrosService` | El barrido (sale de `RegistroService`): páginas de 200 participantes por keyset, zonas de la página en una consulta, solo lee filas de quien tiene algo vencido, cada fila en su transacción (C-6), `try/catch` por participante y por fila |
| `ConsultarPendientesVencidosPort` / `PendientesVencidosJdbcAdapter` | Una consulta agrupada por página (`registros_estado_idx`): participante y su fecha pendiente más vieja |
| `ConsultarZonasDeParticipantesPort` / `ZonasDeParticipantesAdapter` | `users.api.ProgramasActivadosFinder.deVarios` (D-41); quien no activó su programa se lee solo |
| `ExpirarRegistrosScheduler` | Registros: **cada hora, minuto 0** (`renaser.scheduling.expirar-registros.cron`), lock `habits-expirar-registros`. Rachas sin celular: **05:00 UTC como siempre**, lock propio `habits-expirar-rachas-sin-celular` (vencen por instante, no por día local) |

**Para Lima no cambia nada:** su día termina a las 05:00 UTC, que es la corrida que vence; las otras 23 no escriben.
Lo prueba `ExpiracionPorZonaIT` hora por hora, con el mismo archivo contra el código de antes y el de ahora (las dos
de Lima pasan en ambos; las de Los Ángeles, Lagos, correr tarde y zona rota fallaban antes). Sin migración. En la
suite el cron horario está apagado (`"-"`) y el barrido se llama directo.

Pruebas: `CorteDeExpiracionTest`, `ExpiracionDeRegistrosServiceTest` (zonas, paginación, quien falla no frena),
`ExpirarRegistrosSchedulerTest` (crons y cerrojos), `ExpiracionPorZonaIT`.


## D-259 — Un hábito se registra durante su día, y solo los del día (2026-10-06)

Regla confirmada por el dueño: «La programación es por día. Un hábito se puede registrar durante su día aunque se le
haya pasado la hora: vencer la hora solo afecta los puntos (menos o ninguno). Solo los del día: un hábito de un día que
ya terminó no se registra.»

| Caso | Servidor |
|---|---|
| PENDIENTE antes de su hora | Se completa, 10 puntos (`A_TIEMPO`). Santuario: no se inicia antes de `hora_disparo` (sesión, a propósito). |
| PENDIENTE pasada la hora / el `plazoEvidencia`, mismo día local | Se completa y acepta evidencia: 10 en la extensión, 10→5 en la gracia, 0 después (`LATE_HABIT`). |
| Registro de un día que ya terminó en su zona (PENDIENTE sin barrer o EXPIRADO) | `POST /complete`, `upload-url` y `POST /evidence`: 409 «Este hábito era del {d de mes}; ese día ya cerró y no se puede registrar.» |
| Cerca de la medianoche | El día termina a la medianoche de **su** zona (Lima 05:00 UTC, Madrid 22:00/23:00 UTC, Tokio 15:00 UTC). |
| Día armado tarde (red de seguridad de `GET /today`, barrido horario después de las 02:00 locales) | Día **completo**; solo el primer día del programa (`fecha_inicio`) descarta lo de hora cerrada (decisión 2026-09-02). |

Dónde vive: `RegistroHabito.suDiaYaTermino(zona, ahora)` (misma frontera que `CorteDeExpiracion`), usada por
`RegistroService.completar` y `EvidenciaRegistroService` (`solicitarUrl`, `subir`). `EstadoRegistro.puedeCompletarse()`
ya no incluye `EXPIRADO`. **No** se aplica dentro de `RegistroHabito.completar`: la racha sin celular y el Santuario
completan su registro por su gesto propio cuando el ciclo cruza la medianoche. El oyente del post diario
(`PostDiarioComunidadHabitoService`) no intenta registrar un día ya cerrado (evita el 409 en cada reintento del outbox).
`RachaDelHabito` S-2 se escribe ahora como «hoy solo corta `FALLIDO`» (mismo resultado).

**Preguntas abiertas para el dueño (no se inventaron):**
1. **DORMIR después de la medianoche.** Quien se acuesta a las 00:30 ya no puede registrar el DORMIR del día anterior
   (antes se podía, con 0 puntos; `ExpiracionPorZonaIT.limaDespertarYDormirDeNoche` lo probaba). Con la regla «solo los
   del día» lo registraría como el DORMIR del día nuevo, y esa noche ya lo tendría hecho. ¿DORMIR (y DESPERTAR) se
   tratan como los demás, o su día se extiende hasta cierta hora de la madrugada?
2. **Primer día del programa.** Se mantuvo la decisión del 2026-09-02 (no generar lo de hora cerrada ese día). Con la
   regla nueva, ¿también ese día debería traer todos los hábitos para registrarlos tarde?

## 11. Hábitos globales por rol (D-264, 2026-10-12)

Spec completa en [`specs/001-habitos-por-rol/`](../specs/001-habitos-por-rol/spec.md) (flujo spec-kit:
spec, clarificaciones del dueño, plan, research, modelo de datos, contrato, tareas).

- **Qué es:** cada hábito `SISTEMA` tiene una audiencia (roles). Vacía = para todos. Los `PERSONAL` no cambian.
- **Dónde se decide:** `application/services/CatalogoAplicable` — el ÚNICO lector de `LoadHabitoPort.catalogoActivo()`.
  Un servicio nuevo que necesite "los hábitos globales de una persona" lo usa a él, nunca el puerto
  (`CatalogoSoloPorElFiltroTest` lo frena).
- **Vigencia estricta:** `domain/model/audiencia/VigenciaPorDia` — algo guardado en el instante T rige para el día local
  D si T cae en un día local anterior a D en la zona de la persona. Vale para la audiencia (`HistorialDeAudiencia`) y
  para el rol (`HistorialDeRol`). Primera versión = rige desde la creación; primer cambio de un hábito sin versiones =
  versión base «para todos» en epoch + la nueva (`AudienciasDelCatalogo.guardarSiCambio`).
- **Tablas (V96):** `audiencias_habito` y `historial_rol_participante`, append-only.
- **Rol de la persona:** `RolDeUsuarioCambiadoHabitsListener` anota cada cambio; sin historia rige el rol actual.
- **Admin:** `HabitoAdminService` + `AudienciasDelCatalogo`; contrato en `specs/001-habitos-por-rol/contracts/admin-habits.md`.
- **Límite conocido:** un rol nuevo exige una constante más en el espejo `RolParticipante` (y su `nombreVisible()` en
  `UserRole`); nada más del módulo.

## 12. Lo que `habits` entrega a los huecos de horario (spec 015, D-289, 2026-10-29)

Los huecos de horario de una persona los calcula `mentoring` (ver D-289 en `docs/MODULOS_A_AVANZAR.md` §8); `habits` solo le
da dos cosas, las dos aditivas y de solo lectura:

- **`HorarioDelDiaFinder.HorarioResuelto` suma `todaviaNoLeToca` y `claveSistema`** (el constructor anterior sigue, con
  `false` y `null`). `todaviaNoLeToca` es `DesbloqueoHabito.todaviaNoLeToca` con el **día de programa de la fecha
  consultada** (no el de hoy): para un día por venir dice cuándo llegará. La consulta de «ya corrió» (D-196,
  `diaProgramaMasAltoGeneradoPorHabito`) se hace solo si algún desbloqueo está por encima de ese día, y es una para todos.
  `claveSistema` (`WAKE_UP`, `SLEEP`) reconoce a Despertar y Dormir por lo que son y no por su título, que se renombra.
- **`RegistrosDeHabitoFinder.deParticipanteEntre(persona, desde, hasta)`**: los registros de UNA persona con estado,
  si eran opcionales y el instante en que se cumplieron (`registros_habito.completado_en`). Una consulta sobre
  `registros_dia_idx` (`RegistrosDelRangoJdbcAdapter`). Es otro contrato que `ObligacionesHistoricasFinder`: aquel
  arma las obligaciones de un grupo para el mentor, sin hábito ni instante.

**Lo que se verificó en el código y la spec afirmaba otra cosa:** el generador diario (`RegistroService.generarInterno`)
NO usa `dias_semanales_habito` (el día elegido de un hábito semanal), solo pausa, apagados y `todaviaNoLeToca`; y ningún
hábito del catálogo semilla tiene `eleccion_dia_semanal = true`. Los huecos siguen al generador: no filtran por el día
elegido. Si algún día un hábito semanal empieza a generarse solo ese día, `RegistroService` debe decidirlo primero y
los huecos lo heredan por los registros.

---

## 28. La Pastilla Renacer y la Audioterapia solo se cierran con sus respuestas (E-652, issue #33) — 2026-10-29

Regla del dueño: «sí o sí deben mandar los mensajes de los audios y audioterapias». Hasta hoy el servidor cerraba y
pagaba los dos hábitos por `POST /habit-tracks/{id}/complete` sin audio ni respuestas (eran `JOURNALING` opcionales y
sin política); solo la pantalla pedía las respuestas. Ahora lo exige el servidor, aunque lo pida un APK viejo.

| Hábito (`clave_sistema`) | Por el gesto genérico (`/complete`, SER `marcar_habito_completado`) | Su camino válido |
|---|---|---|
| `PASTILLA_RENACER` | **Rechazado siempre** (`PoliticaPastillaRenacer`) | `POST /spirit-audio/submit` → `EspirituService.entregar` → `PastillaRenacerHabitoService.completarDeHoy`, que completa con `GestoCompletar.PROPIO_DEL_HABITO` (la política no se le consulta) |
| `AUDIO_THERAPY_WEEKLY` | **Solo si el registro ya tiene el texto de las respuestas** (`PoliticaAudioterapia`) | Subir la evidencia de TEXTO (`POST /habit-tracks/{id}/evidence`, las dos preguntas con sus respuestas) y después `POST /habit-tracks/{id}/complete`; SER hace lo mismo en `AudioterapiaDelAprendizService` |

- **Qué cuenta como «tiene el texto».** Una evidencia de tipo `TEXTO` del registro con al menos
  `PoliticaAudioterapia.LARGO_MINIMO_DEL_TEXTO` = 30 caracteres sin los espacios de los bordes (2 respuestas × los 15 que
  exige la app, `RESPUESTA_MIN_LENGTH`), en cualquier estado de validación. Lo pregunta `RegistroService` con
  `evidence.api.RegistrosConTextoFinder.conTextoDeAlMenos(ids, largo)` (una consulta que mide el largo en la base, sobre
  `evidencias_registro_idx`) y llega a la política por `ContextoCompletar.tieneLasRespuestasDelAudio()`, perezoso y
  memoizado como el hecho del Muro: los demás hábitos no pagan la consulta.
- **El servidor no separa las respuestas.** El texto lleva las preguntas en medio y la app puede cambiarlas, así que
  acoplar el servidor a su redacción rompería la Audioterapia el día que cambien. Se comprueba el total.
- **El rechazo** es el de cualquier política: `DecisionPolitica.noProcede` → `IllegalArgumentException` → 400 con
  «Para la Pastilla Renacer, escucha el audio y responde las dos preguntas.» o «Para la Audioterapia semanal, escucha
  el audio y responde las dos preguntas.». La app ya muestra el mensaje del servidor.
- **No cambia** ningún otro hábito, el cálculo de puntos, el cerrojo de la Pastilla ni `/spirit-audio/submit` (que sigue
  validando solo que el texto no esté vacío).

  > **Agregado 2026-11-11 (D-341, issue #186).** `/spirit-audio/submit` también acepta las tres cabeceras de lo hecho sin red (`X-Id-Cliente`, `X-Hecho-En`, `X-Origen-De-La-Hora`): con ellas va por `PastillaSinRedService`
  > y la entrega y el hábito se registran con la hora real (`PastillaRenacerHabitoService.completarSinRed`, con el mismo gesto propio); sin ellas, igual que arriba. Contrato en `docs/api/CONTRATO_DIA_A_DIA.md`.
- **App.** El Training nuevo (spec 014) ya no ofrece el ✓ en estos dos hábitos; el APK publicado sí, y desde este cambio
  recibe el rechazo en vez de cerrar el hábito. No hace falta APK nuevo.
- Pruebas: `RegistroServiceTest` (los cinco caminos), `PoliticaPastillaRenacerTest`, `PoliticaAudioterapiaTest`,
  `PastillaRenacerHabitoServiceTest`, y con base real `EvidenciaPersistenceAdapterTest` y
  `PastillaYAudioterapiaConRespuestasIT`.
## «Cierra tu día»: la marca del día en `entradas_diario` (spec 017, D-290, 2026-10-29)

`EVALUACION_DIA` (en el enum de `entradas_diario` desde `V1`, sin caso de uso hasta ahora) es la marca de que la persona cerró su día:
una fila por persona y fecha (`UNIQUE`), con la nota del día en `contenido_texto` y la hora del primer cierre en `creado_en`.

- **Puerto público**: `habits.api.EvaluacionDelDiaPort` (`dejarCerrado`, `marcasEntre`), implementado por `EvaluacionDelDiaService`. No
  valida el día: lo resuelve `rocks.CierreDelDiaService` (que es quien orquesta el cierre) en la zona de la persona.
- **No entra al Espejo Sombra**: `EntradaDiarioFinder.entradasEntre` excluye el tipo `EVALUACION_DIA` (lo que alguien le cuenta a su
  acompañamiento no es material para el análisis de una IA); el dato se lee por el puerto de arriba.
- `LoadEntradaDiarioPort.entreFechasDeTipo` es la lectura por tipo y rango.



## 29. Hábitos y categorías por formación (spec 023, D-300, 2026-10-31)

- **Pertenencia.** `categorias_habito.formacion` y `habitos.formacion` (solo el catálogo; un hábito propio no tiene formación y sigue a su dueño). Una llave compuesta
  `(formacion, categoria_clave)` obliga a que un hábito esté en una categoría de SU formación. Título y `clave_sistema` son únicos **por formación**.
- **Qué hábitos le tocan a una persona** = `CatalogoAplicable` (spec 001): audiencia por rol **y** formación del programa de la persona (`ProgresoParticipanteHabits.formacion`).
  Un hábito de otra formación sale en `globalesQueNoLeTocan`.
- **Flujos propios.** `LoadHabitoPort.porClaveSistema(clave, formacion)`: una formación sin ese hábito no tiene el flujo (`Optional.empty`).
- **Otra formación = 404.** `Habito.exigirQueSeaVisibleEn(formacion)` en elegir, pausar, quitar, preferencias, día semanal y renombre.
- **Categorías** (`CategoriaHabito`, `CategoriasDeHabitoAdminService`): nombre 2–40 único en la formación; ícono de una lista cerrada que la app ya dibuja; una con hábitos
  activos no se desactiva ni se elimina; con hábitos de cualquier estado no se elimina. Cada cambio queda en `auditoria_catalogo_habitos`.
- **Copiar** (`CopiarHabitoService`): hábito + horarios + guía (textos) + audiencia; no copia adjuntos de S3. La copia conserva la `clave_sistema`.
- **API abierta de categorías:** `CodigoDeCategoria` (`CUERPO↔BODY`, …; el resto, la clave).
- **Topes de día:** desbloqueo y huecos leen la duración de la persona; Audioterapia y Pastilla usan `ProgresoParticipanteHabits.diaEnEscalaBase()`.

## 30. Los pasos del teléfono llenan «Kilómetros diarios» (spec 037, D-310) — 2026-11-02

Pedido del dueño: «cómo hacemos que el celular cuente los pasos, tipo Pokémon GO». La app lee de **Health Connect** (Android 14 o más;
el dueño descartó la Recording API y Android menor a 14, que se quedan con la captura) el agregado del día de pasos y distancia, sin contar
lo escrito a mano ni los orígenes de método desconocido, y con la meta alcanzada ofrece «Registrar». Este módulo recibe la lectura y cierra el
hábito; **no cuenta nada** ni toca el teléfono.

- **Sin tablas.** `V161` (a) admite `HEALTH_CONNECT` en `registros_habito.origen_medicion`, (b) suma `pasos_medidos`, `fuente_medicion`,
  `dispositivo_medicion` (TELEFONO | RELOJ | OTRO), `medicion_leida_en` y `medicion_por_revisar`, y (c) `habitos.meta_medicion`. Origen, fuente,
  dispositivo y hora de lectura van juntos (CHECK). Dominio: `MedicionDiaria(valor, origen, lectura)` y `LecturaAutomatica`.
- **`POST /habit-tracks/{id}/auto-measurement`** (`MedicionAutomaticaController`, solo el dueño): `MedicionAutomaticaService` lee el registro con
  cerrojo, comprueba el hábito (`DAILY_KM`), la idempotencia, que la lectura sea de ese día en la zona de la persona y no del futuro, y la política
  (`PoliticaKilometros.validarMedicionAutomatica`: meta, 60 km, 150 000 pasos); marca «por revisar» lo dudoso y completa por `RegistroService`
  con el gesto `PROPIO_DEL_HABITO` (puntos, ventana, evento y D-259 intactos). Contrato en `specs/037-pasos-y-km/contracts/api.md`.
- **Meta:** `MetaDeMedicionPort` (JDBC, `habitos.meta_medicion`; el agregado `Habito` no la conoce a propósito) y
  `GET/PUT /admin/habits/{id}/measurement-goal`. La agenda de hoy suma a `medicion`: `meta`, `origenDelDia` y `fuenteDelDia`.
- **Lectura del acompañamiento y del ranking:** `habits.api.MedicionDeLaObligacion` → `ObligacionDelDia.medicion`;
  `MedicionAcumuladaFinder.conKilometrosAutomaticos` → `kilometrosAutomaticos` en `GET /ranking`.
- **Por qué `PROPIO_DEL_HABITO` no es un bypass:** el DTO del endpoint genérico no puede producirlo y este camino trae su propia validación; el
  gesto genérico (que exige foto y número escrito) sigue cerrando la captura.

## 31. Un dibujo, una clave: los íconos de «Nuevo hábito» (D-372) — 2026-12-21

El rediseño de Entrenar cambió la galería de «Nuevo hábito» a 23 dibujos. Lo elegido se guarda en `habitos.icono_clave` (FK a `iconos_habito`), y
cinco dibujos no tenían clave: la app guardaba la más parecida y el hábito se veía después con otro dibujo.

- **`V203`** suma `WAKE_UP` (Despertar), `DEEP_REST` (Descanso profundo), `AUDIO_THERAPY` (Audioterapia), `RITUAL_SUNDAY` (Ritual de domingo) e
  `HYDRATION` (Hidratación). Con las 20 de `V1`, el catálogo queda en 25 claves; la galería usa 23 (`SCREEN_LIMIT` y `LEARNING` quedan para hábitos ya
  creados).
- **Sin cambios de contrato ni de Java:** `POST` de un hábito propio ya recibía `iconoClave` y lo valida la FK.
- **`WAKE_UP` no choca con la `clave_sistema` de Despertar (`V26`)**: son columnas distintas. Un hábito propio con ese ícono no gana la regla de
  Despertar, que se elige por `clave_sistema`.
- **Una clave que la app no conoce** pinta el ícono de la dimensión, así que una versión anterior de la app no se rompe.
- **Prueba:** `IconosDelHabitoNuevoIT` crea un hábito con cada clave nueva contra Postgres y comprueba que las 23 de la galería estén activas.

## 32. El aviso del hábito entero, sin la hora (D-373) — 2026-12-21

En el rediseño de Entrenar cada hábito de la lista tiene un interruptor de alarma. Con el `PATCH` de siempre, la cuarta alarma de la semana respondía «ya reacomodaste
3 hábitos» y prender una deshacía el cambio de hora que esperaba a mañana.

- **`PUT /habit-preferences/{habitId}/reminder`** → `EditarPreferenciaHorarioUseCase.fijarRecordatorio`. Contrato en `specs/008-recordatorio-por-dia/contracts/habit-preferences-weekdays.md`.
- **Sin cupo ni historial**, y no toca la hora. Sin preferencia previa nace una fila **sin hora** (como `fijarCombinacion`): la hora sigue siendo la del catálogo.
- **`allWeekdays`** suelta los avisos propios de la semana (`SavePreferenciaHorarioPort.soltarRecordatoriosDeLaSemana`): conserva la hora, el apagado y la alarma de cada día y borra la fila que se queda sin nada
  propio. Una lectura y, solo si había alguno, las escrituras. No toca las fechas de «solo esta semana» (spec 028): esas las eligió la persona para esa fecha.
- **El cambio de hora pendiente (D-91)** se queda sin su aviso (`recordatorio_activo = NULL`, que en la promoción ya significa «no lo toques»). Un cambio de hora que se programe **después** vuelve a llevar el aviso del momento.
- **Sin red (spec 048):** `PreferenciasSinRedUseCase.fijarAviso`, con la misma fila y la misma regla de choques que la alarma general.

