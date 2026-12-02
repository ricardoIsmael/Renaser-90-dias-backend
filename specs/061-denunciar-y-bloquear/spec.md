# Spec 061 — Denunciar y bloquear

**Rama**: `061-denunciar-y-bloquear` (backend y app)

**Creada**: 2026-11-30

**Estado**: Backend mínimo implementado en la rama (sin push; pruebas pendientes de correr); la app va aparte

**Input**: la norma 1.2 de la App Store (contenido generado por usuarios) y la política de Contenido Generado por Usuarios de Google Play, que la spec 060 dejó «pendiente de la autorización del dueño» (patrón `APPLE-1.2-UGC-24H-ACTION`). El dueño autorizó el 30/11 tocar Comunidad, el chat y el backend para esto (anotar en `docs/decisiones/comunidad.md` al implementar). Propuesta de partida de la 060: «Denunciar a Administración», bandeja para Administración y el Alquimista, ocultar solo con 3 denuncias y bloquear personas.

## Por qué

Renaser tiene Muro con fotos, comentarios, reacciones, chats de grupo, chats 1 a 1 y perfiles con foto. Es contenido de personas. Lo que existe hoy (verificado en el código):

- Administración y el Alquimista (`MODERATE_WALL`) pueden ocultar, restaurar y eliminar publicaciones y ocultar comentarios (`WallController.java` L115–L145, `WallCommentController.java` L98, `PublicacionMuroService.ocultar` L231); el autor puede ocultar lo suyo.
- El mensaje de chat tiene las columnas `oculto` y `eliminado_en` (V1, tabla `mensajes`), pero **ningún endpoint las usa para moderar**: no hay forma de ocultar un mensaje de un grupo.
- Las publicaciones de cuentas cerradas ya se filtran de la lista (`SinCuentasCerradas`, `PublicacionMuroService.paginaSinCuentasCerradas` L437).
- Hay un solo modo de bloqueo: la suspensión de cuenta por Administración.
- **No existe** ninguna forma de que una persona denuncie algo, bloquee a otra, ni de aceptar unas normas de uso antes de publicar. Tampoco hay filtro de texto.
- El correo de contacto publicado (`renaserlab@gmail.com`, `CORREO_DE_CONTACTO` en la app) está en la política y en las páginas públicas, pero no dentro de Comunidad.
- La app es solo para mayores de 18 (decisión del 06/10, `EDAD_MINIMA = 18`).

## Lo que exigen las tiendas

Verificado en las normas oficiales el 30/11/2026.

| Exigencia | Apple 1.2 (App Review Guidelines) | Google Play (Contenido generado por usuarios) | Mínimo para aprobar | Deseable |
|---|---|---|---|---|
| Aceptar términos antes de crear contenido | Implícito en «términos de servicio y normas de la comunidad» | Sí: «aceptar los términos de uso o la política de usuario antes de crear o subir contenido» y que definan y prohíban lo objetable | Normas con aceptación previa | Reaceptar por versión |
| Filtrar lo objetable antes de publicarse | «Un método para filtrar material objetable» | Moderación «robusta, eficaz y continua» | Filtro de palabras en texto + moderación por denuncias | Revisión automática de fotos |
| Denunciar contenido | «Un mecanismo para denunciar contenido ofensivo y respuestas oportunas» | «Sistema dentro de la app para denunciar» contenido y usuarios | Denunciar publicación, comentario, mensaje y persona | Cola sin conexión |
| Bloquear a quien abusa | «La capacidad de bloquear a usuarios abusivos del servicio» | Obligatorio donde hay contacto 1 a 1 (mensajes directos) | Bloqueo de personas | Silenciar sin bloquear |
| Responder a tiempo | «Respuestas oportunas»; en la práctica, Apple revisa que se atienda en unas 24 horas | «Tomar medidas contra el contenido o los usuarios cuando corresponda»; fallar de forma continua es infracción | Plazo de 24 h con aviso interno y seguimiento | Panel de cifras |
| Contacto publicado | «Información de contacto publicada para que te encuentren fácilmente» | (lo pide Play en la ficha y la política) | Correo visible dentro de Comunidad | Chat de soporte desde la denuncia |
| Quitar el contenido que infringe | Es responsabilidad del desarrollador | Idem | Ocultar y eliminar (ya existe para el Muro; falta el chat) | Advertencias y reincidencia |

