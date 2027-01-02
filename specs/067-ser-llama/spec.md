# Spec 067 — SER es «Llama»

**Pedido del dueño (2027-01-02):** «me gustaría que SER no tenga ese diseño […] el tema de la animación y el movimiento […] aquí en SER lo siento forzado y que no va; quiero premium y conseguir
esa soltura». De tres propuestas eligió una: «me quedo con Llama, pásalo a la app con Skia + Reanimated». Mockup: «Propuestas del nuevo SER».

Reemplaza el dibujo de la spec 063 (FR-003, «Áureo dorado»). Lo demás de la 063 sigue igual: dónde aparece SER, qué gesto hace y por qué.

## Qué cambia

- **FR-001** En toda la app SER es «Llama»: el cuerpo entero es una llama, con pocas piezas planas, sin degradados ni plumas sueltas. No queda ninguna pantalla con el dibujo anterior.
- **FR-002** SER se mueve con resortes calculados en el momento, no con una grabación. Al cambiar de gesto sigue desde la pose en la que está: ninguna parte salta de lugar.
- **FR-003** Conserva sus siete gestos: llega, reposo, saluda, escucha, piensa, habla y celebra. Escuchar, pensar y hablar se sostienen mientras dure la voz.
- **FR-004** La llama, la cola y la punta de las alas llegan después que el cuerpo; al saltar se agacha antes y se aplasta al caer.
- **FR-005** En reposo respira, parpadea y mira a los lados por su cuenta.
- **FR-006** En la temporada de Navidad lleva gorro, también en la foto fija.
- **FR-007** Con «reducir movimiento» hace cada gesto una vez y se queda en la foto fija.
- **FR-008** Donde es chico o ya hay otro vivo va la foto fija. Nunca queda un hueco: la foto está hasta que el dibujo vivo aparece, y también si el teléfono no pudiera dibujarlo.
- **FR-009** Fuera de la vista (otra pestaña, app en segundo plano) deja de dibujarse.
- **FR-010** El ala levantada no tapa los ojos, y el salto y el saludo no salen cortados.
- **FR-012** Las celebraciones de Plan (los 12 videos del cierre de semana y del fin del programa) muestran a «Llama», con la misma escena, duración y música.
- **FR-011** En la web SER es el mismo y se mueve igual.

## Las manos y el espejo

Pedido del dueño (2027-01-02), con la idea de un colega: «que la gente ponga sus manos y les genere calor», «también un espejo»; y después: «aplica las animaciones de las manos y el espejo en el
muñeco». Van en la Bienvenida de Hoy, donde SER sale grande.

- **FR-013** Con las manos quietas sobre SER, el calor sube: las mira, cierra los ojos, abre las alas, su llama crece, brilla y suelta brasas, y el teléfono late más rápido mientras más calor. Con
  dos manos sube antes. Al soltar se enfría de a pocos.
- **FR-014** Si el dedo se mueve, SER es un espejo: copia el movimiento; con dos dedos, cada uno levanta un ala.
- **FR-015** Un toque corto sigue saludando. Con la voz abierta o con «reducir movimiento» solo queda el toque. Una línea debajo de SER invita a poner las manos y dice lo que va pasando.

Un teléfono no se calienta a pedido: el calor es luz, movimiento y latido, y así se lo cuenta al dueño.

- **FR-016** (pedido del dueño, 2027-01-02) Plan no dibuja el SER flotante: se entra por el globo de la cabecera, como en las demás pestañas.

## Criterios de éxito

- **SC-001** Los dibujos de SER dejan de pesar 5,3 MB (26 archivos): no queda ninguno en `assets/aureo/`.
- **SC-002** El movimiento dura lo mismo en una pantalla de 60 que en una de 120 cuadros por segundo.
- **SC-003** No hace falta una versión nueva en las tiendas: Skia ya está en la app desde el 2026-09-23.

## Lo que no cubre todavía

El espejo del ánimo («¿Cómo llegas?»: cansado, preocupado, tranquilo, con todo), que está en el mockup: pide botones nuevos en la Bienvenida y falta que el dueño los vea ahí.
