# Plan de implementación: Denunciar y bloquear

**Rama**: `061-denunciar-y-bloquear` (backend y app) | **Fecha**: 2026-11-30 | **Spec**: [spec.md](spec.md)

## Resumen

Un módulo nuevo y chico de backend para **casos de denuncia, bloqueos y aceptación de normas**, y filtros de lectura que reutilizan lo que ya hay: el filtro de cuentas cerradas del Muro, la visibilidad por formación, las acciones de ocultar de publicaciones y comentarios, la columna `oculto` de los mensajes, la bandeja de notificaciones, los límites por grupo y el chat de soporte. La app suma una hoja de denuncia, una de bloqueo, el menú «…» para todos en el Muro, «Denunciar» en el menú del mensaje, «Normas y contacto» y «Personas bloqueadas» en el menú de Comunidad, y la bandeja «Denuncias» en Administración. **No hay código nativo nuevo.**

## Contexto técnico

**Lenguaje**: Java 25 + Spring Boot (backend); TypeScript + React Native / Expo 57 (app)
**Dependencias**: ninguna nueva. El filtro de palabras es una lista en un archivo de recursos y un normalizador propio.
**Almacenamiento**: PostgreSQL, **una migración** Flyway (V201 o la siguiente libre al fusionar; hoy la última en `master` y en las ramas es V200): `denuncias`, `denunciantes_de_caso`, `bloqueos_de_personas`, `aceptaciones_de_normas`.
**Pruebas**: JUnit 5 + Testcontainers; Jest + react-test-renderer; Maestro (Android) y Playwright (web).
**Restricciones**: hexagonal y Modulith (`ArchitectureTest`): un módulo solo importa `<otro>/api/`; controller tonto; nada de IA dentro de `@Transactional`; solo cambios aditivos en respuestas existentes.
**Escala**: cientos de personas por formación; las denuncias son decenas al mes; el bloqueo agrega un filtro a lecturas que hoy ya filtran cuentas cerradas.

## Qué existe y se reutiliza (verificado en el código, 30/11)

| Necesidad | Existe | Dónde |
|---|---|---|
| Ocultar, restaurar y eliminar publicaciones | Sí | `PublicacionMuroService.ocultar` L231, `restaurar` L244, `eliminarPermanente` L271; `WallController` L115–L145 |
| Ocultar comentarios | Sí | `ComentarioMuroService.ocultar` L96; `WallCommentController` L98 |
| Quién modera | `MODERATE_WALL` = ADMIN y ALCHEMIST activos | `Permission.java`; `PublicacionMuroService.esModerador` L776 |
| Quitar de las listas lo de cuentas cerradas (con paginación que salta) | Sí | `SinCuentasCerradas`, `paginaSinCuentasCerradas` L437 |
| Aislamiento por formación | Sí | `AlcanceDeFormacionFinder`, `FormacionDelContenido`, `VisibilidadPorFormacion` (chat) |
| Columna de mensaje oculto | Columna sí, endpoint no | `mensajes.oculto`, `MensajeResponse` (`oculto`) |
| Quién acompaña a quién (relación protegida) | Sí | `MentorVigenteFinder`, `AcompanamientoFinder`, `GruposDelPersonalFinder` |
| Bandeja y push | Sí | `EmitirNotificacionUseCase` (preferencia, deduplicación, caducidad y etiqueta) |
| Mensaje del programa a una persona | Sí | `chat.api.MensajeDirectoPort` |
| Suspender cuentas | Sí | flujo de `PersonasAdminScreen` y `EstadoDeCuentaCambiadoEvent` |
| Límite de pedidos por grupo | Sí | `GrupoDeLimite` (se suma `DENUNCIAS("denuncias")`) |
| Interruptores del servidor | Sí | `@Funcionalidad`, `ClavesDeFuncionalidad` |
| Chat de soporte (para escribir a Administración) | Sí | `ConversacionSoporteController`, `SeccionDeSoportes.tsx` |
| Borrado de datos al eliminar cuenta | Sí | `users.api.BorradoDeDatosDeCuenta` |
| Hoja desde abajo, alerta, gesto de volver | Sí | `HojaDesdeAbajo`, `Alerta`, `useSystemBackHandler` |
| «…» de moderación del Muro | Solo moderadores | `TarjetaPublicacionMuro.tsx` L161, `HojaDeModeracionDelMuro.tsx`, `useModeracionDelMuro.ts`, `moderacionDelMuro.ts` |
| Menú del mensaje | Solo «responder» y «copiar» | `MenuDelMensaje.tsx` L24–L34 |
| Aceptación de términos por formación | Sí (onboarding, spec 027) | `aceptaciones_de_terminos`; **no** sirve tal cual para las normas (son por formación y del ingreso): ver abajo |
| Pantalla de «Publicaciones ocultas» en Administración | Sí | `PublicacionesOcultasScreen.tsx`, `AdminScreen.tsx` L84 y L321 |