## Aclaraciones y decisiones de diseño

Son propuestas de esta spec; las marcadas **[DUEÑO]** esperan su decisión (opción recomendada primero en el plan).

- **Alcance**: publicaciones y comentarios del Muro, mensajes de chat 1 a 1 y de grupo, y personas (su foto y su perfil). Las fotos se denuncian por la publicación o el mensaje que las contiene; la foto de perfil, denunciando a la persona. El acompañante de IA (SER) queda fuera: no es contenido de personas.
- **Quién atiende** [DUEÑO]: Administración y el Alquimista, de todas las formaciones, con filtro por formación. El mentor y el líder **no** reciben denuncias (ver FR-032).
- **Anonimato**: quien denuncia no se muestra a nadie, ni a Administración. La base guarda quién fue solo para evitar duplicados y abusos; solo Soporte TI puede consultarlo por la base.
- **Bloqueo**: quien bloquea deja de ver a la otra persona y de recibir mensajes suyos; la otra persona no se entera. No es mutuo.
- **Relaciones protegidas** [DUEÑO]: un aprendiz no puede bloquear del todo a su mentor o guía vigente, a su líder, ni a Administración. Puede **silenciar** sus publicaciones y comentarios del Muro, y puede **denunciar**. El resto del programa (chat del grupo, chat 1 a 1 con el mentor, soporte, avisos) sigue.
- **Edad**: la app es de mayores de 18; una denuncia por «sospecho que es menor de edad» es de prioridad alta y no depende del plazo normal.

## Escenarios de uso y pruebas *(obligatorio)*

### Historia 1 — Denunciar una publicación o un comentario (P1)

Una persona ve en el Muro algo que no debe estar, toca los tres puntos, elige «Denunciar», dice por qué y confirma. No pasa nada visible para el autor.

**Prueba independiente**: con dos aprendices de la misma formación, A publica, B denuncia con el motivo «Acoso o insultos»; se comprueba que B ve la confirmación, que la denuncia aparece en la bandeja de Administración sin el nombre de B, y que A no recibe ningún aviso.

**Escenarios de aceptación**:

1. **Dado** una publicación o un comentario de otra persona, **cuando** toco «…», **entonces** veo «Denunciar publicación» (o «Denunciar comentario») y «Bloquear a <nombre>»; en lo mío no aparecen.
2. **Dado** la hoja de denuncia, **cuando** elijo un motivo, **entonces** puedo escribir un detalle opcional de hasta 500 caracteres y toco «Enviar denuncia».
3. **Dado** el envío correcto, **entonces** veo «Gracias por avisarnos. Revisaremos esto en las próximas 24 horas y la persona no sabrá que fuiste tú.» y la publicación sigue visible para mí.
4. **Dado** que ya denuncié esa publicación, **cuando** vuelvo a abrir «…», **entonces** dice «Ya la denunciaste» y no se puede repetir.
5. **Dado** una publicación con varias denuncias de personas distintas, **entonces** sigue visible para los demás hasta que Administración decida, y sube en la bandeja. **Decisión del dueño (30/11): nada se oculta solo por cantidad de denuncias**; el mecanismo existe, es configurable y viene apagado.
6. **Dado** una publicación que Administración ocultó y luego restaura, **entonces** no se vuelve a ocultar sola por las mismas denunciantes.

---

### Historia 2 — Denunciar un mensaje o a una persona en el chat (P1)

En un chat 1 a 1 o de grupo, mantengo apretado un mensaje de otra persona y elijo «Denunciar»; o desde la info del chat o de un integrante, «Denunciar a esta persona».

**Prueba independiente**: en un grupo de 4, denunciar un mensaje de texto y uno con foto; comprobar que Administración recibe el mensaje y los 5 anteriores como contexto, y que quien lo escribió no recibe nada.

**Escenarios de aceptación**:

1. **Dado** un mensaje de otra persona, **cuando** abro su menú, **entonces** hay «Denunciar mensaje» además de «Responder» y «Copiar»; en mis mensajes y en los del programa no aparece.
2. **Dado** que voy a denunciar un mensaje, **entonces** la hoja dice que se enviarán ese mensaje y los 5 anteriores de esa conversación a Administración para revisarlos, y la persona confirma.
3. **Dado** un integrante en la info del chat o en una lista de personas, **cuando** toco su fila, **entonces** hay «Denunciar a esta persona» y «Bloquear».
4. **Dado** una denuncia a una persona, **entonces** Administración ve su nombre, su foto actual, su formación y los motivos, no el contenido de ningún chat.
5. **Dado** un mensaje del chat de soporte, **entonces** también se puede denunciar y llega a Administración **menos** a quien lo escribió.

---

### Historia 3 — Bloquear a alguien que abusa (P1)

Desde el «…» de una publicación, la info del chat o la lista de integrantes, una persona toca «Bloquear». Deja de ver a esa persona y de recibir sus mensajes. En «Personas bloqueadas» puede deshacerlo.

**Prueba independiente**: A bloquea a B; B publica, comenta y le escribe a A; comprobar que A no ve nada, que B no ve error ni cambio, y que al desbloquear A vuelve a ver lo nuevo y lo anterior.

**Escenarios de aceptación**:

1. **Dado** «Bloquear a <nombre>», **cuando** confirmo («No verás sus publicaciones, comentarios ni mensajes, y no podrá escribirte. No se enterará.»), **entonces** el Muro deja de mostrarme sus publicaciones y comentarios y su chat 1 a 1 desaparece de mi lista.
2. **Dado** que B me escribe después de bloquearlo, **entonces** B ve su mensaje enviado normal; a mí no me llega, ni como mensaje ni como aviso.
3. **Dado** un grupo de chat donde está B, **entonces** sigo en el grupo; sus mensajes se ven como «Mensaje de una persona que bloqueaste» con «Ver mensaje» (se puede abrir de uno en uno), sin su texto ni su foto; en la lista de integrantes sigue con la marca «Bloqueado».
4. **Dado** el bloqueo, **entonces** B no sale en mi directorio ni en mis búsquedas de personas y no me llegan avisos suyos (comentarios, reacciones, menciones).
5. **Dado** «Personas bloqueadas» (en Comunidad), **cuando** toco «Desbloquear», **entonces** vuelvo a ver sus cosas; no se le avisa.
6. **Dado** que quiero bloquear a mi mentor, guía, líder o a Administración, **entonces** la app lo explica («Esta persona te acompaña en el programa, por eso no se puede bloquear del todo. Puedes silenciar sus publicaciones o denunciarla.») y ofrece «Silenciar publicaciones» y «Denunciar»; el chat con esa persona y sus avisos siguen.

---

### Historia 4 — Atender las denuncias (P1)

Administración (y el Alquimista) abren «Denuncias», ven las abiertas ordenadas por urgencia y plazo, y deciden.

**Prueba independiente**: crear 3 denuncias (una de «menor de edad», una sobre un comentario, una sobre un mensaje); comprobar el orden, el contador de plazo, las acciones y los avisos a quien denunció.

**Escenarios de aceptación**:

1. **Dado** una denuncia abierta, **cuando** Administración abre la bandeja, **entonces** ve lo denunciado (texto, foto, o mensaje con su contexto), cuántas personas lo denunciaron y por qué motivos, la formación, y «Vence en 18 h»; **no** ve quiénes denunciaron.
2. **Dado** el detalle, **cuando** elige «Ocultar», «Eliminar para siempre» (solo publicación), «Suspender a la persona» (el flujo de suspender que ya existe) o «Desestimar», **entonces** la denuncia pasa a resuelta con su acción y quién la resolvió.
3. **Dado** una denuncia resuelta, **entonces** quien la hizo recibe un aviso de la bandeja: «Revisamos tu denuncia y tomamos medidas.» o «Revisamos tu denuncia y no encontramos que incumpla las normas. Gracias por avisar.»; el contenido ocultado le llega a su autor como «Un moderador ocultó tu publicación porque no cumple las normas de la comunidad», sin decir quién denunció.
4. **Dado** una denuncia sin atender a la mitad de su plazo (12 h normal, 6 h alta) y al vencerlo (24 h, 12 h), **entonces** quienes pueden atenderla reciben un recordatorio, una sola vez cada uno.
5. **Dado** que quien administra es la persona denunciada, **entonces** esa denuncia no aparece en su bandeja ni le llega aviso; la atienden los demás moderadores.

