package com.renaser.os.notifications.infrastructure.adapter.out.whatsapp;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.renaser.os.notifications.application.ports.out.whatsapp.EnvioDeWhatsAppPort;
import com.renaser.os.notifications.domain.model.whatsapp.CausaDeFalla;
import com.renaser.os.notifications.domain.model.whatsapp.ResultadoDelEnvio;
import com.renaser.os.notifications.infrastructure.config.WhatsAppAwsProperties;
import com.renaser.os.notifications.infrastructure.config.WhatsAppProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.awscore.exception.AwsServiceException;
import software.amazon.awssdk.core.SdkBytes;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.services.socialmessaging.SocialMessagingClient;
import software.amazon.awssdk.services.socialmessaging.model.AccessDeniedException;
import software.amazon.awssdk.services.socialmessaging.model.DependencyException;
import software.amazon.awssdk.services.socialmessaging.model.SendWhatsAppMessageRequest;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * El envio por WhatsApp a traves de AWS End User Messaging Social (spec 064): {@code SendWhatsAppMessage} con el mensaje en el formato de la Cloud API de Meta.
 * Mismo contrato que {@link YCloudAdapter}: nunca lanza, no reintenta, y en el registro no van el codigo, el cuerpo ni el numero.
 *
 * <p>Los avisos de entrega y las respuestas de la persona llegan por SNS y <b>no se atienden</b>: la entrega queda en «aceptado». AWS no tiene llave propia del
 * mensaje de quien llama, asi que {@code externalId} no viaja.
 */
@Component
@ConditionalOnProperty(prefix = "renaser.whatsapp", name = "proveedor", havingValue = "aws")
class AwsSocialAdapter implements EnvioDeWhatsAppPort {

    private static final Logger log = LoggerFactory.getLogger(AwsSocialAdapter.class);
    private static final ObjectMapper JSON = new ObjectMapper();

    private final SocialMessagingClient cliente;
    private final WhatsAppProperties comunes;
    private final WhatsAppAwsProperties aws;

    AwsSocialAdapter(SocialMessagingClient cliente, WhatsAppProperties comunes, WhatsAppAwsProperties aws) {
        this.cliente = cliente;
        this.comunes = comunes;
        this.aws = aws;
    }

    @Override
    public boolean configurado() {
        return aws.listoParaEnviar() && !comunes.plantilla().isBlank();
    }

    @Override
    public boolean configuradoParaCodigos() {
        return aws.listoParaEnviar() && !comunes.plantillaCodigo().isBlank();
    }

    /** AWS cobra en la factura de la cuenta: no hay billetera que se quede sin saldo. */
    @Override
    public boolean puedeQuedarseSinSaldo() {
        return false;
    }

    @Override
    public ResultadoDelEnvio enviarRecordatorio(String destino, UUID externalId, List<String> huecos, String cargaDelBoton) {
        if (!configurado()) {
            return ResultadoDelEnvio.fallido(CausaDeFalla.OTRA, "WhatsApp sin configurar");
        }
        return enviar(destino, "template",
                PlantillasDeWhatsApp.delRecordatorio(comunes.plantilla(), comunes.idioma(), huecos, cargaDelBoton), null);
    }

    @Override
    public ResultadoDelEnvio enviarCodigo(String destino, String codigo) {
        if (!configuradoParaCodigos()) {
            return ResultadoDelEnvio.fallido(CausaDeFalla.OTRA, "WhatsApp sin configurar");
        }
        return enviar(destino, "template", PlantillasDeWhatsApp.delCodigo(comunes.plantillaCodigo(), comunes.idioma(), codigo), codigo);
    }

    @Override
    public void enviarTexto(String destino, String texto) {
        if (configurado()) {
            enviar(destino, "text", Map.of("body", texto), null);
        }
    }