**No existe** (se crea): denuncias, bloqueos, normas con aceptación, filtro de lenguaje, ocultar mensajes de chat, el «…» para personas que no moderan, y el correo de contacto dentro de Comunidad.

## Chequeo de la constitución

| Principio | Cómo se cumple |
|---|---|
| I. Dependencias hacia el dominio | Módulo nuevo `moderacion` con `domain`, `application` e `infrastructure`; para hablar con `community`, `chat`, `users` y `notifications` usa solo sus `api/`. Las acciones de ocultar se piden por puertos `api` nuevos de `community` y `chat`. |
| II. No se inventan reglas de negocio | Los umbrales (configurables), la relación protegida y quién atiende son **propuestas** que esperan al dueño; van como propiedades, no clavadas. |
| III. Nada terminado sin pruebas | Pruebas primero por FR con la marca `spec 061 FR-NNN`; `scripts/verificar.sh`, `npm run verificar`, Maestro y logs. 403 de rol sin permiso y de cuenta suspendida en cada endpoint nuevo. |
| IV. La base guarda historia | Un caso resuelto no se borra; guarda quién, cuándo y qué acción. Solo se borra con la cuenta denunciada. |
| V. El tiempo es del participante | Los plazos son de 24 h reales (instante, no día); los avisos usan `Clock`. |
| VI. Los cinco tabs no se tocan sin autorización | Cambian Comunidad y el chat (autorizado el 30/11) y Administración (la bandeja; **confirmar**). **No se toca Yo.** |

## Backend

### Migración (una sola, aditiva)

