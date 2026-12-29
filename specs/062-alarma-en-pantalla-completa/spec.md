# Spec 062 — Alarma en pantalla completa

**Rama**: `062-alarma-en-pantalla-completa` (backend, solo esta spec) y `alarma-pantalla-completa` (app)

**Creada**: 2026-12-22

**Estado**: implementada en la app, sin probar en teléfono ni con Maestro

**Input**: el dueño aprobó el 22/12 el mockup `docs/mockups/alarma-pantalla-completa.html` («tal cual»). Cuando suena una alarma, el celular se enciende con una pantalla completa y sigue sonando hasta que la persona la atiende. Amplía la spec 007 (alarmas confiables), que dejaba fuera la pantalla completa. El backend no cambia.

## Por qué

Una notificación se pasa por alto. La persona programa la alarma para levantarse o para cumplir un hábito y espera que se comporte como el despertador del teléfono.

## Requisitos

- **FR-001** En Android, el aviso de un hábito con alarma y el de una acción de objetivo con hora muestran una pantalla completa que enciende el teléfono y se ve sobre la pantalla de bloqueo.
- **FR-002** La pantalla trae fecha, hora grande, dial de 24 horas con el dibujo del hábito, nombre, «Posponer 5 minutos» y «Desliza para apagar», en claro u oscuro según lo elegido en Yo (si la app aún no lo guardó, según el teléfono). «Posponer 5 minutos» y «Desliza para apagar» se ven siempre completos: si falta alto (teléfono bajo, letra grande, pantalla dividida) se achica lo de arriba.
- **FR-003** No existe ningún botón «Apagar». Se apaga solo deslizando. Con TalkBack, la perilla ofrece una acción de accesibilidad equivalente.
- **FR-004** La perilla sigue al dedo 1 a 1 y al soltar vuelve o llega con un resorte que parte de la velocidad del dedo y se puede volver a agarrar. Apaga si pasa el 70 % del recorrido, o el 35 % con un envión. Con «reducir movimiento» no hay resorte.
- **FR-005** Suena y vibra en bucle, con el volumen de alarma, hasta atenderla. Respeta «Cómo suena» (solo vibrar, voz, tono del hábito, con o sin vibración, tonos de temporada). Usa canales nuevos; los canales existentes no cambian.
- **FR-006** Solo el aviso de la hora es pantalla completa (desde el 2026-12-28; hasta la 1.8.1 lo era el último del día, aunque fuera de antes: FR-030). Los anteriores, las repeticiones de «Repetir» y los avisos del servidor no cambian.
- **FR-007** Varios hábitos o acciones a la misma hora son una sola pantalla («Despertar y 2 más») que al deslizar abre Entrenar.
- **FR-008** Al deslizar se abre la app en el registro, según el caso: foto, su captura; check, su hoja lista para marcar; clase, Pastilla, Audioterapia, kilómetros, texto o audio, lo suyo; acción de objetivo, su registro. Si hay que desbloquear, se pide antes.
- **FR-009** «Posponer 5 minutos» muestra «Pospuesta», la cuenta regresiva, «Vuelve a sonar a las HH:mm» y un solo botón, «Volver a la alarma». Vuelve a sonar sola a los 5 minutos aunque la app esté cerrada.
- **FR-010** Mientras está pospuesta hay una notificación silenciosa «Pospuesta, suena a las HH:mm» que abre esa pantalla.
- **FR-011** La pospuesta se cancela si el hábito o la acción se cumple, el hábito se pausa, se le quita la alarma o la persona cierra sesión.
- **FR-012** Suena hasta que la persona la desliza o la pospone. Con el teléfono solo, a los 30 minutos deja de sonar y queda una notificación normal (5 minutos hasta la 1.8.1).
- **FR-013** Con una llamada en curso, el aviso sale como notificación.
- **FR-014** Si falta el permiso de pantalla completa, al guardar o prender una alarma aparece la hoja «Que tu alarma aparezca en la pantalla» («Activar» y «Ahora no»), como mucho una vez al día. Si el permiso está concedido o la versión de Android no lo pide, no aparece nunca.
- **FR-015** Sin el permiso, el aviso sale como antes de esta spec. La app no suma ningún interruptor.
- **FR-016** Una alarma programada antes de esta versión, sin los datos nuevos, se comporta y abre como antes. Al abrir la app, las alarmas ya puestas reciben los datos.
- **FR-017** La app habla con el teléfono por una sola interfaz. En un iPhone anterior a iOS 26 todo sigue con notificación. La implementación de iOS 26 es FR-019 a FR-024.
- **FR-018** El manifiesto declara `USE_FULL_SCREEN_INTENT` y, desde el 2026-12-24, `SYSTEM_ALERT_WINDOW`, solo para abrir la pantalla de la alarma (FR-027). La app no dibuja ninguna ventana sobre otras apps.

### iPhone (iOS 26 o más, AlarmKit)

- **FR-019** El aviso de la hora de cada hábito con alarma y de cada acción de objetivo con hora es una alarma de AlarmKit. Varios a la misma hora son una sola («Despertar y 2 más»). Se pospone 5 minutos; al apagar se abre la app en el registro (o en Entrenar si son varios). La pantalla y sus botones son de Apple: no hay deslizador, dial ni pantalla «Pospuesta» (FR-002 a FR-004, FR-009 y FR-010 son de Android).
- **FR-020** Nada suena dos veces: el aviso que pasa a AlarmKit deja de estar como notificación, y solo después de que el sistema acepta la alarma. Los avisos anteriores y los de «Repetir» siguen como notificación.
- **FR-021** La hoja «Que tu alarma aparezca en la pantalla» sale solo si iOS todavía no preguntó (`notDetermined`). Negado, no se insiste.
- **FR-022** Sin permiso, o si la persona pidió no oír sonido, el aviso es una notificación como antes. Si el permiso se quita, las notificaciones vuelven.
- **FR-023** La alarma se cancela o se rehace cuando se cumple, se pausa, cambia la hora o el tono, se apaga la alarma o se cierra sesión.
- **FR-024** La app declara `NSAlarmKitUsageDescription` y no suma otro destino de Xcode: solo la alerta, sin cuenta regresiva. Suena el tono elegido; si el archivo no está, o en iOS 26.0, el del sistema.

