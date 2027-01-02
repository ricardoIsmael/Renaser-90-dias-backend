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

## Criterios de éxito

- **SC-001** Los dibujos de SER dejan de pesar 5,3 MB (26 archivos): no queda ninguno en `assets/aureo/`.
- **SC-002** El movimiento dura lo mismo en una pantalla de 60 que en una de 120 cuadros por segundo.
- **SC-003** No hace falta una versión nueva en las tiendas: Skia ya está en la app desde el 2026-09-23.

## Lo que no cubre todavía

«Manos y calor» y «Espejo», dos ideas de un colega del dueño que están en el mockup: falta que el dueño decida si van y en qué pantalla. Cuando se decidan se agregan al mismo motor.