```sql
-- V201__denunciar_y_bloquear.sql  (número a confirmar al fusionar)
CREATE TYPE tipo_objetivo_denuncia AS ENUM ('PUBLICACION','COMENTARIO','MENSAJE','PERSONA');
CREATE TYPE estado_denuncia AS ENUM ('ABIERTA','RESUELTA','DESESTIMADA');

CREATE TABLE denuncias (
  id uuid PRIMARY KEY,
  formacion text NOT NULL,                              -- la del contenido o de la persona
  tipo tipo_objetivo_denuncia NOT NULL,
  objetivo_id uuid NOT NULL,                            -- publicación, comentario, mensaje o usuario
  conversacion_id uuid NULL,
  autor_objetivo_id uuid NULL REFERENCES usuarios(id) ON DELETE CASCADE,  -- el denunciado
  copia_texto text NULL,                                -- hasta 1.000 caracteres
  copia_media_ruta text NULL,
  copia_contexto jsonb NULL,                            -- los 5 mensajes anteriores (solo MENSAJE)
  prioridad smallint NOT NULL DEFAULT 1,                -- 0 alta, 1 normal
  estado estado_denuncia NOT NULL DEFAULT 'ABIERTA',
  accion text NULL,                                     -- OCULTAR | ELIMINAR | SUSPENDER | DESESTIMAR | YA_OCULTO | CUENTA_SUSPENDIDA
  creada_en timestamptz NOT NULL,
  vence_en timestamptz NOT NULL,
  recordada_mitad_en timestamptz NULL,
  recordada_vence_en timestamptz NULL,
  resuelta_en timestamptz NULL,
  resuelta_por uuid NULL REFERENCES usuarios(id) ON DELETE SET NULL,
  ocultada_sola boolean NOT NULL DEFAULT false,
  revisada_por_persona boolean NOT NULL DEFAULT false   -- true tras restaurar: no se vuelve a ocultar sola
);
CREATE UNIQUE INDEX denuncias_caso_abierto_uk ON denuncias (tipo, objetivo_id) WHERE estado = 'ABIERTA';
CREATE INDEX denuncias_bandeja_idx ON denuncias (estado, prioridad, vence_en);

CREATE TABLE denunciantes_de_caso (
  id uuid PRIMARY KEY,
  denuncia_id uuid NOT NULL REFERENCES denuncias(id) ON DELETE CASCADE,
  denunciante_id uuid NULL REFERENCES usuarios(id) ON DELETE SET NULL, -- NULL si borró su cuenta
  motivo text NOT NULL,
  detalle text NULL,
  peso smallint NOT NULL DEFAULT 1,
  creada_en timestamptz NOT NULL
);
-- «una por persona»: índice único; con denunciante NULL (cuenta borrada) Postgres no choca entre varios
CREATE UNIQUE INDEX denunciantes_uno_por_caso_uk ON denunciantes_de_caso (denuncia_id, denunciante_id);

CREATE TABLE bloqueos_de_personas (
  bloqueador_id uuid NOT NULL REFERENCES usuarios(id) ON DELETE CASCADE,
  bloqueado_id  uuid NOT NULL REFERENCES usuarios(id) ON DELETE CASCADE,
  tipo text NOT NULL DEFAULT 'BLOQUEO',                 -- BLOQUEO | SILENCIO
  creado_en timestamptz NOT NULL,
  PRIMARY KEY (bloqueador_id, bloqueado_id, tipo),
  CHECK (bloqueador_id <> bloqueado_id)
);
CREATE INDEX bloqueos_bloqueado_idx ON bloqueos_de_personas (bloqueado_id);

CREATE TABLE aceptaciones_de_normas (
  usuario_id uuid NOT NULL REFERENCES usuarios(id) ON DELETE CASCADE,
  version smallint NOT NULL,
  aceptada_en timestamptz NOT NULL,
  PRIMARY KEY (usuario_id, version)
);
```

Notas:
- El estado `EN_PAUSA` de un bloqueo **no se guarda**: se calcula al leer (el bloqueo existe, pero la relación protegida lo suspende). Así no hay que tocar nada cuando cambia el mentor.
- Cuenta del denunciante eliminada → `denunciante_id = NULL` y el caso sigue contando. Cuenta del denunciado eliminada → el caso se borra con ella (`ON DELETE CASCADE`). Los dos se enganchan en `BorradoDeDatosDeCuenta`.
- No se edita ninguna migración aplicada.

### Módulo nuevo `moderacion` (puertos y servicios)

| Pieza | Responsabilidad |
|---|---|
| `DenunciarUseCase` / `DenunciaService` | Valida visibilidad (puertos `api` de `community` y `chat`), crea o suma al caso (`INSERT ... ON CONFLICT`), copia el contenido, cuenta personas distintas con peso y, solo si el mecanismo automático está encendido (configurable; apagado por decisión del dueño), oculta al llegar a la cantidad configurada. Idempotente y con dos llamadas concurrentes probadas (una sola fila, un solo caso). |
| `BandejaDeDenunciasUseCase` | Lista y detalle para `HANDLE_REPORTS`, con el filtro de exclusión (denunciado y denunciante fuera). |
| `ResolverDenunciaUseCase` | `OCULTAR`, `ELIMINAR`, `SUSPENDER`, `DESESTIMAR`; delega en `OcultarPublicacionUseCase`, `OcultarComentarioUseCase`, un nuevo `OcultarMensajeUseCase` de `chat` y el caso de uso de suspender de `users`. |
| `BloqueosService` | Crear, quitar y listar; valida relación protegida con los finders de `community` y `users`; calcula `EN_PAUSA`. Expone un puerto `api` **`PersonasOcultasParaFinder`** que devuelve el conjunto de ids que quien mira no debe ver (bloqueados activos). |
| `NormasDeLaComunidadService` | Versión vigente (constante + endpoint), aceptación, y la comprobación `exigirAceptacion` (apagada por interruptor). |
| `FiltroDeLenguaje` | Normaliza el texto y compara palabra completa contra la lista de la configuración del entorno (`renaser.moderacion.palabras`; el repositorio es público y la lista no vive en él). Lo llaman `PublicacionMuroService.publicar/editar`, `ComentarioMuroService`, `MensajeService.enviar` (solo tipos CELULA, DIRECTA y GLOBAL) y el sobrenombre. |
| `RecordatoriosDeDenuncias` | Programador cada 15 min (zona del servidor, instante absoluto; regla 02): avisa a la mitad y al vencer, una vez, marcando `recordada_*_en`. |