---

### Historia 5 — Aceptar las normas antes de participar (P1)

La primera vez que alguien va a publicar, comentar o escribir en Comunidad, ve «Normas de la comunidad» y toca «Acepto las normas». Puede leerlas cuando quiera y ahí está el correo de contacto.

**Escenarios de aceptación**:

1. **Dado** una persona que no aceptó la versión vigente, **cuando** toca «Publicar», «Comentar» o «Enviar» en un chat que no sea el de soporte ni el de SER, **entonces** se abre la hoja de normas y, al aceptar, la acción sigue sola con lo que escribió.
2. **Dado** que no acepta («Ahora no»), **entonces** puede seguir leyendo todo y escribir al soporte, pero no publicar, comentar ni escribir en chats de personas.
3. **Dado** que ya aceptó la versión vigente, **entonces** no se le vuelve a pedir; si la versión sube, se pide una vez más.
4. **Dado** «Normas y contacto» en el menú de Comunidad, **entonces** se leen las normas y está el correo con «Escribir a soporte» y el chat de soporte.

---

### Historia 6 — Filtro de lo evidente (P2 para fotos, P1 para texto)

Lo que se escribe en el Muro, en comentarios y en chats de personas pasa por un filtro de lenguaje no permitido antes de guardarse.

**Escenarios de aceptación**:

1. **Dado** un texto con una palabra de la lista, **cuando** toco «Publicar» o «Enviar», **entonces** no se guarda y la app dice «Tu mensaje incluye lenguaje que no está permitido en la comunidad. Cámbialo para enviarlo.» conservando el texto.
2. **Dado** las mismas palabras escritas con otra forma (mayúsculas, tildes u otros ajustes de escritura), **entonces** también se frenan; el detalle de cómo se normaliza no se documenta aquí.
3. **Dado** una palabra normal que solo contiene por dentro letras de una prohibida (por ejemplo «análisis» o «Scunthorpe»), **entonces** pasa: se compara palabra completa.

---

### Casos límite

- **Un aprendiz y su mentor o líder**: no se bloquean del todo (FR-024). Si el bloqueo ya existía y después esa persona pasa a ser su mentor o líder, el bloqueo queda **en pausa** mientras dure la relación y se reanuda al terminar; la persona lo ve en «Personas bloqueadas» como «En pausa: te acompaña en el programa».
- **Grupo de chat con alguien bloqueado**: no sales del grupo ni lo sacas; sus mensajes se esconden solo para ti (FR-021). Si bloqueas a quien es el único otro integrante de un 1 a 1, la conversación se oculta de tu lista.
- **El denunciado es mentor o líder del denunciante**: la denuncia va solo a Administración; el mentor y el líder nunca la ven, y el aviso al denunciante no menciona a nadie.
- **El denunciado es Administración o Alquimista**: lo atienden los demás moderadores; si no queda ninguno elegible, Soporte TI.
- **Denuncias repetidas**: la misma persona sobre lo mismo = una sola (idempotente, sin error). Varias personas sobre lo mismo = un solo caso con contador.
- **Denuncias falsas o en grupo**: hay un tope configurable de denuncias nuevas por persona y día. Quien acumula denuncias desestimadas (configurable) sigue denunciando, pero Administración lo ve marcado, sin castigo automático.
- **Menores de edad**: «Sospecho que es menor de edad» es prioridad alta, vence a las 12 h y nunca se oculta sola (solo Administración decide); si hay riesgo la acción es suspender y escalar por fuera de la app. La app es de mayores de 18; si se confirma un menor, se suspende la cuenta.
- **Sin señal**: denunciar, bloquear y desbloquear necesitan conexión: la app dice «Necesitas conexión para enviar la denuncia. Tu texto se guarda.» y no deja la hoja a medias. Al bloquear con conexión, la app borra de su copia sin red las publicaciones y mensajes guardados de esa persona.
- **Web**: los mismos pasos, con la hoja y el diálogo del sistema de la app (`Alerta` propia, no el de React Native); el gesto de volver cierra la hoja.
- **Cuenta suspendida**: no puede denunciar, bloquear ni desbloquear (403 como el resto); sus publicaciones y mensajes no se ven (ya pasa con cuentas cerradas). Una denuncia contra quien luego es suspendido se resuelve sola como «Resuelta: cuenta suspendida».
- **Publicación ya oculta**: no se puede denunciar lo que no se ve. Si se oculta mientras alguien la denuncia, la denuncia se acepta y queda como «Ya estaba oculta», sin acción pendiente.
- **Contenido borrado después de denunciar**: la denuncia conserva una copia del texto (hasta 1.000 caracteres) y el motivo; la foto se ve mientras exista.
- **Cuenta eliminada**: si se elimina la cuenta de quien denunció, la denuncia sigue contando pero sin su identidad; si se elimina la de quien fue denunciado, la denuncia se borra con sus datos.
- **Cambio de formación**: una denuncia pertenece a la formación del contenido; el bloqueo sigue a la persona.
- **Toques repetidos**: un toque, un pedido; los botones se apagan mientras viaja.

