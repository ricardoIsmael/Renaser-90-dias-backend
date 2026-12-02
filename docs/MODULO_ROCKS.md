# Módulo `rocks` — Rocas Maestras/Semanales/Diarias, Modo Verdugo

**Fecha:** 2026-08-24
**Ola:** 2 (núcleo del producto) — depende de `users` (vía su propia query nativa, ver §2) y de `points` (síncrono, vía `points.api.AjustarPuntosPort`)
**Documentos hermanos:** `CLAUDE.MD` (cómo) · `docs/historial/PLAN_DE_MODULOS.md` §"4. `rocks`" (semilla) · `docs/MODULO_POINTS.md`, `docs/MODULO_PHASECONTRACTS.md`, `docs/MODULO_SUPPORT.md` (ejemplo vivo, patrones replicados acá)

---

## 0. Estado

🔄 **Construido, sin ejecutar `./mvnw clean test` todavía** (regla del encargo: este agente no corre Maven — lo corre el supervisor).

**2026-08-26 — Huecos #15/#16/#17** (encargo nuevo, agente en paralelo con `habits`/`evidence`/`users`):
- **Hueco #15 (dashboard agregado `GET /rocks`): construido.** Ver §9.
- **Hueco #16 (Diario Nocturno `journal/today`): NO construido — colisión real con `habits.EntradaDiario`.** Ver §10. No se tocó `habits`.
- **Hueco #17 (`esPrincipal`/`publishedToWall` al completar evidencia): CERRADO COMPLETO 2026-08-26 (noche).** `esPrincipal` ya estaba construido; `publishedToWall` se cerró desde el lado de `community` — ver `docs/MODULO_COMMUNITY.md` §8.2 (`community.api.PublicarEnMuroPort`, "Camino B" que §11.2 dejaba planteado). Único archivo de `rocks` reabierto: `RocaDiariaService.java` (+ el comando/DTO/controller de completar evidencia). Ver §11 actualizado.

---

## 1. Paso 0 — reglas extraídas del código viejo (D-33)

Repo Next.js clonado en `C:\Users\Usuario\Documents\Backend90dias\RenaserBack`. Archivos leídos completos, citas archivo:línea.

### 1.1 Dos features viejas se fusionan en `rocks`

El encargo mencionaba "Verdugo `enforcer/*`" como si fuera parte de `rocks/service.ts`. **No lo es.** Son dos features Next.js separadas que la BD nueva unifica en un solo módulo Java:

- `src/features/rocks/{service,repository,schema,week,plazos}.ts` (R-01..R-06, W-01..W-04): planificación y ejecución de rocas.
- `src/features/enforcer/{service,repository,schema}.ts` + `src/app/api/v1/enforcer-events/route.ts`: el Modo Verdugo real (registro de reacción del aprendiz cuando se vence un plazo). El comentario "Modo Verdugo (Ley VI)" dentro de `rocks/service.ts:12-13` es un FALSO AMIGO — ahí "Verdugo" nombra la validación EXIF ±15min de fotos, no el `EnforcerEvent`. Son dos cosas distintas con el mismo apodo.

La tabla nueva `eventos_verdugo` (baseline `V1__baseline_renaser.sql:735-751`) es, sin ambigüedad, el equivalente de `EnforcerEvent` (mismos 4 valores en `resultado_verdugo`: `COMPLETADO/POSTERGADO/POSPUESTO_30/IGNORADO` = `COMPLETED/POSTPONED/SNOOZED/IGNORED` del viejo `EnforcerOutcome`).

### 1.2 Plazos de planificación (`plazos.ts`, completo)

- **Semanal:** en plazo domingo 12:00 → lunes 09:00 (hora local del aprendiz); a destiempo cualquier otro momento, con 2h de margen para rectificar. `plazos.ts:34-83`.
- **Diaria:** en plazo 18:00 → 23:59; a destiempo cualquier otro momento, 30 min de margen. `plazos.ts:43-51`. **No implementado el margen de 30 min para diarias** — ver §6 (no hay `EditarRocaDiaria` en el encargo ni en el repo viejo: las diarias no se editan, solo se completan una vez).
- **2026-08-07: planificar fuera de ventana YA NO se rechaza** (`plazos.ts:4-11`) — se admite a destiempo, cuenta como fallado en el semáforo (no implementado en `rocks`, es cálculo de `points`) y el margen de edición se acorta. Portado literal en `VentanaPlanificacionSemanal`/`VentanaPlanificacionDiaria`.
- **El margen tardío nunca cruza la medianoche local** (`plazos.ts:111-127`, `limiteTardioMs`) — portado en `VentanaPlanificacionSemanal.limiteTardio`.

### 1.3 Semanas de programa (`week.ts`, completo)

**Semana = semana calendario, de LUNES A DOMINGO, contada desde la que contiene el primer día efectivo del programa (D-203, 2026-09-27).** La semana 1 va del día 1 al primer domingo (corta si no se empezó un lunes); de la 2 a la 12, lunes a domingo; **nunca hay semana 14**: los días que caerían en ella (inicio de miércoles a domingo) se suman a la 13, que siempre termina el día 90 (6 a 12 días). El primer día efectivo es `fecha_inicio + dias_ajuste`, así que la semana acompaña un ajuste de día: `ProgresoParticipanteRocks.primerDiaEfectivo(hoy)` lo reconstruye con lo que da `users.api` (el Día 1 elegido; en curso `hoy − (día − 1)`; desde el día 90, la fecha real del día 90 que da `ProgramasActivadosFinder`, menos 89) y `SemanaPrograma.desde(primerDia)` solo cuenta el calendario. **Sin Día 1 elegido** (programa sin activar, D-201) no hay fechas: la semana es la 1, sin rango. El `+1` al planificar semanal vuelve a aplicarse el **domingo** (el Domingo Ritual prepara la semana que empieza el lunes), antes del día 1 se planifica la 1 y nunca pasa de la 13 (`SemanaPrograma.semanaAPlanificar`, usado por `RocaSemanalService.numeroSemanaAPlanificar`). El plan diario llega hasta el domingo de la semana de hoy, o hasta el día 90 en la 13; y mañana siempre entra si es un día del programa, así que el domingo se planifica el lunes (`FechasPlanificables`, E-340). Sin ajuste, la numeración es exactamente la de producción en las semanas 1 a 13 (verificado contra `CuentaDeSemanasDeProduccion`, copia de la cuenta de `7429a09c`): las `rocas_semanales` guardadas siguen significando lo mismo.

> **Corregido 2026-09-27 (D-203).** Decía (D-192): «**Semana = bloque de siete días del programa (D-192, 2026-09-26):** días 1-7 → semana 1, 8-14 → 2 … 85-90 → 13 (seis días; nunca hay semana 14). La semana sigue al día cuando se ajusta: `SemanaPrograma.desde(fechaInicio, díaDeHoy, hoy)` ancla el día 1 en `hoy − (día − 1)`, con el día que ya da derivado `users.api`. El `+1` al planificar semanal aplica el **último día de la semana de programa** (7, 14 … 84), nunca pasa de 13 (`SemanaPrograma.semanaAPlanificar`, usado por `RocaSemanalService.numeroSemanaAPlanificar`). La ventana del Domingo Ritual (`VentanaPlanificacionSemanal`, domingo 12:00 → lunes 09:00) **no se tocó**: ver la pregunta abierta en D-192.» El dueño respondió esa pregunta con la opción A: semanas de lunes a domingo para todos, porque el domingo es el día de cierre del programa. De D-192 quedan la 13 que absorbe la 14 y la semana que acompaña el ajuste; el ancla `hoy − (día − 1)` dejó de usarse para el graduado (se corría un día por día, E-339) y para quien no eligió su Día 1.

> **Corregido 2026-09-26 (D-192, E-320).** Decía: «Semanas lunes-domingo, semana 1 flexible (corta si `fechaInicio` no cae lunes). Portado 1:1 en `SemanaPrograma` (`primerDomingoDesde`, `numeroSemanaParaFecha`). El `+1` al planificar semanal SOLO aplica el domingo (`service.ts:1070-1085`, con el bug histórico documentado ahí: un `+1` incondicional rompía a quien planificaba tarde)». Esa cuenta dejaba el final del programa en una «semana 14» que el dominio y el `CHECK` de V1 rechazan (inicios de miércoles a domingo) e ignoraba `dias_ajuste_programa`. Para quien empezó un lunes sin ajuste, las dos cuentas coinciden.

### 1.4 Escala de puntos (`rocks/service.ts:458-503`, `aplicarPremioDeRoca`)

Espejo DELIBERADO de la escala de hábitos (`docs/MODULO_POINTS.md` §2.1, `resolveHabitAward`): 10 pts a tiempo · gracia de 10 min con `max(5, 10-floor(minutosTarde/2))` · extensión de 3h con 3 pts fijos · después, 0 (EXPIRADO). Sin `horaFin`, siempre 10 (sin plazo no hay tardanza). Portado en `EscalaPuntosRoca`, ver RK-4 sobre la ventana de extensión fija.

### 1.5 Ley IV (bloqueo Pareto) y Ley VI (EXIF), `rocks/service.ts:227-456`

- **Ley IV:** AMARILLA/ROJA bloqueadas mientras la VERDE del mismo eje/día no tenga evidencia (`service.ts:278-284`, `363-373`). Portado en `RocaDiaria.bloqueadaPorPareto` (pura) + `RocaDiariaService.requireNoBloqueadaPorPareto`/`estaBloqueada`.
- **Ley VI (EXIF):** diferencia entre `timestampExif` y el instante de subida > 15 min → rechazo (`service.ts:375-388`). Portado en `RocaDiariaService.requireExifDentroDeMargen`. **Desviación de código de error:** el repo viejo devolvía 422; este backend no tiene un handler de 422 en `shared/web/GlobalExceptionHandler` (ningún módulo lo tiene todavía) — se usa `IllegalArgumentException` → 400, consistente con el resto del backend nuevo.

### 1.6 R-04 (planificación diaria) y W-02 (planificación semanal)

Reglas de posición/color/ejes portadas literal desde `schema.ts:69-124` (semanal, 3 ejes obligatorios, 1 roca por eje) y `schema.ts:41-52` (diaria: color↔posición 1→VERDE/2→AMARILLA/3→ROJA, posiciones contiguas desde 1 por eje, 1-3 rocas por eje). `NO_WEEKLY_ROCK` cuando falta el plan semanal del eje/semana (`service.ts:621-627`) — portado igual.

### 1.7 Verdugo (`enforcer/service.ts`, completo)

`IGNORADO` nunca lo manda el cliente — lo asigna un barrido server-side (`service.ts:25-27`, comentario explícito). El repo viejo **no tiene** el cron que hace ese barrido en ningún archivo de `src/app/api/cron/` (verificado, no existe `enforcer` ahí) — es una promesa de diseño no implementada en el viejo backend. La tabla nueva SÍ tiene el índice pensado para eso (`verdugo_pendiente_idx ... WHERE resultado IS NULL`, baseline:749). Se construyó el barrido (`VerdugoIgnoradoScheduler`, 23:55 UTC) para cumplir esa promesa, aunque bajo el flujo de creación portado (cliente siempre crea el evento YA resuelto) no debería encontrar nada pendiente — ver RK-6.