Cambios en módulos existentes (los mínimos):

1. **community**: `SinCuentasCerradas` pasa a `SinOcultosParaQuienMira` (cuentas cerradas **y** bloqueados o silenciados), con la misma paginación que salta. Aplica a feed, `/mine`, `/latest-author`, comentarios, reacciones. Nuevo puerto `api` `ContenidoDelMuroFinder` (existe, formación, autor, oculto, texto) y `OcultadorDelMuro` (ocultar por moderación y restaurar, marcando `revisada_por_persona`).
2. **chat**: `MensajesParaMostrar` sustituye texto y media de un mensaje de bloqueado por «Mensaje de una persona que bloqueaste» (tipo TEXT, `bloqueado: true`) **en el servidor**; `ConversacionService.listar` oculta los 1 a 1 con un bloqueado; `MensajeService.enviar` guarda el mensaje de quien fue bloqueado pero no cuenta no leído ni empuja aviso al bloqueador (`AvisosDeMensajesService`); nuevo `OcultarMensajeUseCase` (pone `oculto = true`; `MensajeResponse` lo expone con la leyenda «Mensaje oculto por moderación»); `MiembroController` y `ParticipantesDelChatController` excluyen bloqueados y marcan «bloqueado: true» en la lista del grupo.
3. **notifications**: tipos `DENUNCIA_NUEVA`, `DENUNCIA_RECORDATORIO`, `DENUNCIA_RESUELTA`, `CONTENIDO_OCULTADO` con caducidad y prioridad; ninguno lleva nombre del denunciante.
4. **shared**: permiso `HANDLE_REPORTS`; tope configurable de denuncias por día y por cuenta; claves de funcionalidad `comunidad.denuncias`, `comunidad.bloqueos`, `comunidad.normas.exigir` (esta última apagada hasta que la app nueva esté en las tiendas).
5. **users**: `BorradoDeDatosDeCuenta` limpia lo nuevo; ya tiene cuentas suspendidas en `UserSummary`.

### Endpoints (todos con `@RequiresPermission` y `@Funcionalidad`; errores 4xx con `codigo` y motivo en tuteo)

| Método y ruta | Permiso | Resultado |
|---|---|---|
| `POST /api/v1/reports` `{tipo, objetivoId, conversacionId?, motivo, detalle?}` | `USE_APP` | 201 `{estado:"enviada"}`; 200 `{yaDenunciada:true}`; 404 no visible; 429 tope; 400 denunciarse a sí mismo o al programa |
| `GET /api/v1/reports/mine/status?tipo=&objetivoId=` | `USE_APP` | `{denunciada:boolean}` (para «Ya la denunciaste») |
| `GET /api/v1/admin/reports?estado=&formacion=&cursor=` | `HANDLE_REPORTS` | lista con prioridad, plazo y contador; sin denunciantes |
| `GET /api/v1/admin/reports/{id}` | `HANDLE_REPORTS` | detalle con copia y contexto |
| `POST /api/v1/admin/reports/{id}/resolve` `{accion, nota?}` | `HANDLE_REPORTS` | 200; aviso al denunciante y al autor si se ocultó |
| `PUT /api/v1/me/blocks/{userId}` `{tipo}` / `DELETE /api/v1/me/blocks/{userId}?tipo=` | `USE_APP` | 204; 409 `RELACION_PROTEGIDA`; idempotente |
| `GET /api/v1/me/blocks` | `USE_APP` | lista con `estado: ACTIVO\|EN_PAUSA\|SILENCIADA` |
| `GET /api/v1/community/rules` | `USE_APP` | `{version, texto, correo, plazoHoras}` y `{aceptada:boolean}` |
| `POST /api/v1/community/rules/accept` `{version}` | `USE_APP` | 204, idempotente |