## Requisitos *(obligatorio)*

Etiqueta **[M]** = mínimo para aprobar en las tiendas; **[D]** = deseable.

### Requisitos funcionales

**Denunciar**

- **FR-001** [M]: Cualquier persona con cuenta activa puede denunciar una publicación, un comentario, un mensaje de chat (1 a 1, grupo o soporte) o a una persona, que no sean suyos ni del programa.
- **FR-002** [M]: La denuncia lleva un motivo de esta lista cerrada: «Acoso o insultos», «Contenido sexual o desnudez», «Violencia o amenazas», «Spam o venta no permitida», «Comparte información privada», «Sospecho que es menor de edad», «Me preocupa su seguridad», «Otro»; y un detalle opcional de hasta 500 caracteres.
- **FR-003** [M]: El servidor solo acepta denunciar lo que la persona puede ver (misma formación, misma conversación, no oculto, cuenta no cerrada); si no, responde 404 como si no existiera.
- **FR-004** [M]: Una persona solo puede tener una denuncia por objeto; repetirla responde 200 con `yaDenunciada=true` y no suma.
- **FR-005** [M]: Varias denuncias sobre el mismo objeto forman **un solo caso** con contador de personas distintas y la lista de motivos.
- **FR-006** [M]: Al crear la denuncia se guarda una copia del texto (máx. 1.000 caracteres) y la referencia a la foto; para un mensaje, el mensaje y los 5 anteriores de su conversación, y la persona lo acepta antes de enviar.
- **FR-007** [M]: La respuesta de denunciar nunca revela si existían otras denuncias ni quién las hizo.
- **FR-008** [M]: Hay un tope configurable de denuncias nuevas por persona y día; pasado el tope, 429 con el motivo.
- **FR-009** [D]: Si una persona acumula denuncias desestimadas (cantidad y ventana configurables), sus denuncias nuevas se guardan con peso 0 y la bandeja las marca «Denunciante con denuncias desestimadas», sin nombrarla.

**Ocultar sola y moderar**