### 1.8 Lo que NO se portó (fuera de alcance, con motivo)

- **Bitácora Nocturna / `JournalEntry`** (R-05/R-06 de `rocks/service.ts`): pertenece al agregado `diario/` de `habits` (`docs/historial/PLAN_DE_MODULOS.md`), no a `rocks`. No se tocó. **Ver §10 (2026-08-26): confirmado que es el mismo concepto que `habits.domain.model.diario.EntradaDiario` (`TipoEntradaDiario.BITACORA_NOCTURNA`), ya con dominio/puertos/persistencia construidos ahí.**
- ~~Dashboard agregado W-01~~ **Construido 2026-08-26, ver §9.**
- ~~`planningBlocked` (Ley II)~~ **Construido 2026-08-26, ver §9 — una relectura de `rocks/service.ts` mostró que SÍ es construible dentro de `rocks` (no depende de `points`, a diferencia de `coherenceScore`; ver la nota en §9.2).** `coherenceScore` en la respuesta de "hoy" sigue sin construirse: depende de datos que no son de `rocks` (`computeRockCoherenceScore` ya vive conceptualmente en `points`, ver `docs/MODULO_POINTS.md` Q-2/Q-3). No se inventó.

---

## 2. Progreso del participante — copia propia del patrón de `phasecontracts`

`rocks` NO importa nada de `users` en código — mismo motivo documentado en `docs/MODULO_PHASECONTRACTS.md` §2.1 (`users.api.UserSummary` expone `UserRole`/`UserStatus`, tipos internos fuera de `@NamedInterface`, y referenciarlos rompe `ArchitectureTest.modulesDoNotLeakInternals`).

`ConsultarProgresoParticipanteRocksPort` + `ConsultarProgresoParticipanteRocksPersistenceAdapter` (`rocks/infrastructure/adapter/out/persistence/participante/`) son una copia PROPIA — más rica que la de `phasecontracts`: además de `diaPrograma`/`rol`/`suspendido`, trae `fechaInicio` y `timezone` (ambas columnas ya existen en `participantes_programa`, baseline:264-278), imprescindibles para las ventanas de planificación con zona horaria real del participante (`java.time.ZoneId`, sin los cálculos manuales que el repo viejo necesitaba en JS).

---

## 3. Qué se construyó

```
rocks/
├── package-info.java                          @ApplicationModule("Rocks")
├── api/
│   ├── package-info.java                       @NamedInterface("api")
│   └── RocaCompletadaEvent.java                 publicado al completar una roca diaria
├── domain/model/
│   ├── rocamaestra/    RocaMaestra (record), RocaMaestraId, EjeObjetivo
│   ├── rocasemanal/    RocaSemanal, RocaSemanalId, EstadoPlazo,
│   │                   VentanaPlanificacionSemanal, SemanaPrograma
│   │                   (AccionCritica se borro el 2026-09-23 con la tabla — RK-14)
│   ├── rocadiaria/     RocaDiaria, RocaDiariaId, ColorPareto, VentanaPlanificacionDiaria,
│   │                   EscalaPuntosRoca, FasePremio, ResultadoPremio
│   └── verdugo/        EventoVerdugo, EventoVerdugoId, DestinoVerdugo, ResultadoVerdugo
├── application/
│   ├── ports/in/{rocamaestra,rocasemanal,rocadiaria,verdugo}/   9 casos de uso
│   ├── ports/out/{rocamaestra,rocasemanal,rocadiaria,verdugo,participante}/
│   │                   Load/Save por agregado + RegistrarEvidenciaRocaPort (RK-2) +
│   │                   ConsultarProgresoParticipanteRocksPort (§2)
│   └── services/       RocaMaestraService, RocaSemanalService, RocaDiariaService, VerdugoService
└── infrastructure/adapter/
    ├── in/rest/{rocamaestra,rocasemanal,rocadiaria,verdugo}/   controllers tontos, X-Actor-Id
    ├── in/scheduler/    VerdugoIgnoradoScheduler (23:55 UTC, ver §1.7/RK-6)
    └── out/persistence/{rocamaestra,rocasemanal,rocadiaria,verdugo,participante,evidencia}/
                         JPA + mapper a mano, patron `users`/`points`
```

### 3.1 Casos de uso construidos