Códigos nuevos: `YA_DENUNCIADA`, `RELACION_PROTEGIDA`, `CONTENIDO_NO_PERMITIDO`, `NORMAS_SIN_ACEPTAR`, `TOPE_DE_DENUNCIAS`.

### Reglas de enrutamiento de quién atiende (FR-017, FR-032)

Una consulta de la bandeja filtra: `autor_objetivo_id <> :yo` y que `:yo` no esté entre los denunciantes. Los recordatorios y el aviso de caso nuevo salen a los moderadores activos (ADMIN y ALCHEMIST) menos esos dos. Si la lista queda vacía, a `IT_SUPPORT`. El mentor, la guía y el líder **no** tienen el permiso `HANDLE_REPORTS`; si el dueño elige que el líder lo vea (decisión 1), se agrega un permiso de solo lectura `VIEW_REPORTS` acotado a su formación con `AlcanceDeFormacionFinder`.

### Relación protegida

`RelacionProtegidaFinder` (interno de `moderacion`) responde `protegida(bloqueador, bloqueado)` con: `MentorVigenteFinder` y `AcompanamientoFinder` (mentor o guía vigente del grupo y sus aprendices vigentes), `GruposDelPersonalFinder` (líder de la formación y sus mentores), y los roles ADMIN, ALCHEMIST e IT_SUPPORT. Se llama al crear el bloqueo (409) y al leer (para calcular `EN_PAUSA` y no filtrar).

## App

### Pantallas, hojas y textos exactos

Todo en `src/features/moderacion/` (módulo nuevo: `api/`, `components/`, `hooks/`, `utils/`, `types/`), más los puntos de entrada en `community` y `chat`.

**«…» en la publicación y el comentario** (`TarjetaPublicacionMuro.tsx`, `PublicacionAbierta.tsx`): hoy solo moderadores. Pasa a todos con `accessibilityLabel="Más opciones"`; para una persona sin permiso de moderar, la hoja (`HojaDeAcciones`, hermana de `HojaDeModeracionDelMuro`) muestra:
- «Denunciar publicación» / «Denunciar comentario»
- «Bloquear a {nombre}» (o «Silenciar publicaciones de {nombre}» si es relación protegida)
- «Cancelar»
Los moderadores ven además sus filas actuales. En lo propio no sale nada nuevo.

**Hoja «Denunciar»** (título «¿Por qué quieres denunciar esto?»): lista de motivos con los textos de FR-002; el detalle: campo «Cuéntanos más (opcional)» con contador de 500; botón «Enviar denuncia» (se apaga mientras viaja: «Enviando…»). En mensajes, la línea previa: «Se enviarán este mensaje y los 5 anteriores a Administración para revisarlos.» Éxito: «Gracias por avisarnos. Revisaremos esto en las próximas 24 horas y la persona no sabrá que fuiste tú.» con «Listo» y «Bloquear a {nombre}». Ya denunciada: «Ya la denunciaste. La estamos revisando.» Sin conexión: «Necesitas conexión para enviar la denuncia. Tu texto se guarda.» Tope: «Hoy ya enviaste muchas denuncias. Si es urgente, escribe a renaserlab@gmail.com.» Motivo «Me preocupa su seguridad»: tras enviar, línea extra «Si hay un riesgo ahora, llama al 113 (opción 5, salud mental) o al 105 (Policía).» [confirmar números con el dueño antes de publicar].