- **FR-010** [M]: Lo denunciado **deja de verlo quien lo denunció, al instante y desde el servidor** (Muro, comentarios y chat, incluso al recargar); para los demás sigue hasta que Administración decida. **Nada se oculta solo por cantidad de denuncias** (decisión del dueño del 30/11): la cantidad configurable de personas para ocultar viene en 0 = apagado, el mecanismo se deja y se prueba en ambos modos, y más denunciantes con peso solo suben el caso en la bandeja. Aun encendido, nunca se oculta sola una persona ni contenido de Administración, Alquimista, mentor o líder, ni un caso de «menor de edad».
- **FR-011** [M]: Lo ocultado por Administración (o por el mecanismo automático, si se enciende) se puede restaurar (Administración); restaurado, no vuelve a ocultarse sola por las mismas denunciantes.
- **FR-012** [M]: Se puede ocultar un mensaje de chat (por moderación, usando la columna `oculto`); a las personas del chat les aparece «Mensaje oculto por moderación». Las publicaciones y comentarios usan las acciones que ya existen.
- **FR-013** [M]: Eliminar para siempre sigue siendo solo de publicaciones ya ocultas, como hoy.
- **FR-014** [M]: Cada decisión guarda quién, cuándo y qué acción: `OCULTAR`, `ELIMINAR`, `SUSPENDER`, `DESESTIMAR`, `YA_OCULTO`, `CUENTA_SUSPENDIDA`.

**Bandeja de Administración**

- **FR-015** [M]: Administración y el Alquimista ven la bandeja «Denuncias» con las abiertas, filtrables por formación y por estado, ordenadas por prioridad (menor de edad, seguridad y contenido sexual primero) y por plazo.
- **FR-016** [M]: Cada caso muestra: qué es, copia del contenido, foto si hay, contador de personas, motivos, formación, hora de la primera denuncia y plazo. **Nunca** el nombre ni el id de quien denunció.
- **FR-017** [M]: Se ven las denuncias de todas las formaciones; un caso cuya persona denunciada es quien mira, o quien denunció, no aparece en su bandeja.
- **FR-018** [M]: El plazo de atención es de 24 horas (12 si es de prioridad alta). A la mitad y al vencer, una sola vez cada una, se avisa a quienes pueden atender y que no estén excluidos del caso.
- **FR-019** [M]: Al resolver, quien denunció recibe un aviso con uno de los dos textos de la Historia 4 (sin nombres); quien escribió el contenido solo recibe aviso si el contenido fue ocultado o eliminado por moderación.
- **FR-020** [D]: Administración puede mandar una advertencia (mensaje del programa) a la persona antes de suspender, y ve «denuncias anteriores sobre esta persona» (número y acción).

**Bloquear**

- **FR-021** [M]: Bloquear a una persona oculta a quien bloquea, en el servidor y por tanto también en la web y en versiones viejas de la app: sus publicaciones, comentarios y reacciones en el Muro; su chat 1 a 1; sus mensajes en grupos (como «Mensaje de una persona que bloqueaste», sin texto ni foto en la respuesta); su lugar en el directorio y las búsquedas; y los avisos que genere.
- **FR-022** [M]: Quien es bloqueado no se entera: puede enviar, el servidor guarda el mensaje, pero no se entrega ni se avisa a quien bloqueó; no hay respuesta distinta.
- **FR-023** [M]: El bloqueo es de una sola dirección y se deshace en «Personas bloqueadas» (menú de Comunidad); desbloquear no avisa a nadie y restaura la vista.
- **FR-024** [M]: No se puede bloquear del todo a quien tiene una relación protegida con quien bloquea: el mentor o guía vigente de su grupo, el líder de su formación, Administración, Alquimista y Soporte TI; en el mentor y el líder, tampoco a sus aprendices o mentores vigentes. La respuesta es 409 `RELACION_PROTEGIDA` con el motivo; en su lugar se puede **silenciar** (FR-025).
- **FR-025** [D]: «Silenciar publicaciones» oculta del Muro las publicaciones y los comentarios de esa persona para quien silencia, sin tocar chats ni avisos del programa.
- **FR-026** [M]: Si un bloqueo existente se vuelve relación protegida (nuevo mentor, nuevo líder), queda en pausa y se reanuda cuando termine la relación.
- **FR-027** [M]: Bloquear no saca a nadie de un grupo de chat ni cambia a quién acompaña un mentor, ni quita la visibilidad que un mentor, líder o Administración tienen por su rol.
- **FR-028** [M]: Las personas bloqueadas no suman al ranking ni lo quitan: el ranking es del programa y no cambia.
- **FR-029** [M]: Con la cuenta de quien bloquea o de quien es bloqueado eliminada, el bloqueo se borra.

**Normas, filtro y contacto**

