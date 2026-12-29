# Spec 063 — Rediseño de Hoy y Yo, y la barra flotante

**Estado**: en curso (app) · **Pedida por el dueño**: 2026-12-23 · **Depende de**: 058 (Plan como ruta), 062 (alarma en pantalla completa)

**Origen**: mockups `hoy-fenix.html` (Bienvenida, Hoy, Celebración) y `hoy-jornada.html`, propuesta «Pasos» (Yo, Tu semáforo, El Método, Ajustes),
con cuatro cambios suyos: los colores de la app (no el gris ni el naranja del mockup), Áureo dorado en vez del fénix infantil y del búho, otro
resaltado en la barra, y sin círculos detrás de los íconos de Ajustes. «Mi proceso» queda sin círculos, con otro color de ícono.

## Qué cambia y qué no

Cambia cómo se ve. **Ninguna función, regla, dato, permiso ni destino se pierde**: lo que hoy se puede hacer desde Hoy, Yo, Tu semáforo, El Método y
Ajustes se sigue pudiendo hacer, en cada rol y en cada estado (sin programa, Día 0, suspendido, sin señal).

## Requisitos funcionales

- **FR-001**: la barra de pestañas es una píldora flotante, igual en las cinco pestañas; nunca tapa contenido y se sigue escondiendo al desplazar. Las listas pasan por detrás (2026-12-29): en claro
  se desvanecen; en oscuro se ven enteras y la píldora es negra, con un filo claro.
- **FR-002**: la pestaña abierta se distingue por color y por el nombre en negrita, sin punto ni fondo detrás del ícono (el punto se quitó el 2026-12-28).
- **FR-003**: Áureo dorado tiene seis gestos (reposo, saluda, escucha, piensa, habla, celebra), con gorro en la temporada de Navidad; con «reducir
  movimiento» hace cada gesto una vez en su sitio y queda en la foto (hasta la 1.8.1 era siempre foto, y en los teléfonos con las animaciones apagadas la
  app se veía plana). Solo uno se mueve por pantalla.
- **FR-004**: la Bienvenida aparece una vez al día, la primera vez que la persona abre la app en Hoy: fecha, hora, Áureo, la frase del día, «Hablar con
  SER» y «Desliza para empezar» (también se toca). No aparece al llegar desde un aviso, una alarma o un enlace, ni tapa el Código Renaser.
- **FR-005**: la cabecera de Hoy muestra Áureo, la fecha, los hábitos registrados de hoy sobre el total y el acceso al chat de SER.
- **FR-006**: la tira de la semana marca hoy y los días con todo cumplido según los datos reales; tocar un día lleva a Entrenar.
- **FR-007**: «Siguiente acción» muestra la próxima acción de hoy sin cumplir (hora, duración, eje, meta) y permite empezarla; si no hay, lo dice según
  el caso (sin acciones, todas cumplidas, aún no empieza) y ofrece el paso que corresponde.
- **FR-008**: «Mi día» reúne en mosaicos los hábitos, Mi Radar o el Código Renaser, la clase diaria y el próximo evento, cada uno con su destino de siempre;
  el que no aplica no deja hueco.
- **FR-009**: la voz de SER funciona desde Hoy y desde la Bienvenida con sus fases, el mantenimiento y las propuestas; Áureo refleja la fase.
- **FR-010**: siguen en Hoy la frase del día, el diagnóstico pendiente, el programa propio, el sobrenombre, la última evidencia del Muro, los avisos de error y sin señal.
- **FR-011**: al registrar un hábito o una acción desde Hoy, la Celebración muestra las cifras reales de hoy y vuelve a Hoy; nunca felicita por algo que
  no pasó.
- **FR-012**: Yo muestra foto o iniciales con aro, nombre, formación y rol, Coherencia, Puntos de liga y Racha, la fase con su animal, «Día N de M» (M es el
  plazo de su formación) y el semáforo de siete días; lo que no hay no se inventa.
- **FR-013**: «Mi proceso» y Ajustes son listas de íconos sin círculo de fondo, con todas las entradas que cada rol tiene hoy.
- **FR-014**: Tu semáforo muestra el rango, el porcentaje, el color con su palabra, los siete días en barras que se tocan, el detalle del día, cómo se
  calcula y las semanas cerradas; el dibujo es Áureo y su gesto acompaña el color sin burlarse.
- **FR-015**: El Método conserva sus cuatro fases, los días de cada una según la formación, sus textos y el animal que Administración haya configurado.
- **FR-016**: las ilustraciones de las fases comparten el estilo de Áureo; si Administración puso su propia imagen, manda la suya.
- **FR-018** (pedido del dueño, 2026-12-28): cada gesto de Áureo sale por algo que pasa. En la Bienvenida saluda y después celebra si ayer se cumplió todo,
  o piensa si hoy no hay acciones armadas; en Hoy saluda al entrar y celebra al cumplir; en Plan piensa si falta armar la semana y celebra al cumplir una
  acción; en el 80/20 piensa.
- **FR-019** (igual pedido): Hoy, Plan y Entrenar entran escalonados una sola vez por apertura de la app, nunca al volver a la pestaña ni al refrescar, y el
  contenido se ve aunque la animación no corra.
- **FR-017**: todo funciona en claro y oscuro, de 320 dp a tableta y con letra 1,3, sin texto cortado, y cada control mide al menos 44–48 dp.

## Lo que no cubre

Nuevos datos del servidor, cambios de reglas del semáforo o de la coherencia, y los paneles de mentor, líder y Administración (salvo la barra).

## Criterios de éxito

- **SC-001**: ninguna entrada, destino ni aviso que existía el 2026-12-22 en Hoy, Yo, Tu semáforo, El Método o Ajustes falta después del rediseño.
- **SC-002**: los flujos de Maestro que tocan estas pantallas pasan en el emulador.