**Diálogo «Bloquear»** (con `Alerta` de `src/components/Alerta`): título «¿Bloquear a {nombre}?», texto «No verás sus publicaciones, comentarios ni mensajes, y no podrá escribirte. No se enterará. Puedes deshacerlo en Normas y contacto → Personas bloqueadas.», botones «Bloquear» (rojo) y «Cancelar». Relación protegida: título «Esta persona te acompaña», texto «No se puede bloquear del todo porque te acompaña en el programa. Puedes silenciar sus publicaciones o denunciarla.», botones «Silenciar publicaciones», «Denunciar», «Cancelar».

**Menú del mensaje** (`MenuDelMensaje.tsx`): `opcionesDelMensaje` suma `'denunciar'` solo si el mensaje es de otra persona (no del programa, no mío) → «Denunciar mensaje». Burbuja de bloqueado (`BurbujaDeMensaje.tsx`): «Mensaje de una persona que bloqueaste» con «Ver mensaje»; el servidor no manda el contenido, así que «Ver mensaje» pide ese mensaje suelto con `?verBloqueado=true` y solo vale para ese pedido (no se guarda en el teléfono). Oculto por moderación: «Mensaje oculto por moderación».

**Info del chat y fila de integrante** (`InfoDelChat.tsx`, `FilaIntegrante.tsx`): al tocar a una persona, «Denunciar a esta persona» y «Bloquear». En un integrante bloqueado: marca «Bloqueado».

**Menú de Comunidad**: dos entradas nuevas, «Normas y contacto» (texto de las normas, correo `renaserlab@gmail.com` con «Escribir a soporte» que abre el chat de soporte, y enlace a «Personas bloqueadas») y «Personas bloqueadas» (lista con avatar, nombre y «Desbloquear»; en pausa: «En pausa: te acompaña en el programa»). Vacío: «No tienes personas bloqueadas.» Sin hueco en blanco ante ningún rol ni estado.

**Hoja «Antes de participar»** (`HojaDeNormas`): título «Normas de la comunidad», cuerpo con los 7 puntos de abajo, botones «Acepto las normas» y «Ahora no». La dispara cualquier «Publicar», «Comentar» o «Enviar» (no en soporte ni en SER); al aceptar, la acción continúa con lo escrito. Se guarda local por cuenta y versión y en el servidor.

**Texto de las normas, versión 1** (para revisión del dueño):

> En Renaser nos acompañamos para crecer. Para que esto sea seguro:
> 1. Trata a las demás personas con respeto. No se permiten insultos, burlas ni acoso.
> 2. No publiques contenido sexual, desnudos ni violencia.
> 3. No amenaces ni compartas datos privados de otras personas sin su permiso.
> 4. No uses la comunidad para vender, hacer spam ni promocionar cosas ajenas al programa.
> 5. Esta app es para mayores de 18 años.
> 6. Si ves algo que no cumple estas normas, denúncialo desde el menú «…». Revisamos las denuncias en un máximo de 24 horas y no mostraremos tu nombre a la otra persona.
> 7. Si no se cumplen, podemos ocultar el contenido y suspender la cuenta. Puedes bloquear a quien te incomode. Escríbenos a renaserlab@gmail.com.

**Administración → «Denuncias»** (`DenunciasAdminScreen.tsx`, entrada junto a «Publicaciones ocultas» en `AdminScreen.tsx` y `MasOpcionesScreen.tsx`): filtros «Abiertas», «Resueltas», chips de formación; cada fila: tipo, motivo principal, «3 personas», «Vence en 18 h» (rojo si ya venció), formación. Detalle: copia del contenido, foto, motivos con su cantidad, y acciones «Ocultar», «Eliminar para siempre» (solo publicación oculta), «Suspender a la persona», «Desestimar». Sin lista de denunciantes en ningún texto.

**Avisos de la bandeja**: «Hay una denuncia nueva por revisar ({formación}).», «Una denuncia sigue sin atender y vence pronto.», al denunciante «Revisamos tu denuncia y tomamos medidas.» / «Revisamos tu denuncia y no encontramos que incumpla las normas. Gracias por avisar.», al autor «Un moderador ocultó tu publicación porque no cumple las normas de la comunidad.» (igual para comentario y mensaje).