- **FR-030** [M]: Hay una pantalla «Normas de la comunidad» (qué no se permite, qué pasa si se incumple, cómo denunciar y bloquear, el correo de contacto y el plazo de 24 horas), con versión. Crear una publicación, un comentario o un mensaje a una persona exige haber aceptado la versión vigente; el servidor lo exige solo cuando su interruptor está prendido (compatibilidad con versiones viejas de la app).
- **FR-031** [M]: «Normas y contacto» es visible en el menú de Comunidad, con el correo `renaserlab@gmail.com` y «Escribir a soporte» (el chat de soporte que ya existe).
- **FR-032** [M]: Las denuncias las atienden solo Administración y el Alquimista (y Soporte TI cuando no hay otro moderador elegible). Mentor, guía y líder **no** ven bandeja ni contador de denuncias. [DUEÑO: ver «Decisiones»]
- **FR-033** [M]: Todo texto que una persona escribe en el Muro, comentarios, mensajes a personas y su sobrenombre pasa por un filtro de lenguaje no permitido (palabra completa; la lista vive en la configuración del entorno, no en el repositorio); si coincide se rechaza con 422 `CONTENIDO_NO_PERMITIDO` y el motivo. No se aplica al chat con SER ni al soporte.
- **FR-034** [D]: Revisión automática de las fotos antes de publicarse. [sin prueba automática: fase 2, deseable; no entra en este tramo]
- **FR-035** [D]: Cola sin conexión para denunciar y bloquear.

**Permisos, formación y datos**

- **FR-036** [M]: Denunciar, bloquear, silenciar, listar bloqueados y aceptar normas piden cuenta activa (`USE_APP`); la bandeja y las acciones piden el permiso nuevo `HANDLE_REPORTS`, que tienen ADMIN, ALCHEMIST e IT_SUPPORT activos. Todo endpoint nuevo prueba el 403 de un rol sin permiso y de una cuenta suspendida.
- **FR-037** [M]: Una denuncia pertenece a la formación del contenido o de la persona denunciada, y las lecturas respetan el aislamiento por formación existente (spec 022): el mismo criterio de visibilidad, no una nueva regla.
- **FR-038** [M]: Los cambios en las respuestas existentes son solo aditivos: la app instalada, sin actualizar, sigue funcionando; un mensaje de una persona bloqueada llega a una app vieja como un mensaje de texto con la leyenda, nunca como un hueco.
- **FR-039** [M]: Todos los textos nuevos en español de Perú, con tuteo y en tipo oración, sin emojis; toques de al menos 48; las hojas respetan el gesto de volver del sistema y usan la `Alerta` propia.
- **FR-040** [M]: [sin prueba automática: es documentación y declaración de tienda, se revisa a mano] Los tres cambios de documentación y de tienda se actualizan en el mismo cambio: política de privacidad (el mensaje denunciado y sus 5 anteriores llegan a Administración), `docs/tiendas/notas-y-declaraciones.md` (secciones 1 y 4 dejan de decir «pendiente»), y notas del revisor con los pasos para probar denunciar y bloquear.

### Entidades clave

- **Caso de denuncia**: un objeto denunciado (publicación, comentario, mensaje o persona), su copia, su formación, su prioridad, su plazo y su resolución.
- **Denunciante en un caso**: quién denunció (solo en la base), con qué motivo y detalle; único por caso.
- **Bloqueo**: de quién a quién, con estado `ACTIVO` o `EN_PAUSA`.
- **Aceptación de normas**: persona, versión y fecha.

## Criterios de éxito *(obligatorio)*