### Tono de fábrica (decisión del dueño, 23/12/2026)

- **FR-025** Quien nunca eligió un tono escucha «Nuevo día» en hábitos, eventos y acciones; las alarmas ya puestas pasan a él al abrir la app.
- **FR-026** Amanecer, Marimba, Campanas y Kalimba ya no se ofrecen. A quien eligió uno le sigue sonando y lo sigue viendo marcado.

### Se abre sola con el teléfono en uso (pedido del dueño, 2026-12-24)

- **FR-027** En Android, apenas suena, la pantalla de la alarma se abre sola y encima de lo que la persona esté haciendo: con el teléfono bloqueado, dentro de Renaser y, con el permiso «Mostrar sobre otras apps», en cualquier otra app. Sin ese permiso, en otra app sale como aviso flotante, y al entrar a Renaser se abre la pantalla de la alarma que siga sonando. El permiso se pide en la puerta de FR-029.
- **FR-028** Si suena otra alarma con la pantalla abierta, pasa a esa. Al apagar una, se atiende la que siga sonando antes de abrir la app.
- **FR-029** En Android, cada vez que se abre la app (o se vuelve tras media hora fuera), si falta un permiso de las alarmas sale la pantalla «Activa tus alarmas»: notificaciones, alarmas y recordatorios, notificaciones en pantalla completa y mostrar sobre otras apps. Aparece con sesión y registro terminados. «Ahora no» vale solo esa vez. Con todos dados, la app sigue sola y programa lo que faltaba. No se pide lo que el teléfono no permite (Android Go) o cuyo ajuste no existe. Reemplaza en Android a la hoja de FR-014. En iPhone no aplica.

### Antes de la hora, recordatorio; a la hora, alarma (pedido del dueño probando la 1.8.1 en su teléfono, 2026-12-28)

- **FR-030** Un aviso de antes de la hora es una notificación común con el nombre de lo que toca («En 30 min: Jugo verde», «Te toca a las 07:30.»): suena una vez con la campana corta y no abre ninguna pantalla. Varios a la vez son uno que los nombra («En 30 min: Jugo verde y 2 más»). Quien eligió algún aviso de antes tiene, además, la alarma a la hora, y el Horario lo dice. Vale para hábitos y acciones de objetivos, y para las alarmas ya puestas, que se rehacen al abrir la app. Lo que se guarda en el servidor sigue siendo lo que la persona eligió.
- **FR-031** Cumplido el hábito o la acción antes de su hora, hoy no sale ni el recordatorio ni la alarma, también sin señal. Mañana suenan normal.
- **FR-032** Apagar la alarma no es cumplir: al deslizar queda un aviso callado, «Te falta registrar: Jugo verde», que lleva al registro. Se va solo al cumplirlo, al cerrar sesión o al día siguiente. El recordatorio de antes de lo mismo se quita.
- **FR-033** «Activa tus alarmas» (FR-029) sale solo si el teléfono dice dos veces seguidas que falta un permiso. Si la persona ya fue al ajuste y el teléfono sigue diciendo que falta, puede tocar «Ya lo activé»: no se le vuelve a pedir, salvo que el sistema llegue a verlo activo y después no.

### No se queda muda al tocar el volumen (error que encontró el dueño, 2026-12-29)

- **FR-034** En Android, con la pantalla de la alarma abierta, los botones de volumen mueven el volumen de alarma. Si está en 0 o casi, la pantalla lo dice («Tu volumen de alarma está en 0. Súbelo con los botones.»). Si la alarma se calló sin que la persona la atendiera (se abrió en 0, o Android la calló al apretar un botón de volumen), vuelve a sonar al segundo.

## Casos de borde

- «No molestar» con las alarmas silenciadas y el teléfono bloqueado: Android no deja abrir la pantalla. En uso, se abre con el aviso de volumen en 0 y suena al recuperarlo.
- Teléfono desbloqueado y en uso: Android muestra un aviso flotante en vez de la pantalla; al tocarlo se abre la pantalla.
- Reiniciar el teléfono dentro de los 5 minutos de una pospuesta: la pospuesta se pierde.

## Lo que no cubre

- En iPhone, la pantalla propia y la cuenta regresiva (piden una extensión de widget).
- Eventos, clases, el Código Renaser, el repaso del domingo, el recordatorio diario de acciones y los avisos del servidor.
- Elegir cuántos minutos posponer.
- Silenciar con los botones de volumen.
- La declaración de `USE_FULL_SCREEN_INTENT` en Play Console: la hace el dueño antes de publicar.

## Cómo se comprueba

Jest en la app (marcas `// spec 062 FR-NNN`) y los flujos `.maestro/alarma-pantalla/`. FR-001, FR-004, FR-005, FR-009, FR-012 y FR-013 son de código nativo: se comprueban en el emulador y en un teléfono. En iPhone, el Swift no lo compila Jest: se comprueba en un iPhone con iOS 26. FR-001 a FR-024 no están en `specs/trazabilidad.json`: se agrega cuando los flujos hayan corrido.
