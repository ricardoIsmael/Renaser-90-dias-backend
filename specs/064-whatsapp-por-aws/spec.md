# Spec 064 — WhatsApp también por AWS (End User Messaging Social)

**Input**: pedido del dueño (2026-12-24): ya no tiene YCloud y quiere mandar por AWS los códigos de verificación por WhatsApp. Solo backend (rama
`064-whatsapp-por-aws`). Decisión: D-374. Los pasos en AWS y Meta: `docs/WHATSAPP_POR_AWS.md`.

## Requisitos

- **FR-001**: La propiedad `renaser.whatsapp.proveedor` (`WHATSAPP_PROVEEDOR`) elige un solo adaptador del puerto `EnvioDeWhatsAppPort`: `ycloud` (por defecto,
  nada cambia) o `aws`.
- **FR-002**: Con `aws`, cada mensaje sale por `SendWhatsAppMessage` con el id del número de AWS (`WHATSAPP_AWS_NUMERO_ID`) y la versión de la API de Meta
  (`WHATSAPP_AWS_META_API_VERSION`, por defecto `v23.0`), en la región del servidor. No hay claves en la configuración: valen las del rol de la instancia.
- **FR-003**: El mensaje es el de la Cloud API de Meta. El código usa la plantilla de autenticación (código en el cuerpo y en el botón `url` índice `0`); el
  recordatorio y el texto libre, el mismo contenido que con YCloud.
- **FR-004**: Un corte, un tiempo agotado o un 5xx es «no se supo». No se reintenta: el pedido sale una sola vez y tiene tiempo máximo.
- **FR-005**: Throttling, acceso denegado, falta de credenciales, parámetros inválidos y rechazos de Meta (`DependencyException`) son «fallido» con su causa.
  La falta de permiso o de credenciales avisa a Administración.
- **FR-006**: Sin el id del número, el canal no está configurado y no llama a AWS.
- **FR-007**: Con `aws` no hay aviso de «saldo de YCloud» (spec 054), tampoco por fallas viejas.
- **FR-008**: Ni el registro ni el motivo guardado llevan el código o el número completo.

## Criterios de éxito

- **SC-001**: Con `WHATSAPP_PROVEEDOR=aws` y la plantilla aprobada, un código de verificación llega a un teléfono de prueba. [sin prueba automática: requiere la
  cuenta de WhatsApp vinculada en AWS y la plantilla aprobada por Meta; lo prueba el dueño, nunca contra producción]

## Lo que no cubre

- **Estados de entrega.** AWS los avisa por SNS y no se atienden: las entregas quedan en «aceptado», aunque el mensaje no llegue.
- **Bajas desde WhatsApp.** El toque en «No recibir más» de un recordatorio también llega por SNS: con `aws` **no apaga nada**. La persona solo puede apagarlos
  desde sus preferencias. Antes de prender `eventos.whatsapp` con `aws` hay que atender SNS o quitar el botón.
- Tope y conteos de WhatsApp por evento siguen igual.