    /** @param secreto lo que no puede quedar en el motivo si el proveedor lo repite en su error (el codigo), o {@code null} */
    private ResultadoDelEnvio enviar(String destino, String tipo, Map<String, Object> contenido, String secreto) {
        try {
            String id = cliente.sendWhatsAppMessage(pedido(destino, tipo, contenido)).messageId();
            return ResultadoDelEnvio.aceptado(id, null);
        } catch (AwsServiceException e) {
            log.warn("[notifications.aws-social] el mensaje no salio (HTTP {}, {})", e.statusCode(), e.getClass().getSimpleName());
            return interpretar(e, secreto);
        } catch (SdkClientException e) {
            return sinRespuesta(e);
        } catch (RuntimeException e) {
            log.warn("[notifications.aws-social] no se supo si salio el mensaje ({})", e.getClass().getSimpleName());
            return ResultadoDelEnvio.noSeSupo("AWS no contestó");
        }
    }

    private SendWhatsAppMessageRequest pedido(String destino, String tipo, Map<String, Object> contenido) {
        Map<String, Object> mensaje = new LinkedHashMap<>();
        mensaje.put("messaging_product", "whatsapp");
        mensaje.put("to", destino);
        mensaje.put("type", tipo);
        mensaje.put(tipo, contenido);
        try {
            return SendWhatsAppMessageRequest.builder()
                    .originationPhoneNumberId(aws.numeroId())
                    .metaApiVersion(aws.metaApiVersion())
                    .message(SdkBytes.fromByteArray(JSON.writeValueAsBytes(mensaje)))
                    .build();
        } catch (JsonProcessingException imposible) {
            throw new IllegalStateException("No se pudo armar el mensaje de WhatsApp", imposible);
        }
    }

    /**
     * {@code DependencyException} (502) es como AWS devuelve un rechazo de Meta: es un fallo, no una duda. El resto de los 5xx pudo salir. Las causas «clave» y
     * «saldo» no se usan: sus avisos hablan de YCloud.
     */
    static ResultadoDelEnvio interpretar(AwsServiceException e, String secreto) {
        int http = e.statusCode();
        if (http == 429 || e.isThrottlingException()) {
            return ResultadoDelEnvio.fallido(CausaDeFalla.LIMITE, "AWS pidió ir más despacio");
        }
        if (http >= 500 && !(e instanceof DependencyException)) {
            return ResultadoDelEnvio.noSeSupo("AWS respondió " + http);
        }
        String motivo = motivoDe(e, secreto);
        if (e instanceof AccessDeniedException || http == 401 || http == 403) {
            return ResultadoDelEnvio.fallido(CausaDeFalla.PERMISO, motivo);
        }
        boolean dePlantilla = CausaDeFalla.segun(null, motivo) == CausaDeFalla.PLANTILLA;
        return ResultadoDelEnvio.fallido(dePlantilla ? CausaDeFalla.PLANTILLA : CausaDeFalla.OTRA, motivo);
    }

    private static String motivoDe(AwsServiceException e, String secreto) {
        String texto = e.awsErrorDetails() == null ? null : e.awsErrorDetails().errorMessage();
        if (texto == null || texto.isBlank()) {
            return "AWS respondió " + e.statusCode();
        }
        return secreto == null ? texto : texto.replace(secreto, "[código]");
    }

    /** Un corte o un tiempo agotado pudo haber salido. Sin credenciales, en cambio, el pedido ni se firmo: eso si es un fallo seguro. */
    private static ResultadoDelEnvio sinRespuesta(SdkClientException e) {
        log.warn("[notifications.aws-social] sin respuesta de AWS ({})", e.getClass().getSimpleName());
        if (String.valueOf(e.getMessage()).contains("Unable to load credentials")) {
            return ResultadoDelEnvio.fallido(CausaDeFalla.PERMISO, "El servidor no tiene credenciales de AWS");
        }
        return ResultadoDelEnvio.noSeSupo("AWS no contestó a tiempo");
    }
}