### Lógica (puras, con pruebas) y datos

`utils/motivosDeDenuncia.ts` (lista cerrada y textos), `utils/reglasDeBloqueo.ts` (qué ofrecer según relación protegida y rol), `utils/normasAceptadas.ts` (versión por cuenta, ilegible = sin aceptar), `hooks/useDenunciar.ts` y `useBloqueos.ts` (un toque, un pedido; lectura vieja no pisa a la nueva), `api/moderacionApi.ts` con esquemas Zod tolerantes. Al bloquear con éxito: se invalida y borra de las copias sin red (`lecturasGuardadas.ts`, `almacen.ts`) el Muro y las conversaciones con esa persona, y se relee.

### Compatibilidad con la app instalada

Todo lo que cambia en respuestas existentes es aditivo (`bloqueado`, `oculto`). Un mensaje de bloqueado llega como TEXT con la leyenda, para que una app vieja pinte algo razonable. Las versiones viejas no pueden denunciar ni bloquear, pero **sí obedecen** los bloqueos (el filtro es del servidor). La exigencia de aceptar normas arranca apagada (`comunidad.normas.exigir`) y se prende al estar la app nueva en las dos tiendas; las versiones viejas quedan sin la compuerta hasta ese día, lo que se avisa.

## Pruebas

**Backend** (JUnit 5 + Testcontainers), una por FR, con marca `// spec 061 FR-NNN`:
- `DenunciaServiceTest`/`DenunciaIT`: crear, repetir (200), dos concurrentes (una fila), de otra formación (404), de lo oculto, de lo propio (400), contador (FR-001…010); ocultar solo en ambos modos (configurable, apagado por omisión); restaurar y no reocultar (FR-011); tope (FR-008).
- `BandejaDeDenunciasIT`: el denunciado y el denunciante no la ven; sin nombres en ninguna respuesta (SC-002); 403 de TRAINEE, MENTOR y MENTOR_LEAD y de una cuenta suspendida; Soporte TI cuando no hay otro (FR-015…017, FR-032, FR-036).
- `ResolverDenunciaIT`: cada acción, avisos al denunciante y al autor, `CUENTA_SUSPENDIDA`, `YA_OCULTO` (FR-014, FR-019).
- `BloqueosIT`: Muro, comentarios, reacciones, directorio y avisos filtrados; 1 a 1 oculto; grupo con leyenda; bloqueado no ve cambio; protegida (409) para mentor, guía, líder, ADMIN y ALCHEMIST; `EN_PAUSA` al asignar mentor; desbloqueo; borrado de cuenta (FR-021…029, SC-003, SC-004, SC-009).
- `NormasIT` e `FiltroDeLenguajeTest` (tildes, mayúsculas, repetidas, palabra completa, 422) y `ContratoRespuestasExistentesTest` para SC-010 y FR-038.
- `RecordatoriosDeDenunciasTest` con `Clock` fijo: mitad y vencimiento, una sola vez, se apaga al resolver (SC-005).
- `ArchitectureTest` y `scripts/reglas-de-codigo.test.mjs` pasan; migración prueba que Flyway aplica de cero y sobre una base con datos.

**App** (Jest): `motivosDeDenuncia`, `reglasDeBloqueo`, `normasAceptadas`, hojas y menús (render y textos), una guarda nueva `denunciarYBloquearEnTodoElUGC.test.ts` que falla si un lugar que muestra contenido de personas (Muro, comentario, mensaje, fila de integrante) no ofrece «Denunciar» (regla 10: lo repetido se vuelve prueba), más las guardas globales de tuteo, tipo oración, emojis y 48 de toque.