- **SC-001**: Denunciar una publicación toma 3 toques desde su «…» (opción, motivo, enviar); bloquear a alguien, 2 (opción y confirmar).
- **SC-002**: Ninguna respuesta de la API a quien no es moderador, ni a quien fue denunciado, ni a Administración, contiene el id o el nombre de quien denunció (verificado por prueba sobre la bandeja, el aviso y los textos).
- **SC-003**: Tras bloquear, ninguna lectura de Muro, comentarios, chats, directorio o avisos de quien bloqueó devuelve contenido de la persona bloqueada, ni en la web (verificado por rol y por lectura).
- **SC-004**: Un aprendiz con mentor vigente no logra un bloqueo `ACTIVO` hacia su mentor, su guía ni su líder, por ningún endpoint (verificado).
- **SC-005**: Todo caso de prioridad normal tiene recordatorio a las 12 h y marca de vencido a las 24 h; los de prioridad alta, a las 6 y 12 h; el recordatorio sale una sola vez y se apaga al resolver.
- **SC-006**: Varias denuncias de personas distintas suben el caso en la bandeja de Administración (nada se oculta solo, configurable); quien denunció deja de ver lo denunciado al instante.
- **SC-007**: Un reviewer de Apple o de Google, siguiendo las notas, denuncia un comentario, bloquea a un usuario y ve que su contenido desaparece, en menos de 2 minutos, en Android, iPhone y web.
- **SC-008**: El E2E de Maestro de denunciar y bloquear corre en verde en el emulador (flujos nombrados en el plan) y la web de Playwright pasa los mismos pasos.
- **SC-009**: Con la cuenta del bloqueado o del denunciante eliminada, no queda ninguna fila con su identidad en bloqueos ni en denunciantes.
- **SC-010**: Las versiones anteriores de la app siguen funcionando contra el servidor nuevo (pruebas de contrato sobre las respuestas existentes).

## Decisiones del dueño (30/11/2026)

El dueño aprobó **todas las opciones recomendadas** (registro: D-369 en `docs/MODULOS_A_AVANZAR.md`):

1. Quién atiende: **solo Administración y Alquimista**, con la bandeja «Denuncias» dentro de Administración (junto a «Publicaciones ocultas»).
2. Mentor, guía y líder: un aprendiz **no puede bloquearlos del todo**, pero sí **silenciarlos y denunciarlos**.
3. **Nada se oculta solo por cantidad de denuncias**: más denunciantes solo suben la prioridad en la bandeja; quien denuncia deja de ver lo denunciado al instante. El mecanismo automático queda configurable y apagado.
4. Plazo de **24 h (12 h para menores de edad y seguridad)**.
5. «Personas bloqueadas» y «Normas y contacto» en el menú de Comunidad (no se toca Yo).
6. **Normas, palabras y números los aprueba el dueño**: van como datos o configuración que cambian sin migración. **Aprobado el 30/11:** el texto de las normas (los 7 puntos, con un cambio en el 6: «y no mostraremos tu nombre a la otra persona»). Las palabras también están aprobadas, pero viven en la configuración del entorno, no en el repositorio (que es público). La exigencia de aceptar normas nace apagada.

## Decisiones que esperaban al dueño (resueltas arriba)

1. Quién atiende: solo Administración y Alquimista (recomendado) / además el líder de la formación en solo lectura / el mentor también.
2. Mentor, guía y líder: «silenciar» pero no bloquear del todo (recomendado) / bloqueo total con aviso / sin restricción.
3. ~~Denuncias para ocultar sola~~ Resuelta el 30/11: nada se oculta solo (configurable, apagado).
4. Plazo de 24 h (12 h para menores y seguridad) y quién responde en fines de semana.
5. Dónde vive «Personas bloqueadas» y «Normas y contacto»: en el menú de Comunidad (recomendado, autorizado) / en Yo (cambia un tab: necesitaría autorización aparte).
6. La bandeja «Denuncias» dentro de Administración junto a «Publicaciones ocultas» (recomendado; ya autorizado en esa pantalla el 31/10, confirmar).
7. Texto exacto de las normas y la lista de palabras (ver plan; revisión del dueño).

## Lo que no cubre

- Revisión automática de fotos (FR-034) y cola sin conexión (FR-035): deseables, para una fase 2 que se avisa; no son para aprobar las tiendas.
- Un sistema de apelación para quien fue ocultado (se atiende por el soporte).
- Sanciones automáticas por reincidencia (Administración decide).
- Denunciar al acompañante de IA y su contenido.
- Cambiar la visibilidad de lo que ya ven el mentor, el líder o Administración por su rol.
- Estadísticas y panel de métricas de denuncias.