| Puerto in | Agregado | Nota |
|---|---|---|
| `ConsultarRocasMaestrasUseCase` | rocamaestra | lectura |
| `DefinirRocaMaestraUseCase` | rocamaestra | **2026-09-07 (RK-9)**, upsert por eje. Corrige la nota vieja de "solo lectura". **Desde 2026-09-30 (D-234) la roca queda fija una vez definida**: la misma definición se acepta (idempotente), otro avance se registra (`RocaMaestra.registrarAvance`), y cambiar objetivo, meta, unidad o línea base es 409 `ROCA_MAESTRA_FIJA`. **Corregido 2026-10-27 (D-284, issue #20):** eso rige **desde que el Mapa de Renacimiento está activo**; con el Mapa sin activar, el `PUT` de la activación del Mapa (`"origen": "MAPA"`) reemplaza a la roca definida antes desde Plan, y con `renaser.rocks.exigir-mapa-activo` encendido un `PUT` sin ese origen que cambie algo es 409 `MAPA_PENDIENTE` |
| `ConsultarRocasMensualesUseCase` / `DefinirRocaMensualUseCase` | rocamensual | **2026-09-07 (RK-10)**, el nivel que faltaba |
| `ConsultarObjetivoDelMesUseCase` | rocamensual | **2026-09-22 (RK-11)**, el tramo del mes, calculado |
| `CrearPlanSemanalUseCase` | rocasemanal | **2026-09-22 (RK-12)**: de 3 ejes obligatorios a 1 |
| `CrearPlanSemanalUseCase` | rocasemanal | W-02 |
| `EditarDentroDe48hUseCase` | rocasemanal | W-03 — ver RK-5 (el nombre no refleja la ventana real) |
| `CerrarSemanaUseCase` | rocasemanal | W-04, idempotente |
| `ConsultarRocasSemanalesUseCase` | rocasemanal | lectura, agregado al encargo ("lo que falte") |
| `CrearPlanDiarioUseCase` | rocadiaria | R-04, agregado al encargo |
| `AgregarRocaDiariaUseCase` | rocadiaria | **2026-09-26 (D-177)**: suma UNA acción a un día que viene sin tocar las demás; solo lo usa el acompañante vía `rocks.api.AgregarAccionAlDiaPort`, sin endpoint. Ver §13 |
| `CompletarRocaDiariaUseCase` | rocadiaria | R-02 |
| `SolicitarUrlAdjuntoRocaUseCase` | rocadiaria | D-34, agregado al encargo |
| `ConsultarRocasDeHoyUseCase` / `ConsultarRocasDeMananaUseCase` | rocadiaria | R-01/R-03 simplificados (sin dashboard, ver §1.8) |
| `RegistrarEventoVerdugoUseCase` | verdugo | |
| `ConsultarEventosVerdugoUseCase` | verdugo | agregado al encargo |
| `ResolverEventosIgnoradosUseCase` | verdugo | interno, lo llama el scheduler, no expuesto por REST |

### 3.2 Endpoints

| Método | Ruta | Caso de uso | Repo viejo |
|---|---|---|---|
| GET | `/api/v1/rocks/master` | `ConsultarRocasMaestrasUseCase` | nuevo (antes embebido en W-01) |
| PUT | `/api/v1/rocks/master/{eje}` | `DefinirRocaMaestraUseCase` | **nuevo 2026-09-07 (RK-9)** — define el objetivo de 90 días y después solo registra su avance; cambiarlo es 409 `ROCA_MAESTRA_FIJA` (D-234). *Corregido 2026-09-30: decía «define o corrige el objetivo de 90 días»; el dueño decidió que la Roca Maestra no se cambia.* *Corregido 2026-10-27 (D-284): «fija» es desde que el Mapa está activo; el cuerpo admite `origen: "MAPA"` (solo ese valor, opcional) y hay un 409 más, `MAPA_PENDIENTE`.* |
| GET | `/api/v1/rocks/monthly` | `ConsultarRocasMensualesUseCase` | **nuevo 2026-09-07 (RK-10)** |
| GET | `/api/v1/rocks/monthly/plan` | `ConsultarObjetivoDelMesUseCase` | **nuevo 2026-09-22 (RK-11)** |
| PUT | `/api/v1/rocks/monthly/{eje}/{numeroMes}` | `DefinirRocaMensualUseCase` | **nuevo 2026-09-07 (RK-10)** |
| POST | `/api/v1/rocks/weekly` | `CrearPlanSemanalUseCase` | `POST /api/v1/rocks/weekly` (W-02) |
| GET | `/api/v1/rocks/weekly?semana=` | `ConsultarRocasSemanalesUseCase` | nuevo |
| PATCH | `/api/v1/rocks/weekly/{id}` | `EditarDentroDe48hUseCase` | `PATCH /api/v1/rocks/weekly/:id` (W-03) |
| PATCH | `/api/v1/rocks/weekly/{id}/review` | `CerrarSemanaUseCase` | `PATCH /api/v1/rocks/weekly/:id/review` (W-04) |
| POST | `/api/v1/rocks/plan` | `CrearPlanDiarioUseCase` | `POST /api/v1/rocks/plan` (R-04) |
| GET | `/api/v1/rocks/today` | `ConsultarRocasDeHoyUseCase` | `GET /api/v1/rocks/today` (R-01, simplificado) |
| GET | `/api/v1/rocks/tomorrow` | `ConsultarRocasDeMananaUseCase` | `GET /api/v1/rocks/tomorrow` (R-03) |
| POST | `/api/v1/rocks/{id}/evidence/upload-url` | `SolicitarUrlAdjuntoRocaUseCase` | nuevo (D-34) |
| POST | `/api/v1/rocks/{id}/evidence` | `CompletarRocaDiariaUseCase` | `POST /api/v1/rocks/:id/evidence` (R-02, body cambia — ver RK-2) |
| GET/POST | `/api/v1/enforcer-events` | `ConsultarEventosVerdugoUseCase`/`RegistrarEventoVerdugoUseCase` | preservado literal |
| GET | `/api/v1/rocks` | `ConsultarDashboardRocasUseCase` | `GET /api/v1/rocks` (W-01, construido 2026-08-26 — ver §9) |

**Rutas NO portadas**: `GET/PUT /api/v1/journal/today` (R-05/R-06, es de `habits` — ver §10).

---

## 4. Integración con `points` — síncrona, dentro de la misma transacción

`RocaDiariaService.completar()` llama a `points.api.AjustarPuntosPort.ajustar(...)` DENTRO del mismo `@Transactional` que marca la roca completada — si el ajuste de puntos falla, la roca tampoco queda completada (rollback completo). Es una mejora deliberada sobre el repo viejo (que hacía el pago de puntos fire-and-forget, "no fatal" — `rocks/service.ts:475-478`), mismo criterio que `points` ya aplicó a su propio ledger (P-06, `docs/MODULO_POINTS.md` §2.2) y que CLAUDE.MD §9.1 pide explícitamente para este módulo.

Idempotencia: `RocaDiaria.puedeOtorgarPuntos()` (`puntosOtorgados <= 0`) evita pagar dos veces — mismo criterio que `habits.habit_tracks.awarded_points` (`docs/MODULO_POINTS.md` Q-4).

---

## 5. Decisiones propias de este módulo (prefijo `RK-`, no pisa el contador `D-N` global)

| # | Decisión | Razonamiento |
|---|---|---|
| RK-1 | `MotivoPuntos` se movió de `points.domain.model.ajuste` a `points.api`. `AjustarPuntosPort.ajustar(...)` lo recibe como parámetro — dejarlo en un paquete interno de `points` obligaba a `rocks` a importar un tipo fuera de `@NamedInterface("api")`, la misma fuga documentada para `users.api.UserSummary` en `docs/MODULO_PHASECONTRACTS.md`/`MODULO_SUPPORT.md`. Cambio de una línea de paquete + imports, autorizado explícitamente por el encargo. **Nota de concurrencia:** un agente paralelo (`habits`) tocó los mismos archivos al mismo tiempo con un diseño distinto (dos copias del enum, domain+api, traducidas por nombre); se reconcilió dejando un único enum en `points.api`, sin copia en `domain` — ver el estado final de `points/api/MotivoPuntos.java` y `points/application/services/PuntajeService.java`. |
| RK-2 | **RESUELTO 2026-08-25** — `CompletarRocaDiariaUseCase` inserta la evidencia por SQL nativo en `renaser.evidencias` (`RegistrarEvidenciaRocaPort`/`RegistrarEvidenciaRocaPersistenceAdapter`), sin `@Entity` propio — esa tabla es del futuro módulo `evidence` (Ola 5, no construido), con su propia máquina de validación IA que `rocks` no implementa (solo inserta el estado inicial `PENDIENTE`/0 intentos). Se decidió escribir (no solo leer, a diferencia del patrón de `phasecontracts`) porque sin esto Ley IV (Pareto) y R-02 quedan sin poder implementarse de verdad — el encargo pedía explícitamente usar `AlmacenamientoPort` "para evidencia de rocas, mismo patrón que phasecontracts/support", y esos dos módulos SÍ persisten la referencia de su adjunto (en su propia tabla). `rocas_diarias` no tiene columnas `bucket`/`ruta` propias (a diferencia de `contratos_fase`/`tickets_soporte`) — el diseño del baseline deliberadamente enruta evidencia de rocas a la tabla compartida `evidencias`, así que escribir ahí (no inventar columnas nuevas) es lo fiel al esquema ya decidido. ~~**Riesgo dejado explícito:** cuando `evidence` exista, este adaptador debe migrar a llamar su puerto público, igual que `docs/MODULO_PHASECONTRACTS.md` §2.3 documentó para su propio caso de lectura.~~ **Cerrado**: `evidence` ya existe (`docs/MODULO_EVIDENCE.md`). Se borraron `RegistrarEvidenciaRocaPort`/`RegistrarEvidenciaRocaPersistenceAdapter` (y su test de integración) y `RocaDiariaService.completar()` ahora llama a `evidence.api.RegistrarEvidenciaPort.registrar(...)`, dentro de la misma transacción, misma semántica exacta (`PENDIENTE`, 0 intentos, `esPrincipal=true`). Ver `docs/MODULO_EVIDENCE.md` §7. |
| RK-3 | Zonas horarias reales (`java.time.ZoneId`, columna `participantes_programa.timezone`) en vez de UTC fijo — mejora sobre lo mínimo necesario, posible porque Java maneja zonas nativamente (el repo viejo necesitaba funciones manuales en `timezone.ts` para lo mismo). |
| RK-4 | `EscalaPuntosRoca` usa la ventana de extensión FIJA de hábitos (3h) — una Roca Diaria no tiene columna de extensión configurable en el baseline (a diferencia de `Habit.evidenceExtensionHours` en el repo viejo). No inventado: es el único valor confirmado (el default), documentado como tal en el javadoc de la clase. |
| RK-5 | `EditarDentroDe48hUseCase` conserva el nombre pedido por el encargo, pero la ventana real NO es una franja fija de 48h — el repo viejo la reemplazó el 2026-08-07 por el sistema de plazo/a-destiempo (`plazos.ts`). Se documenta para que nadie asuma "48 horas" literal leyendo el nombre de la clase. |
| RK-6 | `VerdugoIgnoradoScheduler` (23:55 UTC) se construyó siguiendo el índice/comentario del baseline (`verdugo_pendiente_idx ... WHERE resultado IS NULL`), aunque el repo viejo nunca tuvo ese cron y el flujo de creación portado (`RegistrarEventoVerdugoUseCase`, cliente siempre manda el resultado ya resuelto) no debería dejar eventos pendientes. El barrido queda listo para cuando exista un disparador server-side de Verdugo (fuera de alcance de esta tarea) — ver pregunta abierta §7. |
| RK-7 | Todos los casos de uso de `rocks` son TRAINEE-únicamente (`RolParticipante.TRAINEE`), sin vista de mentor/admin — mismo criterio que el repo viejo (`findTraineeProfileByUserId` en cada endpoint de `rocks/service.ts` y `enforcer/service.ts`, sin excepción). No se inventó un rol adicional. |
| RK-8 | `eventos_verdugo.registro_habito_id` se referencia como `UUID` crudo en el dominio (`EventoVerdugo.destinoId()`), nunca como un tipo de `habits` — la tabla es compartida entre `rocks` y `habits` (arco exclusivo), y `rocks` no puede depender del dominio interno de `habits` sin romper `ArchitectureTest`. |
| RK-9 | **`rocks` pasó a CREAR y CORREGIR Rocas Maestras (2026-09-07).** Hasta acá el javadoc del agregado decía que no lo hacía —que las creaba `onboarding`, "Ola 5, no construido todavía"— y §6 lo listaba como pendiente. Dos cosas dejaron de ser ciertas: `onboarding` ya existe y **nunca las creó**, así que `rocas_maestras` estaba **vacía en producción** (verificado: 0 filas con 2 participantes) y la pantalla de Objetivos del Plan mostraba un objetivo inventado escrito a mano en el frontend, igual para todos los aprendices. Y el aprendiz corrige su objetivo **durante** el programa, no solo al arrancar: eso no es onboarding, es gestión de la propia meta, y vive donde vive el agregado. Si algún día `onboarding` necesita sembrarlas, el camino es un puerto en `rocks.api`, no un INSERT desde otro módulo. `PUT /rocks/master/{eje}` es un upsert por eje, idempotente por diseño porque la tabla ya impone `UNIQUE (participante_id, eje)`. Migración `V35`: se agregaron `meta`, `avance`, `unidad` y `actualizado_en` — el diseño mostraba una barra de avance ("Llevas 19.500 de 30.000 USD") que no tenía dónde vivir. Las tres primeras van juntas o ninguna, por CHECK: un objetivo puede ser cualitativo, pero media meta no significa nada. |
| RK-10 | **Nivel MENSUAL (2026-09-07).** El cliente definió el plan en cuatro niveles: tres objetivos maestros a 90 días, tres mensuales, tres semanales y tres actividades diarias. El backend ya cumplía tres de los cuatro sin que nadie lo hubiera notado: `rocas_maestras` es una por eje, `CrearPlanSemanalUseCase` exige exactamente 3 (`@Size(min=3,max=3)`, una por eje) y `BloqueoPlanificacion.ROCAS_REQUERIDAS_MANANA` pide 3 por día. **El mensual no existía**, así que se saltaba del objetivo de 90 días directo a la semana. `V36` crea `rocas_mensuales`. **Cuelga de la Roca Maestra y no del participante**, igual que la semanal: así "tres mensuales" sale de la misma regla que ya da tres semanales —tres maestras, una mensual por maestra y por mes— en vez de exigir un contador aparte que se pueda desincronizar. **El mes cuenta 30 días, no cuatro semanas**: cuatro semanas dan 28, y con eso el mes 3 cerraría el día 84 y seis días del programa quedarían fuera de todo mes; de a 30 los tres cubren los 90 exactos, que es como lo pidió el cliente (30/60/90). La contra, asumida: el corte no cae siempre en domingo, a diferencia de la semana de programa que calcula `SemanaPrograma` de lunes a domingo. Son dos conceptos distintos y `MesPrograma` lo dice en su javadoc para que nadie los mezcle. El comando recibe **el eje, no el `RocaMaestraId`**: aceptar ese UUID desde afuera abriría la puerta a mandar el de otra persona. Y si no existe la maestra de ese eje, definir un mensual falla con un mensaje que pide definir primero el objetivo de 90 días — un tramo sin objetivo mayor no significa nada. |
| RK-11 | **El objetivo del mes se calcula solo (2026-09-22).** RK-10 dejó dónde guardar el tramo mensual, pero el número lo tenía que inventar la persona, y el frontend había terminado calculándolo por su cuenta con una fórmula distinta a la de los hitos del Mapa — dos cifras para el mismo mes (E-203). Ahora lo calcula `CalculadoraObjetivoMensual` sobre `CurvaDelPlan` (40/75/100 %, §3 V08 del manual), anclado en el valor REAL de hoy: ver D-147 para la fórmula y por qué unifica las dos. **Tres piezas que viven en lugares distintos**: la Roca Maestra (este módulo), el día de programa (`ConsultarProgresoParticipanteRocksPort`) y **qué se mide**, que está en las respuestas del Mapa y llega por el puerto nuevo `onboarding.api.MedicionDelMapaFinder` — no por SQL contra `respuestas_onboarding`, que sería una tabla ajena (D-41). **Editable sin endpoint nuevo**: el `PUT` de RK-10 ya existía, y una fila guardada en `rocas_mensuales` manda sobre el cálculo (`editado: true` en la respuesta). **Limitación conocida, heredada:** una cifra mensual de **0** no se puede guardar —`CHECK meta > 0` en V36, y `MetaCuantitativa` exige punto de partida para una meta de cero, columna que `rocas_mensuales` no tiene—. Toca a quien quiera saldar una deuda entera dentro de un mes; el cálculo sí la produce, solo no se puede fijar a mano. |
| RK-12 | **La semana se abre con UN objetivo, no con tres (2026-09-22).** `CrearPlanSemanalCommand` exigia `@Size(min=3,max=3)`: para guardar la semana habia que llenar los tres ejes, o sea doce campos minimos de una sentada, o no guardar nada. Pedido del dueno tras el reporte de los aprendices. Ahora es `min=1`: manda el eje que la persona eligio como principal en el Mapa y los otros dos se suman cuando quiera. **El maximo sigue en tres** — hay un objetivo semanal por eje y no existe un cuarto. **Completado el 2026-09-23 (RK-15):** faltaba poder sumar los otros dos despues; hasta ese dia guardar el principal los bloqueaba toda la semana. **Lo que NO se puede olvidar al tocar esto** (y es el motivo de que sea una entrada y no una linea): `DashboardRocasService` calculaba `tieneRocaSemanal = semanalesVista.size() >= EjeObjetivo.values().length`. Sin cambiar eso, la persona planificaba su eje principal y el dashboard le seguia diciendo *"todavia no armaste esta semana"* — el cambio de validacion sin el del dashboard es peor que no haber cambiado nada. El dashboard pregunta si la semana esta ARMADA, no si esta completa. ~~**Sin tocar:** cada objetivo semanal sigue exigiendo exactamente 3 acciones criticas (`RocaSemanal.requireAccionesValidas`)...~~ **Corregido el 2026-09-22 (RK-13) y el 2026-09-23 (RK-14).** Duro horas: ese mismo dia las acciones bajaron al objetivo diario, y al dia siguiente `AccionCritica` y su tabla dejaron de existir. El objetivo semanal hoy es un titulo. El prellenado desde el Mapa (`acciones_mapa`) sigue vivo, pero alimenta el planificador del **dia**, no el de la semana. |
| RK-13 | **Las acciones pasan del objetivo semanal al DIARIO (2026-09-22, V61).** El dueno describio la cadena del plan asi: *"objetivo de los 90 dias, luego mensual, luego semanal, y luego objetivo diario, y estos objetivos diarios tienen acciones para hacerlo"*. Los cuatro niveles ya existian; lo que estaba en el lugar equivocado eran las acciones. `acciones_criticas` colgaba de `rocas_semanales`, o sea que el domingo habia que escribir nueve acciones —tres por eje— sin saber todavia que dia se iban a hacer, y despues volver a agendarlas una por una. Ahora `acciones_diarias` cuelga de `rocas_diarias` y se escriben al planificar el dia. **Cambia la cardinalidad, no solo el padre:** las criticas de la semana eran exactamente 3 y obligatorias; las del dia son **0 a 3**, porque un objetivo puede ser una sola cosa que no necesita desglose y obligar a inventar tres es lo que llevaba a escribir relleno. ~~**`acciones_criticas` NO se borra**: no se puede verificar desde el entorno local que este vacia en produccion...~~ **Corregido el 2026-09-23 (RK-14):** el dueno lo verifico y la V62 la borro. `RocaSemanal` ya no acepta acciones. **Tampoco llevan `completada`**: el objetivo del dia se cierra por evidencia y solo por evidencia (R-02), y un tilde por accion abriria un segundo camino para decir "esto ya esta" sin evidencia detras. |
| RK-14 | **Se borra `acciones_criticas`, y se deja el campo del JSON (2026-09-23, V62).** La RK-13 la habia dejado viva por una razon honesta —*"no se puede verificar desde aca que este vacia en produccion"*—. El dueno lo verifico (*"ya confirme que esta vacia"*) y aca se va: la tabla, `AccionCritica`, `AccionCriticaEmbeddable`, el `@ElementCollection` de `RocaSemanalJpaEntity`, `accionCritica1/2/3` del alta y `accionesCriticas` de la edicion. El objetivo semanal quedo en lo que es: un titulo, un obstaculo, una contingencia y una autoevaluacion. **La migracion no es un `DROP` pelado:** cuenta primero y solo borra si esta vacia — la confirmacion de que lo estaba vino de una persona mirando una base, no de algo que la migracion pudiera comprobar sola. ~~Aborta si encuentra filas.~~ **Corregido el 2026-09-23 (E-210):** abortaba, y eso tiro produccion — Flyway corre al arrancar. Ahora deja un WARNING y sigue, tambien si el `DROP` se rechaza por permisos (`42501`), que es lo que no se podia ver probando como `postgres`. **Lo que NO se borro, y es el punto de esta entrada:** `accionesCriticas` sigue viajando en `RocaSemanalResponse` como `[]`. La app **no tiene actualizacion por aire** (no usa `expo-updates`): quien no reinstale corre un esquema donde ese campo es obligatorio, y sacarlo del JSON lo dejaria sin ver su plan semanal. Se va cuando el padron este en un build posterior al `698a276`; `RocaSemanalResponseTest` esta ahi para que nadie lo "limpie" antes. **Borrar una tabla se deshace con otra migracion; sacar un campo de una respuesta rompe telefonos ya instalados.** | 
| RK-15 | **La semana se rechaza por EJE, no por semana (2026-09-23).** RK-12 bajo el minimo a un eje para que nadie tuviera que llenar los tres de una sentada. Quedo a medias: `crear` seguia haciendo `ALREADY_PLANNED` si la semana tenia **cualquier** objetivo, asi que al guardar el principal los otros dos quedaban bloqueados **hasta el domingo siguiente**. En pantalla se veia peor de lo que suena: el dueno abria Negocio, la tarjeta *TU SEMANA* le mostraba el objetivo de **Cuerpo** —porque listaba los ejes que tenian roca, sin filtrar por el que estaba mirando— y no habia ningun boton para planificar el suyo. *"En negocio no deja planificar, igual el de relaciones"*. **Lo que cambio:** `crear` calcula que ejes ya tienen objetivo esta semana y crea solo los que faltan; `ALREADY_PLANNED` queda para cuando **todos** los pedidos ya existen. Un objetivo guardado **no se pisa** desde ahi — para cambiarlo esta `editar`, que es donde vive la ventana de rectificacion. En la app, cada eje sin objetivo se dibuja con su boton *Planificar X*, y el asistente ya no vuelve a pedir los ejes que ya tienen. **La leccion:** bajar un minimo no es lo mismo que permitir completarlo despues. Sin la segunda mitad, "llena solo el principal" no significa "los otros cuando quieras" sino "perdiste la semana". | 

---

## 6. Qué NO se construyó / preguntas abiertas

- ~~Dashboard agregado (W-01...)~~ **Construido 2026-08-26, ver §9.**
- **`coherenceScore` de rocas en la respuesta "hoy"/dashboard** — depende de una fórmula que vive conceptualmente en `points` (ver `docs/MODULO_POINTS.md` Q-2/Q-3, todavía sin resolver ahí tampoco). No implementado para no inventar una integración que `points` no expone todavía. (`planningBlocked` (Ley II) SÍ se construyó — ver §9.2, corrige la nota anterior de esta sección que lo agrupaba con `coherenceScore`.)
- **Diario Nocturno (`journal/today`, Hueco #16, 2026-08-26)** — no construido, colisión real con `habits.EntradaDiario`. Ver §10, decisión pendiente de quien tenga visión de los dos módulos.
- ~~**`publishedToWall` al completar una Roca con evidencia (Hueco #17, 2026-08-26)** — no construido, faltan puertos públicos en `evidence`/`community`.~~ **Construido 2026-08-26 (noche)** — `community.api.PublicarEnMuroPort`, ver §11 y `docs/MODULO_COMMUNITY.md` §8.2.
- ~~**Creación/actualización de Rocas Maestras** — las crea `onboarding` (Ola 5, no existe). `rocks` solo lee.~~ **Cerrado 2026-09-07 (RK-9)**: `onboarding` ya existe y nunca las creó, así que la tabla quedó vacía en producción. La escritura vive ahora en `rocks`, dueño del agregado, con `PUT /rocks/master/{eje}`.
- ~~**Pregunta abierta real (RK-2):** ¿es correcto que `rocks` escriba en `evidencias` (tabla de `evidence`), o el negocio prefiere que `rocks` no complete una roca hasta que `evidence` exista, dejando R-02 bloqueado como `points` dejó bloqueado su ledger real?~~ **Resuelta 2026-08-25**: `evidence` ya se construyó (`docs/MODULO_EVIDENCE.md`) y `rocks` migró a su puerto público — ver RK-2 en §5.
- **Pregunta abierta real (RK-6):** ¿quién dispara un Evento Verdugo del lado servidor (para que el barrido de las 23:55 tenga algo que resolver)? No hay respuesta en el repo viejo ni en el encargo — documentado, no inventado.
- **Margen de edición de 30 min para Rocas Diarias** (`plazos.ts:50`, `EDICION_DIARIA_TARDIA_MS`) — el repo viejo define la constante pero **nunca la usa** en ningún caso de uso real de `rocks/service.ts` (las diarias no tienen PATCH, solo se completan vía evidencia). No se inventó un endpoint de edición que el propio repo viejo no tiene.
- **`@RequiresPermission`/`@PublicEndpoint` + test de reflexión** — el mecanismo no existe todavía en `shared/` (bloqueado por B-5/R-2 de `users`, igual que en todos los módulos construidos hasta ahora).

---

## 7. Pruebas

| Tipo | Cobertura |
|---|---|
| Unit dominio | `VentanaPlanificacionSemanalTest`, `VentanaPlanificacionDiariaTest`, `EscalaPuntosRocaTest` (matriz completa de la escala de puntos, bordes exactos), `SemanaProgramaTest` (+ casos nuevos de `limites`/`finDelPrograma`, 2026-08-26), `RocaSemanalTest`, `RocaDiariaTest`, `EventoVerdugoTest`, `EstadoRitmoRocasTest`, `ProgresoSemanalTest`, `BloqueoPlanificacionTest`, `DiaGrillaSemanalTest` (los 4 últimos, Hueco #15, 2026-08-26) |
| Unit servicio (Mockito) | `RocaMaestraServiceTest`, `RocaSemanalServiceTest`, `RocaDiariaServiceTest` (+ caso nuevo `esPrincipalViajaAlComandoDeEvidencia`, Hueco #17), `VerdugoServiceTest`, `DashboardRocasServiceTest` (nuevo, Hueco #15) — incluyen las pruebas de seguridad de CLAUDE.MD §0.3 (rol sin permiso → `NotAuthorizedException`, actor SUSPENDIDO → `NotAuthorizedException`) en cada servicio, más Ley IV, Ley VI, idempotencia de puntos, rechazo de `IGNORADO` desde el cliente, Ley II (`planificacionBloqueada`), ritmo, grilla semanal, guard de programa no iniciado |
| Integración Testcontainers | `ConsultarProgresoParticipanteRocksPersistenceAdapterTest`, `RocaMaestraPersistenceAdapterTest`, `RocaSemanalPersistenceAdapterTest` (desde el 2026-09-23 cubre el riesgo inverso: que **no** quede nada apuntando a `acciones_criticas`, ya borrada), `RocaDiariaPersistenceAdapterTest`, `EventoVerdugoPersistenceAdapterTest`, `RegistrarEvidenciaRocaPersistenceAdapterTest` (confirma el INSERT nativo contra `evidencias` real) |

**Lo que quedó explícitamente sin verificar** (CLAUDE.MD §0.2): no se ejecutó `./mvnw clean test` ni `ArchitectureTest` (prohibido en este encargo) — el supervisor los corre. Puntos de mayor riesgo si algo falla:
- ~~El `@ElementCollection` de `AccionCriticaEmbeddable` sobre `acciones_criticas`~~ **Cerrado el 2026-09-23 (RK-14):** el mapeo y la tabla se borraron. El unico `@ElementCollection` que queda en `rocks` es el de `acciones_diarias` (V61).
- El `CAST(?4 AS renaser.tipo_evidencia)`/`renaser.estado_validacion` del INSERT nativo de evidencia — mismo tipo de riesgo que `phasecontracts` señaló para sus lecturas de enum vía `Object[]`, acá en la dirección de escritura.
- La reconciliación de `MotivoPuntos` con el agente paralelo de `habits` (RK-1) — el estado final descrito en este documento es el que quedó en el repo al terminar esta tarea, pero otro agente pudo seguir tocando `points/**` después.
- Todos los `@RestController` de este módulo son nuevos (sin precedente propio) — el patrón X-Actor-Id/DTOs es el mismo de `phasecontracts`/`support`, pero no se verificó en vivo.
- **2026-08-26 (Huecos #15/#17):** tampoco se corrió `./mvnw clean test` para este lote de cambios. Puntos de mayor riesgo: `DashboardRocasService` es el primer caso de uso de `rocks` que inyecta OTROS casos de uso del mismo módulo (ver §9.3); y el nuevo campo `esPrincipal` de `CompletarRocaDiariaCommand` obligó a pasarlo también a `SelfValidating.validateConstructorArgs(...)` (booleano autoboxeado) — mismo patrón ya usado en `points.RegistrarCoherenciaDiariaCommand`, verificado como precedente antes de aplicarlo, pero sin correr el test real todavía.

**Deuda de bitácora:** no se encontró ningún error/bug real de entorno durante la construcción (solo decisiones de diseño, documentadas como RK-N arriba) — no se agregó una entrada artificial a `docs/BITACORA_ERRORES.md`.

---

## 8. D-43 — `PorcentajeRocasFinder`, el % de rocas EN LOTE para el ranking general

**Encargo:** el ranking general (`docs/MODULOS_A_AVANZAR.md` §8, D-43) es 50% hábitos + 35% rocas + 15% cursos. `points` combina los tres; cada módulo dueño de su porcentaje lo expone EN LOTE, sin procedimientos almacenados — la fórmula vive en Java, no baja a SQL.

> **Corregido el 2026-09-22 (D-144).** Ese encargo ya no describe el ranking general: **las rocas
> salieron de esa fórmula**, que quedó en **75% hábitos + 25% cursos**. Las rocas pasaron a llamarse
> OBJETIVOS y su porcentaje **es** la coherencia — contaba dos veces. `PorcentajeRocasFinder` **no
> se borra ni cambia**: sigue siendo lo que muestra la coherencia en Hoy (D-128) y lo que ordena el
> ranking de **célula**. Lo que dejó de hacer es puntuar en el general.

### 8.1 Paso 0 — la fórmula, con citas

Dos fuentes, verificadas ambas, no solo la cabecera del SQL:

- **`src/lib/coherence.ts::averageCompletionForDates`** (`C:\Users\Usuario\Documents\Backend90dias\RenaserBack\src\lib\coherence.ts:114-131`), que a su vez delega el agrupado por día en `computeDailyCompletionHistory` (`coherence.ts:45-100`).
- **`prisma/migrations/general_ranking_scores_function.sql`** (`C:\Users\Usuario\Documents\Backend90dias\RenaserBack\prisma\migrations\general_ranking_scores_function.sql`), la función SQL `general_ranking_scores()` — y esta es la pieza importante: **no es un comentario describiendo código viejo, es la implementación de producción vigente**. `src/features/community/repository.ts:409-412` (`findGeneralRankingScores`) llama `SELECT * FROM general_ranking_scores()` directamente; no existe ningún `generalRankingService.ts` en el repo (búsqueda confirmada, cero resultados) — la función SQL reemplazó por completo a un servicio TypeScript anterior que ya no está. **El comentario NO contradice al código: son la misma fuente.** No hubo que elegir uno sobre otro.

**La fórmula para rocas (`rocas_pct`, `general_ranking_scores_function.sql:115-134`), literal:**

1. Ventana de **7 días UTC cerrados incluyendo hoy**: `r.date BETWEEN bounds.today - 6 AND bounds.today` donde `bounds.today = (now() AT TIME ZONE 'utc')::date` (líneas 67-68, 122). Portado en `PorcentajeRocasService.porcentajePorParticipante`: `desde = hasta.minusDays(6)`.
2. Por cada (participante, día) con al menos una Roca Diaria: `total = count(*)`, `completadas = count(*) FILTER (WHERE r.completed)` (líneas 116-124). **Cada día se redondea a entero PRIMERO**: `day_score = round(completed/total*100)` (línea 126) — portado en `DiaRocas.puntajeDelDia()`.
3. **LUEGO se promedian esos enteros** ya redondeados, con 1 decimal final: `round(avg(day_score)*10)/10` (línea 131) — portado en `PorcentajeRocas.calcular(List<DiaRocas>)`, con `BigDecimal` (no `double`) en toda la cadena para no introducir imprecisión de punto flotante que el SQL (tipo `numeric`) no tiene.
4. **Ventana sin ningún día calificable → 100** (`COALESCE(rp.pct, 100)`, línea 181; mismo criterio en `coherence.ts:127`, `if (dayScores.length === 0) return 100`) — portado en `PorcentajeRocas.calcular`, lista vacía → `100.0`.

### 8.2 Qué cuenta como "roca calificable" — la diferencia real con hábitos

La cabecera de `general_ranking_scores_function.sql:19-24` dice que `rocasPct` usa "el mismo criterio que `habitosPct`" — cierto para el *agregado/promedio* (pasos 1, 3, 4 arriba), **no para qué entra al total de cada día**. Ahí hay una asimetría real, confirmada en tres fuentes:

- **`coherence.ts:77-83`** (`computeDailyCompletionHistory`, el bloque que procesa `dailyRocks`): a diferencia de los hábitos (que sí filtran opcionales sin completar, líneas 61-68), las rocas se suman TODAS sin ninguna condición: `e.total++; e.totalAll++; if (r.completed) e.completed++` — sin ningún `if (isOptional && !done) continue` equivalente. El comentario de la línea 81 lo dice explícito: *"una roca nunca es opcional: cuenta en los dos"*.
- **`prisma/schema.prisma:1574-1605`** (`model DailyRock`): no existe una columna `isOptional` en absoluto — a diferencia de `HabitTrack` que sí la tiene. No es que el campo exista y se ignore: el concepto "roca opcional" no existe en el dominio.
- **La función SQL (`general_ranking_scores_function.sql:116-124`)** confirma lo mismo: agrupa `daily_rocks` sin ningún filtro de opcionalidad, a diferencia del bloque de hábitos (línea 85, `AND (h.is_optional = false OR h.status = 'COMPLETED')`).

**Conclusión — roca calificable = toda fila de `rocas_diarias` (`DailyRock`/`daily_rocks` en el repo viejo) de ese participante en esa fecha, sin importar color Pareto (VERDE/AMARILLA/ROJA) ni si está bloqueada por Ley IV.** Una roca AMARILLA bloqueada (sin evidencia porque la VERDE del eje no se completó) sigue contando en el `total` del día — bloqueada no es lo mismo que "no calificable". Portado en `DiaRocas`: el registro no distingue color ni bloqueo, solo `total`/`completadas`.

**Las Rocas Semanales (`rocas_semanales`/`WeeklyRock`) NO participan en absoluto** — ni la función SQL ni `coherence.ts` las tocan para este cálculo: `WeeklyRock` (`prisma/schema.prisma:677-705`) no tiene columna `date` ni `completed` propia (es un objetivo por semana, no un ítem diario ejecutable), así que estructuralmente no puede entrar a un cálculo día-por-día. `PorcentajeRocasFinder` solo consulta `rocas_diarias` (ver `SpringDataConteoDiarioRocasRepository`, `FROM RocaDiariaJpaEntity`) — no toca `rocas_semanales` en absoluto, fiel al alcance real de la fórmula.

### 8.3 Qué se construyó

```
rocks/
├── api/
│   └── PorcentajeRocasFinder.java                 puerto público D-43, EN LOTE
├── domain/model/coherencia/                        (paquete nuevo — no es un agregado propio,
│   ├── DiaRocas.java                                es un modelo de lectura derivado de rocadiaria)
│   └── PorcentajeRocas.java                         cálculo puro: doble redondeo, ventana vacía → 100
├── application/
│   ├── ports/out/coherencia/
│   │   └── CargarConteoDiarioRocasPort.java         una consulta agrupada por (participante, día)
│   └── services/
│       └── PorcentajeRocasService.java              implementa PorcentajeRocasFinder
└── infrastructure/adapter/out/persistence/coherencia/
    ├── SpringDataConteoDiarioRocasRepository.java   JPQL, GROUP BY participanteId, fecha — repositorio
    │                                                 propio (no reutiliza el de rocadiaria, que es
    │                                                 package-private de ese paquete)
    └── CargarConteoDiarioRocasPersistenceAdapter.java  traduce Object[] → DiaRocas
```

`PorcentajeRocasService` NO itera participantes: recibe la lista completa, hace UNA llamada a `CargarConteoDiarioRocasPort.conteoDiarioPorParticipante(participantes, desde, hasta)`, y luego solo itera el `Map` ya resuelto para rellenar con `100.0` a quien el puerto no haya devuelto (participante sin ninguna Roca Diaria calificable en la ventana). Es exactamente la forma que D-43 pide evitar el incidente real ("Too many database connections opened", ~30 cuentas activas, `general_ranking_scores_function.sql:10-16`).

### 8.4 Qué quedó abierto

- **`points` todavía no consume este puerto** — no se construyó `points` en esta tarea (fuera de alcance: solo se tocó `rocks/**`). Cuando `points` combine los tres pesos, va a necesitar el mismo puerto de `habits` (`PorcentajeHabitosFinder` o como se llame — no existe todavía, verificado) y uno de `academy`/`cursos` para `cursosPct`.
- **No se verificó `./mvnw clean test`** (regla del encargo — lo corre el supervisor). Riesgo concreto de esta pieza si algo falla: el JPQL con `SUM(CASE WHEN r.completada = true THEN 1L ELSE 0L END)` sobre un campo `boolean` de un `@Entity` con Lombok `@Data` — sin precedente exacto en el resto del módulo (la única consulta agregada previa, `contarPorLecciones` en `academy`, no tiene `CASE WHEN`, solo `COUNT`).
- **No se corrigió ni se le preguntó al negocio** si una roca AMARILLA/ROJA bloqueada por Ley IV "debería" contar distinto en este ranking — se portó tal cual el criterio del repo viejo (bloqueada sí cuenta en el total, ver §8.2), sin inventar una excepción que ni `coherence.ts` ni la función SQL contemplan.

---

## 9. Hueco #15 — dashboard agregado `GET /api/v1/rocks`

**Encargo:** un solo llamado para la pantalla principal de Rocas: compuertas de planificación, `rhythmStatus`, grilla semanal. §1.8/§6 (versión anterior de este documento) daban esto por agregación de presentación pura "sin regla de negocio nueva" y `rhythmStatus` por no encontrado. Una relectura completa de `getDashboard`/`buildWeekData` en `rocks/service.ts` (repo viejo, `C:\Users\Usuario\Documents\Backend90dias\RenaserBack\src\features\rocks\service.ts:746-949`) mostró que **sí está completo ahí**, con reglas y umbrales exactos — se portó literal, no se inventó nada.

### 9.1 Qué se construyó

```
rocks/
├── domain/model/dashboard/                          (paquete nuevo — no es un agregado propio,
│   ├── EstadoRitmoRocas.java                         son cálculos puros de presentación, mismo
│   ├── DiaGrillaSemanal.java                         criterio que domain/model/coherencia/ del D-43)
│   ├── ProgresoSemanal.java
│   └── BloqueoPlanificacion.java
├── domain/model/rocasemanal/SemanaPrograma.java      + limites(fechaInicio, numeroSemana), finDelPrograma(...)
├── application/
│   ├── ports/in/dashboard/ConsultarDashboardRocasUseCase.java
│   └── services/DashboardRocasService.java           compone Consultar{RocasMaestras,RocasSemanales,RocasDeHoy}UseCase
└── infrastructure/adapter/in/rest/dashboard/
    ├── DashboardRocasController.java                 GET /api/v1/rocks
    └── DashboardRocasResponse.java
```

`DashboardRocasService` **no duplica reglas**: llama a `ConsultarRocasMaestrasUseCase`, `ConsultarRocasSemanalesUseCase` (dos veces — semana actual y semana de mañana, para la compuerta diaria) y `ConsultarRocasDeHoyUseCase` ya existentes, y usa `CargarConteoDiarioRocasPort` (el mismo puerto EN LOTE del D-43, §8) para la grilla semanal y el ritmo — dos consultas agregadas (rango de la semana, rango de los últimos 7 días), nunca una consulta por día ni por roca. Evita el incidente de N+1 que motivó D-43.

### 9.2 Campos, uno por uno, con su cita exacta del repo viejo

| Campo | Regla | Cita (repo viejo) |
|---|---|---|
| `rocasDesbloqueadas` | `rocasMaestras.size() >= 3` | `service.ts:920` |
| `tieneRocaSemanal` | hay Roca Semanal para los 3 ejes de la semana en curso | `service.ts:806` |
| `rocasSemanales[].editable` | **NO** es `createdAt+48h` (eso es un bug ya corregido, ver RK-5) — se computa con `VentanaPlanificacionSemanal.puedeEditar`, la regla real de W-03 | — (corrección deliberada sobre `service.ts:801`, que sí tiene el `editableUntil` fijo; ver nota abajo) |
| `grillaSemanal` | un día por fecha de la semana (recortada al fin de programa), `null`/`null` si es futuro, `total=null` si no hubo rocas ese día | `service.ts:774-788` |
| `ritmo` (`EstadoRitmoRocas`) | días con >=1 roca completada de los últimos 7 (terminando AYER): `>=5` OK, `>=3` LENTO, si no CRITICO | `service.ts:885-890` |
| `progresoSemanalPct` | completadas/planificadas × 100 redondeado, solo días YA transcurridos de la semana | `service.ts:892-901` |
| `planificacionBloqueada` (Ley II) | día de programa >= 31 Y hora local >= 20:00 Y < 3 Rocas Diarias para mañana | `service.ts:106-124` (`ROCKS_PHASE_START_DAY=31`, `PLANNING_LOCK_HOUR=20`) |
| `puedeCrearPlanDiario` | `rocasDesbloqueadas && ventanaDiariaAbierta(18:00+) && hayRocaSemanalParaLaSemanaDeManana` | `service.ts:145-154, 935` |
| `puedeCrearPlanSemanal` | `rocasDesbloqueadas` (planificar siempre se admite; la ventana solo decide si cuenta en plazo) | `service.ts:938` |
| `planificacionSemanalTardia` | `!VentanaPlanificacionSemanal.abierta(ahora, zona)` | `service.ts:939` |
| `rocasDeHoy` | reutiliza `ConsultarRocasDeHoyUseCase.hoy()` tal cual (ya resuelve Ley IV) | `service.ts:904-912` (portado ya antes, no se duplicó) |
| `coherenceScore` | **NO incluido** — depende de `points`, sin puerto público (`docs/MODULO_POINTS.md` Q-2/Q-3) | `service.ts:930` |

**Corrección sobre `editableUntil`:** el repo viejo calcula `editableUntil: new Date(wr.createdAt.getTime() + 48*60*60*1000)` (`service.ts:801`) — literal, sería la franja fija de 48h que RK-5 (§5) ya documentó como **incorrecta** desde el 2026-08-07 (reemplazada por `plazos.ts`, el sistema de plazo/a-destiempo). Portar ese cálculo tal cual habría reintroducido el mismo bug que el propio repo viejo dejó vivo en el dashboard mientras lo corregía en el resto de `rocks/service.ts`. Se usa `VentanaPlanificacionSemanal.puedeEditar` (la misma regla que ya usa `EditarDentroDe48hUseCase`) en su lugar — un booleano `editable`, no una fecha límite, para no prometerle a la app un instante que la regla real no respeta.

**Guard "programa no iniciado":** portado de `service.ts:826-873` — si `hoy < fechaInicio`, se responde el mismo contrato con colecciones vacías (`grillaSemanal=[]`, `rocasSemanales=[]`, `rocasDeHoy=[]`), `ritmo=OK` fijo, todas las compuertas en `false`, pero `rocasMaestras` y `rocasDesbloqueadas` sí resueltas (se definen en el onboarding, antes del día 1). Evita un 4xx en una pantalla navegable desde la barra inferior.

**`completedDays` por eje de `weeklyRocks` (repo viejo, `service.ts:794-796`) — NO portado.** Requeriría o bien N+1 (una consulta por eje/día) o un puerto agregado nuevo con desglose por eje que no existe (`CargarConteoDiarioRocasPort` agrega TODOS los ejes juntos por diseño, D-43). Se dejó fuera en vez de violar "evitar N+1" o inventar un puerto nuevo sin pedido explícito — pregunta abierta si se necesita, ver abajo.

### 9.3 Qué quedó abierto

- **`coherenceScore`** — no incluido, depende de `points` (ver tabla arriba).
- **`completedDays` por eje en `rocasSemanales`** — no portado, ver 9.2. Si la app lo necesita, hace falta un puerto agregado nuevo en `application/ports/out/coherencia/` con desglose por `EjeObjetivo` (no reutilizable desde `CargarConteoDiarioRocasPort`).
- **Navegador de semanas admin** (`getDashboardForWeek`/vista de mentor sobre una semana arbitraria, `service.ts:951+`) — no pedido en el encargo (Hueco #15 es la pantalla del propio aprendiz) y **RK-7** ya estableció que `rocks` es TRAINEE-únicamente, sin vista de mentor/admin. No construido.
- **No se verificó `./mvnw clean test`** (regla del encargo) — riesgo concreto si algo falla: es la primera vez en este módulo que un caso de uso inyecta OTROS casos de uso del mismo módulo como dependencias (`DashboardRocasService` depende de `ConsultarRocasMaestrasUseCase`/`ConsultarRocasSemanalesUseCase`/`ConsultarRocasDeHoyUseCase`) — sin precedente exacto en el resto de `rocks` para verificar que Spring resuelve el grafo de beans sin ciclos (no debería haberlos: es un grafo estrictamente hacia afuera desde el nuevo servicio).

---

## 10. Hueco #16 — Diario Nocturno (`journal/today`): colisión confirmada con `habits.EntradaDiario`, NO construido

**Encargo:** construir `journal/today` en `rocks`, salvo que sea el mismo concepto que `EntradaDiario` de `habits` — en ese caso, documentar y no duplicar.

**Confirmado: es el mismo concepto.** Evidencia, no solo el nombre:

- `habits/domain/model/diario/EntradaDiario.java` — javadoc: *"Entrada de diario consolidada (tabla `entradas_diario`)"*. Campos: `id`, `participanteId`, `fecha`, `tipo` (`TipoEntradaDiario`), `contenidoTexto`, `audioBucket`, `audioRuta`, `transcripcion`. `TipoEntradaDiario` incluye el valor **`BITACORA_NOCTURNA`** — la traducción literal de "Diario Nocturno"/"Nightly Journal" (R-05/R-06 del repo viejo, ya documentado como tal en §1.8 de este mismo archivo desde antes de esta tarea).
- La tabla `entradas_diario` (baseline `V1__baseline_renaser.sql:369-383`) es de `habits` — `UNIQUE (participante_id, fecha, tipo)`, exactamente la clave de negocio de un diario de una entrada por día y por tipo.
- `habits/application/ports/out/diario/{Load,Save}EntradaDiarioPort.java` — puertos de aplicación ya existen (`porParticipanteFechaYTipo`, `save`), y `habits/infrastructure/adapter/out/persistence/diario/*` — el adaptador JPA completo también existe. **Lo único que falta en `habits` es el caso de uso y el controller que los use** (confirmado: no hay ningún `EscribirEntradaDiarioUseCase` ni controller en `habits` para este agregado — solo dominio + puertos + persistencia, tal como el encargo advertía).
- `habits/api/EntradaDiarioFinder.java` + `EntradaDiarioSummary.java` — contrato público ya existe, pero es de **lectura** (`entradasEntre`, consumido hoy por el Espejo Sombra de `rag`), no de escritura.

**Por qué no se construyó nada, ni en `rocks` ni en `habits`:**

1. El encargo de este agente es **`rocks` únicamente** — no tocar `habits`, donde trabaja otro agente en paralelo.
2. Construir un "Diario Nocturno" propio en `rocks` (tabla/agregado nuevo) sería **duplicar** un concepto que ya tiene dueño, con el riesgo real de terminar con dos tablas de diario (`entradas_diario` de `habits` más algo nuevo en `rocks`) sirviendo la misma pantalla de la app — exactamente el resultado que el encargo pedía evitar explícitamente.
3. La BD está congelada (D-40, regla dura) — no se puede crear una tabla nueva de todos modos, y `entradas_diario` ya cubre el caso de uso (columna `tipo` con `BITACORA_NOCTURNA` dedicado).

**Decisión que le queda a quien tenga visión de los dos módulos (no a este agente):** `GET/PUT /api/v1/journal/today` (o el nombre de ruta que la app espera) debería exponerse desde **`habits`**, escribiendo/leyendo `EntradaDiario` con `tipo=BITACORA_NOCTURNA`, reutilizando `LoadEntradaDiarioPort`/`SaveEntradaDiarioPort` que ya existen ahí. Falta solo el caso de uso (`EscribirEntradaDiarioUseCase`/`ConsultarEntradaDiarioDeHoyUseCase`) y el controller REST — trabajo acotado, ningún dominio nuevo. Si en cambio el negocio quisiera que "Diario Nocturno" fuera conceptualmente distinto de las demás entradas de diario (con reglas propias, ej. vinculado a Rocas del día), eso sería una decisión de producto que ningún documento confirma hoy — no se inventó.

---

## 11. Hueco #17 — `esPrincipal`/`publishedToWall` al completar una Roca con evidencia

**Encargo:** aceptar `publishedToWall` y `esPrincipal` al completar una Roca con evidencia (`POST /api/v1/rocks/{id}/evidence`). **Ambos construidos completos, 2026-08-26.** `esPrincipal` se cerró primero (§11.1); `publishedToWall` se cerró después, del lado de `community` (§11.2, actualizado — el "Camino B" que esta sección dejaba planteado ya existe).

### 11.1 `esPrincipal` — construido

Antes de esto, `RocaDiariaService.completar()` mandaba `esPrincipal=true` HARDCODEADO al llamar a `evidence.api.RegistrarEvidenciaPort` — ya viajaba en el comando público de `evidence` (RK-2, §5), pero como constante, no como decisión del cliente. Cambios:

- `CompletarRocaDiariaUseCase.CompletarRocaDiariaCommand` — nuevo campo `boolean esPrincipal`.
- `RocaDiariaService.completar()` — pasa `command.esPrincipal()` en vez de `true`.
- `CompletarRocaDiariaRequest` (DTO web) — nuevo campo `Boolean esPrincipal` (nullable). `RocaDiariaController.completar()`: `null` → `true`, para que un cliente móvil viejo que todavía no manda el campo vea exactamente el mismo comportamiento de antes (nadie tiene que actualizarse a la fuerza).
- Como el destino de esta evidencia SIEMPRE es `DestinoEvidencia.RocaDiaria`, el CHECK `principal_solo_en_roca` que ya valida `RegistrarEvidenciaComando` nunca puede fallar acá — no hace falta validación extra en `rocks`.
- No hace falta tocar el dominio `RocaDiaria` ni su persistencia: `esPrincipal` es un atributo de la EVIDENCIA (tabla `evidencias`, dueña `evidence`), no de la Roca Diaria.

### 11.2 `publishedToWall` — CERRADO 2026-08-26 (noche), "Camino B" (publicación real)

Se implementó el Camino B que esta sección dejaba planteado, no el Camino A (solo el flag): `evidencias.publicada_en_muro` sigue sin tocarse (columna que `evidence` documenta explícitamente fuera de su alcance, `docs/MODULO_EVIDENCE.md:127`) — en cambio, se creó una publicación REAL en `publicaciones_muro`, que es lo que de verdad hace que la evidencia aparezca en el feed del Muro.

- **`community.api.PublicarEnMuroPort`** (nuevo, construido por el agente de `community` en paralelo con este) — `publicarDesdeEvidencia(autorId, texto, bucket, ruta, mime)` crea una `Publicacion` con `tipo=HITO_AUTOMATICO` (el valor del enum que ya existía sin ningún generador real, CM-7 de `docs/MODULO_COMMUNITY.md`) dentro de la misma transacción del llamador. Ver `docs/MODULO_COMMUNITY.md` §8.2 para el detalle completo del lado de `community`.
- **`CompletarRocaDiariaUseCase.CompletarRocaDiariaCommand`** — nuevo campo `boolean publishedToWall`. A diferencia de `esPrincipal` (default `true` por compatibilidad), este default es `false`: es funcionalidad nueva sin comportamiento previo que preservar. Rechazado con `IllegalArgumentException` (400) en el constructor compacto del comando si `publishedToWall=true` y el `tipo` de evidencia no es visual (`FOTO`/`VIDEO`/`CAPTURA`) — `TEXTO`/`AUDIO` no tienen archivo que mostrar en un carrusel.
- **`RocaDiariaService.completar()`** — si `command.publishedToWall()`, después de completar la roca y pagar el premio (mismo `@Transactional`), llama al nuevo puerto con: `texto = "Complete mi Roca: " + roca.titulo()` (no existe un campo de "leyenda" propio en el flujo de evidencia de rocas, así que se usa el título ya existente en vez de inventar un campo nuevo de request) y `mime` inferido del tipo de evidencia (`FOTO`/`CAPTURA` → `image/jpeg`, `VIDEO` → `video/mp4` — el comando de evidencia de rocas no transporta un mime propio).
- **`CompletarRocaDiariaRequest`/`RocaDiariaController`** — nuevo campo `Boolean publishedToWall` (nullable, `null` → `false`).
- **Único archivo de `rocks` reabierto además de estos tres**: ninguno — el cambio se contuvo exactamente al flujo de completar evidencia, como pedía el encargo ("único archivo que deberías tocar").

**Nota de seguridad, ya aplicada:** el chequeo de propiedad de la roca (`requireRocaPropia`) sigue corriendo ANTES de llegar a `publicarEnMuro` — el actor que publica es siempre `command.actorId()`, nunca un id que viaje suelto desde otro lado, así que no hay forma de publicar en el Muro a nombre de otro participante a través de este flujo (CLAUDE.md §0.3/E-42).

Pruebas nuevas en `RocaDiariaServiceTest`: `publishedToWallConEvidenciaNoVisualEsRechazado`, `publishedToWallLlamaAlPuertoDeCommunity`, `publishedToWallFalseNoLlamaANadie`.

---

## 12. Hueco #18 — `DestinoVerdugo`: hábitos personales confirmados, Código Renaser sigue bloqueado — investigado 2026-08-26

**Encargo (del lado de `habits`, territorio de `rocks`):** confirmar si `DestinoVerdugo` acepta hábitos personales por FK, y agregar un valor para "Código Renaser" si hace falta. Investigación de solo lectura — **ningún archivo de `rocks` se modificó**, salvo un test nuevo que prueba (no solo documenta) el primer punto.

- **Hábitos personales: YA funcionan, sin cambio de código, confirmado contra la base real.** `DestinoVerdugo.REGISTRO_HABITO` guarda `destinoId` = `registros_habito.id` (arco exclusivo, RK-8). Como `habits` unificó `habits`+`personal_habits` en una sola tabla `habitos` discriminada por `ambito` (P-12), `registros_habito.habito_id` referencia esa tabla unificada sin importar si el hábito es SISTEMA o PERSONAL — y `VerificarDestinoVerdugoPersistenceAdapter.registroHabitoPerteneceA` (`SELECT COUNT(*) FROM renaser.registros_habito WHERE id = ? AND participante_id = ?`) nunca joinea `habitos.ambito`. Un `EventoVerdugo` contra el track de un hábito PERSONAL pasa `requireDestinoPropio` exactamente igual que uno de un hábito SISTEMA. Nuevo test `VerificarDestinoVerdugoPersistenceAdapterTest` (Testcontainers) prueba los tres casos: hábito SISTEMA propio, hábito PERSONAL propio, hábito PERSONAL ajeno (rechazado).
- **Código Renaser (`RADAR`): sigue sin valor en el enum — no se agregó, y no es solo un tema de esquema.** Dos bloqueantes reales:
  1. **Esquema:** `eventos_verdugo` tiene `CONSTRAINT verdugo_un_destino CHECK (num_nonnulls(registro_habito_id, roca_diaria_id) = 1)` — exactamente dos columnas de destino. Sumar `CODIGO_RENASER` necesita una tercera columna (`registro_radar_id uuid REFERENCES registros_radar(id)`) y reescribir ese CHECK. Es un cambio de esquema real contra una BD congelada (D-40), no una migración cosmética.
  2. **De fondo, y más importante:** el propio modelo de `EventoVerdugo` es "el aprendiz reacciona cuando se le vence el plazo de una roca diaria o un hábito" (javadoc de la clase, sin tocar). `registros_radar` (Código Renaser, `habits.domain.model.radar.RegistroRadar`) es un **log append-only sin ningún plazo de servidor**: `docs/MODULO_HABITS.md` §8.0 ya deja citado, contra el código real (`repository.ts` viejo y el baseline), que "no hay 'uno por día'" y que el gating de horario "es UX del cliente, nunca una restricción de servidor ni de base". No existe ningún estado "pendiente"/"vencido" para que Verdugo dispare sobre él. Inventar esa regla (¿qué cuenta como un Código Renaser "vencido"? ¿cuántos por día se esperan?) sin confirmación de negocio es exactamente lo que CLAUDE.MD prohíbe.
- **Conclusión:** no se tocó `DestinoVerdugo` ni `eventos_verdugo`. Si en el futuro el negocio define un plazo real para el Código Renaser (ej. "debe hacerse antes de las 22:00, si no se pierde"), ese día tiene sentido volver a esta pregunta con la regla ya confirmada — hoy agregar el valor sería un enum muerto, sin ninguna regla que lo dispare.

## 13. D-177 — Lo que `rocks` expone para que el acompañante acompañe los objetivos (2026-09-26)

Todo por `rocks.api`, delegando en los casos de uso de la app; ninguna regla nueva salvo las que se
dicen abajo, y esas salen de reglas que ya existían.

**Lecturas (`RocasDelAprendizFinder`).**

- **D-178 (2026-09-26):** `RocaDelDia` (hoy y mañana) suma `id`, el de `rocas_diarias`, para que el
  acompañante pida la foto de UNA acción de hoy (`proponer_registrar_accion_con_foto`); la app la
  completa con `POST /rocks/{id}/evidence`, que sigue siendo quien aplica Pareto, EXIF y los puntos.
  No es regla nueva: es el mismo id que la app ya recibe en `GET /rocks/today`.

- `progresoDeLaSemana`: lo mismo que el dashboard (`progresoSemanalPct`, grilla, `ritmo`,
  `diasCompletadosUltimos7`, `planificacionBloqueada`) más el plan de mañana y un **balance por eje de
  los días ya terminados** (`BalanceSemanalPorEje`: una lectura por día, a lo sumo seis; hoy no se
  cuenta porque todavía se puede completar).
- `objetivosDeNoventaDias`: las Rocas Maestras con meta, avance, unidad, línea base y
  `MetaCuantitativa.porcentaje()`. `unidadAdelante` usa el mismo criterio que `ObjetivoDelMesService`
  (`eje == TRABAJO`).
- `cierreDeLaSemanaAnterior`: la semana de programa anterior a la de hoy **en la zona de la persona**
  (autoevaluación de inicio y fin, bloqueo, corrección). Vacío en la semana 1.
- `RocaDeLaSemana` ganó `autoevaluacionInicio`.

**Escrituras.**

- `AgregarAccionAlDiaPort` → `AgregarRocaDiariaUseCase` (`AgregarRocaDiariaService`): inserta una fila
  en la primera posición libre de su eje (`CupoDelDia`, dominio: 3 por eje por la escala Pareto y el
  `CHECK` de la base, 9 por día por `CrearPlanDiarioCommand`). Requisitos: Rocas Maestras completas
  (`ROCKS_LOCKED`), objetivo semanal del eje en la semana de esa fecha (`NO_WEEKLY_ROCK`), fecha dentro
  de `FechasPlanificables` con la noche abierta (de mañana al domingo de esta semana; el domingo, el lunes, E-340; `INVALID_DATE`).
  **El día en curso se rechaza siempre (`CURRENT_DAY`)**, también antes de las 18:00 cuando
  `CrearPlanDiarioUseCase` sí lo aceptaría: si hoy admite agregados es una decisión pendiente del dueño.
  Dos pedidos simultáneos chocan con `UNIQUE (participante_id, fecha, eje, posicion)`; no se agregó un
  bloqueo.
- `EdicionDeObjetivoSemanalPort` → `EditarDentroDe48hUseCase`: resuelve la roca semanal del eje en esa
  semana y mira la ventana (W-03, RK-5) con `VentanaPlanificacionSemanal` ANTES de llamar, para devolver
  `VENTANA_CERRADA` y no confundirla con una cuenta sin acceso (el caso de uso lanza la misma excepción
  para las dos). Expone las horas de la ventana como constantes que salen del dominio.
- `PlanificacionDeRocasPort.ObjetivoDeLaSemana` ganó `autoevaluacionInicio` (antes el adaptador mandaba
  `null` siempre).

**Refactor sin cambio de regla.** `RocaDiariaService.requireFechaPlanificable` pasó a usar
`FechasPlanificables` (dominio), para que la regla viva en un solo lugar (lección de E-205).
`AccesoARocas` es la guarda de siempre (`requireProgreso`) para los servicios nuevos; las tres copias
viejas (`RocaDiariaService`, `RocaSemanalService`, `DashboardRocasService`) no se tocaron.

Pruebas: `CupoDelDiaTest`, `FechasPlanificablesTest`, `AgregarRocaDiariaServiceTest` (con el reloj a las
03:00 UTC, que en Lima es todavía el día anterior), `AgregarAccionAlDiaServiceTest`,
`EdicionDeObjetivoSemanalServiceTest` (incluye domingo 12:30 UTC = 07:30 en Lima, ventana todavía
cerrada), `RocasDelAprendizServiceTest` (progreso, noventa, cierre anterior en la zona de la persona).

## 14. «Cierra tu día» (spec 017, D-290, 2026-10-29)

Al final del día la persona cuenta, de cada acción (`rocas_diarias`) que quedó pendiente, **qué pasó** y **qué hará mañana**, y puede
dejar una nota. Opcional y sin puntos. Spec y contrato: `specs/017-cierre-del-dia/`; decisión: D-290.

- **Dónde se guarda** (V121, sin tabla nueva): `cierre_motivo`, `cierre_manana`, `cierre_nota` y `cierre_en` en `rocas_diarias`
  (`RocaDiaria.cierre()`: `CierreDeAccion(RespuestaDeCierre, cerradoEn)`). La marca de «día cerrado» y la nota del día son una fila
  `EVALUACION_DIA` de `entradas_diario` (módulo `habits`, por `habits.api.EvaluacionDelDiaPort`).
- **Cerrar NO cumple ni paga**: `SaveRocaDiariaPort.guardarSoloElCierre` hace un `UPDATE` de esas cuatro columnas (`WHERE completada = false`);
  no se usa `save`, que reescribiría `completada` y los puntos. Si la persona cumple la acción después de cerrar, la respuesta queda en
  la fila pero la lectura la oculta (`ArmadoDelCierre`).
- **Reglas** (`rocks.domain.model.cierre.*`, `rocadiaria.CierreDelDia`): una respuesta por pendiente; solo hoy en la zona de la persona
  (pasado 409, futuro 400); reabrir reemplaza todo.
- **Servicios**: `CierreDelDiaService` (la persona: `GET/PUT /rocks/day-closure`), `CierresDeLaSemanaService`
  (`rocks.api.CierresDelDiaFinder`, la lectura por semana de las fichas), `CierresDelAlumnoService` (guardián del mentor).
- **Dependencia nueva**: `rocks → habits.api` (`EvaluacionDelDiaPort`); `leadership → rocks.api.CierresDelDiaFinder`.

> **Corregido 2026-10-30 (D-290).** «Cierra tu día» ya no tiene una hora de aparición en la app (era Dormir − 30 minutos, o 21:30): está
> siempre, como la última fila de hoy, sin depender de Despertar ni de Dormir (pedido del dueño). El servidor **nunca** validó ni sugirió
> una hora —`CierreDelDiaService` solo exige que la fecha sea hoy en la zona de la persona—, así que no cambió.

> **Corregido 2026-10-30 (D-290, segunda parte).** La regla «una respuesta por pendiente» de arriba ya no es de todas: se exige una
> respuesta por cada pendiente **cuya hora de inicio ya llegó** en la zona de la persona (`MomentoDelCierre`, con el `Clock`) o que no
> tiene hora; las de hora futura no se exigen (se aceptan sin respuesta, y si viene una, se guarda). `CierreDelDia.seExigeRespuesta`
> es la regla única, y `GET /rocks/day-closure` dice por cuáles preguntar (`exigeRespuesta` por acción, solo en esa ruta).

## Auditoría de arquitectura (2026-08-28) — agente automático

Auditoría de solo lectura de `src/main/java/com/renaser/os/rocks/`, 105 archivos `.java`, contra las reglas de CLAUDE.md §5.1/§5.4. No se modificó código fuente.

### `domain/` — bien subdividido, sin violaciones de dependencia

`rocks/domain/model/` ya está partido en 6 subcarpetas por agregado independiente, no por capa: `rocadiaria/` (9 clases: `RocaDiaria`, `RocaDiariaId`, `ColorPareto`, `EscalaPuntosRoca`, `FasePremio`, `RachaRocas`, `ResultadoPremio`, `TipoEvidenciaRoca`, `VentanaPlanificacionDiaria`), `rocasemanal/` (5: `RocaSemanal`, `RocaSemanalId`, `EstadoPlazo`, `SemanaPrograma`, `VentanaPlanificacionSemanal` — eran 6 hasta que `AccionCritica` se borro, RK-14), `rocamaestra/` (3: `RocaMaestra`, `RocaMaestraId`, `EjeObjetivo`), `verdugo/` (4: `EventoVerdugo`, `EventoVerdugoId`, `DestinoVerdugo`, `ResultadoVerdugo`), `dashboard/` (4: `BloqueoPlanificacion`, `DiaGrillaSemanal`, `EstadoRitmoRocas`, `ProgresoSemanal`) y `coherencia/` (2: `DiaRocas`, `PorcentajeRocas`). Estos son agregados reales con identidad, ciclo de vida y (potencial) repositorio propios — es exactamente el criterio de §5.1.2 (caso `dddsample-core`), no subdivisión "para ordenar". **No hace falta ninguna reorganización.**

- Sin imports de `org.springframework.*` ni `jakarta.persistence.*` en `domain/` (`grep` limpio).
- Sin imports de `rocks.application`/`rocks.infrastructure` desde `domain/` (`grep` limpio) — la dependencia apunta hacia adentro.
- `domain/` no loguea (sin `Logger`/`log.` en ningún archivo de `domain/`).
- Lombok usado correctamente en las 13 clases que lo llevan: `@Getter` + `@Accessors(fluent = true)` + `@AllArgsConstructor(access = AccessLevel.PRIVATE)` + `@EqualsAndHashCode(of = "id")`. Sin `@Data`/`@Setter`/`@NoArgsConstructor` público en ningún archivo del módulo. `toString()` acotado a mano donde existe (ej. `RocaSemanal.java:160-163`, `RocaDiaria`), sin PII.
- Sin nombres prohibidos (`Util`/`Helper`/`Manager`/`Processor`/`Data`/`Info`) en ningún archivo del módulo.

### Frontera entre módulos — respetada

Todos los imports cruzados van por `.api`: `community.api.PublicarEnMuroPort` (`RocaDiariaService.java:3-4`), `evidence.api.*` (`RocaDiariaService.java:5-8`), `points.api.*` (`RocaDiariaService.java:9-13`, `PorcentajeRocasService.java:3`), `users.api.*` (`RocaLogrosService.java:3`, `ConsultarProgresoParticipanteRocksPersistenceAdapter.java:5-7`). Ningún import directo a `domain`/`application` interno de otro módulo. `rocks/api/RocaCompletadaEvent.java` expone `UUID` en vez del value object interno `RocaDiariaId` — mismo criterio que `HabitoCompletadoEvent`, documentado en el propio javadoc del evento (líneas 14-18).

### Controllers — tontos, cumplen la regla

`RocaDiariaController`, `RocaSemanalController`, `VerdugoController`, `RocaMaestraController`, `DashboardRocasController` (muestreados) no inyectan puertos `out` ni repos, no tienen `@Transactional`, no orquestan más de un caso de uso por endpoint. El único cómputo que hacen es mapeo DTO→Command (ej. `EjeObjetivo.valueOf(item.eje())` en `RocaDiariaController.java:64` y `RocaSemanalController.java:59`), que es transporte, no regla de negocio. Ningún endpoint supera ~15 líneas de cuerpo.

### Hallazgos — 2 puntos a seguir

1. **`RocaDiariaService.java` tiene 350 líneas — supera el techo de 300 de CLAUDE.md §5.4.8.** Implementa 6 interfaces de caso de uso a la vez (`CrearPlanDiarioUseCase`, `CompletarRocaDiariaUseCase`, `SolicitarUrlAdjuntoRocaUseCase`, `ConsultarRocasDeHoyUseCase`, `ConsultarRocasDeMananaUseCase`, `RocasDelDiaFinder`). Los métodos individuales están dentro de límite (el más largo, `completar()`, ~27 líneas), y las 6 responsabilidades son cohesivas (todas sobre el ciclo de vida de `RocaDiaria`), pero el techo de clase está para forzar a mirar si conviene partir en 2 servicios (ej. separar `solicitarUrl`/`hoy`/`manana`/`deHoy` — de solo lectura — de `crear`/`completar` — de escritura con efectos colaterales en `points`/`community`/`evidence`). No es una violación de dependencia ni de seguridad, es una señal de tamaño a revisar.
2. **El guard `requireProgreso` (SUSPENDIDO→403, rol≠TRAINEE→403) está duplicado literalmente en 4 servicios** — `RocaDiariaService.java:339-349`, `DashboardRocasService.java:216-226`, `RocaSemanalService.java:169-179`, `RocaMaestraService.java:41-51` — y repetido con una variante menor (retorna `void` en vez de `ProgresoParticipanteRocks`) en `VerdugoService.java:105-114`. Las cinco copias son idénticas en la regla de negocio que aplican. Candidato a extraer a una clase compartida dentro del módulo (ej. `rocks/application/services/GuardParticipanteRocks`, package-private, no expuesta en `api/`) para que un cambio futuro en la regla (ej. agregar un rol que sí pueda operar) no obligue a tocar 5 archivos a mano — el mismo riesgo que CLAUDE.md §5.3.2 ya señaló para "cazar un rol nuevo en cada `if`".

### Tamaños — el resto del módulo, dentro de límite

Segundo archivo más grande: `DashboardRocasService.java` (234 líneas, dentro del techo de 300). Ningún otro archivo del módulo se acerca a 300 líneas. Clases de dominio más grandes (`RocaSemanal.java` 164, `RocaDiaria.java` 142) muy por debajo del techo.

## 14. Las horas de las acciones, para los huecos de horario (spec 015, D-289, 2026-10-29)

`rocks.api.HorasDeLasAccionesFinder.entre(persona, desde, hasta)` devuelve las acciones del día (rocas diarias) de una
persona con `horaInicio`, `horaFin`, si se cumplió y cuándo (`completada_en`). Es otro contrato que `AccionesDelDiaFinder`:
aquel suma la evidencia para la ficha del líder (y toca `evidence`); este solo lee horas, con la misma consulta que `GET
/rocks/upcoming` (`deParticipanteEntreFechas`). Lo lee `mentoring` para calcular el tiempo ocupado: una acción sin hora de
inicio no ocupa nada, y una con la hora de fin anterior a la de inicio (nada lo impide) dura lo que fija la spec (30 min).