**Maestro** (Android, carpeta nueva `.maestro/denunciar-y-bloquear/`, `# spec 061 FR-NNN`):
1. `01-denunciar-comentario.yaml`: aprendiz denuncia un comentario y ve la confirmación.
2. `02-bloquear-en-el-muro.yaml`: bloquea y desaparece su publicación; desbloquea desde «Personas bloqueadas».
3. `03-denunciar-mensaje-de-grupo.yaml`: mantiene apretado un mensaje y denuncia.
4. `04-aprendiz-no-bloquea-a-su-mentor.yaml`: ofrece «Silenciar publicaciones».
5. `05-normas-antes-de-publicar.yaml`: la hoja aparece al primer «Publicar» y continúa.
6. `06-administracion-resuelve.yaml`: Administración oculta y desestima; el denunciante recibe el aviso.
Más los de lo relacionado: `ser-no-tapa` (la pastilla SER no debe tapar las hojas), los de Comunidad y chat existentes que toca el cambio del «…» y del menú del mensaje. **Web**: `e2e/denunciar-y-bloquear.spec.ts` (Playwright) con los pasos 1, 2 y 5 en el puerto 8081. **mobile-mcp** con capturas de los estados y roles (aprendiz, mentor, líder, Administración; Día 0; suspendido; sin señal con `sin-senal.sh`), buscando huecos en blanco. Datos con cuentas `e2e-*` de la base clonada; **nunca producción**.

## Orden de despliegue (sin romper versiones viejas)

1. **Backend primero** (CD normal): migración aditiva, endpoints nuevos, filtros de bloqueo y leyenda, filtro de lenguaje, sin la exigencia de normas. Nada cambia para la app instalada.
2. **App**: JavaScript solo. **No necesita build nativa.** En Android 136 o posterior se puede publicar con EAS Update, pero Apple y Google deben **revisar** el binario: se sube una compilación nueva a las dos tiendas (la tabla de compatibilidad de `docs/tiendas/` y la regla de no usar `eas update` sin avisar).
3. **Notas del revisor y declaración de red social**: pasan de «pendiente» a «incluido» con los pasos de prueba (FR-040).
4. Cuando la versión nueva esté en las dos tiendas y con adopción razonable, **prender `comunidad.normas.exigir`**.
5. Fusionar a `master` de la app publica la web en Vercel: avisarlo antes de pedir el «fusiona».

## Qué es solo app y qué es backend

| Solo app | Backend | Los dos |
|---|---|---|
| Hojas, menús y textos; «Personas bloqueadas» y «Normas y contacto»; limpieza de copias sin red | Migración, módulo `moderacion`, filtros en `community` y `chat`, permiso, límite, recordatorios, filtro de lenguaje, avisos | Denunciar, bloquear, normas, bandeja de Administración |

## Riesgos y cómo se cierran

- **Privacidad del chat**: solo se envía el mensaje denunciado y 5 anteriores, con aviso previo y política actualizada; Administración no recibe lectura libre de chats 1 a 1.
- **Falso sentido de bloqueo con mentor**: la app explica el porqué y ofrece silenciar y denunciar; el soporte es la salida («¿Necesitas otro mentor? Escríbele a soporte»).
- **Lista de palabras con falsos positivos**: palabra completa, lista corta y revisable sin código.
- **El plazo se cumple solo si alguien responde**: el recordatorio ayuda, pero el dueño debe nombrar quién mira la bandeja (decisión 4).

## Tareas (orden sugerido, un PR por tramo y una rama por funcionalidad)

1. Backend A: migración, `moderacion` (denunciar, bandeja, resolver, recordatorios), permiso, límite y avisos, con sus pruebas.
2. Backend B: bloqueos y filtros en `community` y `chat`, ocultar mensaje, relación protegida, normas y filtro de lenguaje, con sus pruebas.
3. App A: hoja de denuncia, menús (Muro, comentario, mensaje, integrante), `Normas y contacto`, `Personas bloqueadas`, hoja de normas.
4. App B: bandeja de Administración.
5. Flujos de Maestro, Playwright, mobile-mcp, `docs/decisiones/comunidad.md`, política de privacidad, `docs/tiendas/notas-y-declaraciones.md`, y agregar `061` a `specs/trazabilidad.json`.

**Estimado** (un desarrollador, sin contar espera de revisión de las tiendas): mínimo para aprobar ~8 días de trabajo (backend 3,5; app 3; E2E y documentos 1,5); con lo deseable (silenciar completo, fotos automáticas, cola sin conexión, advertencias) ~14 días.
