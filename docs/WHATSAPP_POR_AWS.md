# WhatsApp por AWS: lo que tiene que hacer una persona

Spec 064 (D-374). El código ya está; falta la cuenta, el número, la plantilla y el permiso. Nunca pegues claves, números ni ids de cuenta en el repositorio.

**Por qué sin Lambda:** el servidor ya puede llamar al servicio de WhatsApp de AWS con su propio rol. Una Lambda en medio sumaría otra pieza que mantener, otro
costo y otra demora, sin aportar nada.

## Antes de empezar

- Una cuenta de Facebook con acceso de administrador al negocio en Meta (Meta Business).
- Un número que pueda recibir un SMS o una llamada. Si está en la app WhatsApp o WhatsApp Business, hay que **borrar esa cuenta primero**.
- Si el número estaba conectado a otro proveedor (YCloud), se migra: hace falta su **PIN de verificación en dos pasos** (se puede restablecer en el Administrador
  de WhatsApp de Meta).
- AWS cobra los mensajes en la factura de la cuenta (Meta define la tarifa). Ya no hay billetera que recargar.

## Pasos

1. **Vincular la cuenta de WhatsApp Business (WABA).** Consola de AWS → *AWS End User Messaging* → *Social messaging*, en **la misma región del servidor**
   (`us-east-1` si no se cambió). *Business accounts* → *Launch Facebook portal* → entra con tu Facebook, elige el negocio y la WABA existente (así se
   conservan sus plantillas) o crea una.
2. **Registrar o migrar el número** en esa misma ventana (*Add WhatsApp phone number*) y confirma el código por SMS o llamada. No hace falta activar la
   publicación de eventos (SNS): el servidor todavía no los lee.
3. **Copiar el id del número.** En la WABA, en el detalle del número: empieza con `phone-number-id-`.
4. **Crear la plantilla de autenticación** (consola → la WABA → *Message templates* → *Create template*, o en el Administrador de WhatsApp de Meta):
   nombre `renaser_codigo_v1`, categoría **Authentication**, idioma **Spanish (es)**, **Copy code**, con la recomendación de seguridad y vencimiento de
   **10 minutos**. Espera a que diga **Approved** (hasta 24 h). Meta puede pedir verificar el negocio. Para los recordatorios, además
   `renaser_evento_recordatorio_v2` (ver «Límite» abajo).
5. **Dar el permiso mínimo al rol de la instancia** del servidor (IAM), cambiando región, cuenta e id por los tuyos. En el ARN va el id tal como lo muestra la
   consola en la ficha del número (copia el ARN completo de ahí):

   ```json
   {
     "Version": "2012-10-17",
     "Statement": [{
       "Effect": "Allow",
       "Action": "social-messaging:SendWhatsAppMessage",
       "Resource": "arn:aws:social-messaging:REGION:CUENTA:phone-number-id/ID_DEL_NUMERO"
     }]
   }
   ```

6. **Poner las variables** donde están las demás del servidor y volver a desplegar:

   | Variable | Valor |
   |---|---|
   | `WHATSAPP_PROVEEDOR` | `aws` |
   | `WHATSAPP_AWS_NUMERO_ID` | `phone-number-id-…` del paso 3 |
   | `WHATSAPP_AWS_META_API_VERSION` | opcional; por defecto `v23.0` (AWS acepta la 20 en adelante; Meta retira cada versión a los dos años) |
   | `WHATSAPP_PLANTILLA_CODIGO`, `WHATSAPP_IDIOMA` | solo si cambiaste el nombre o el idioma |

7. **Probar** con un teléfono propio: «Por WhatsApp» en la pantalla del código. El interruptor `auth.codigo_whatsapp` de Soporte TI tiene que estar prendido.
   Si no llega, mira en el registro las líneas `notifications.aws-social`.

## Límite

AWS avisa las entregas y las respuestas por SNS y el servidor **no las lee**: todo queda como «aceptado», y el botón «No recibir más» de los recordatorios **no
da de baja**. Deja apagado `eventos.whatsapp` hasta resolverlo.

## Cómo volver atrás

`WHATSAPP_PROVEEDOR=ycloud` (o quitar la variable) y volver a desplegar. Sin claves de YCloud, el canal queda sin hacer nada y la app no lo ofrece.

## Referencias

- [Empezar](https://docs.aws.amazon.com/social-messaging/latest/userguide/getting-started-whatsapp.html)
- [Plantillas](https://docs.aws.amazon.com/social-messaging/latest/userguide/managing-templates.html)
- [SendWhatsAppMessage](https://docs.aws.amazon.com/social-messaging/latest/APIReference/API_SendWhatsAppMessage.html)
- [Regiones y versiones](https://docs.aws.amazon.com/general/latest/gr/end-user-messaging.html)
