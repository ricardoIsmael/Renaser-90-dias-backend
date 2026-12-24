package com.renaser.os.notifications.infrastructure.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * {@code renaser.whatsapp.aws.*} (spec 064): lo propio de AWS End User Messaging Social. La plantilla, el idioma y el tiempo maximo son los de
 * {@link WhatsAppProperties}. <b>No hay ninguna clave</b>: las credenciales son las del rol de la instancia.
 *
 * @param numeroId       el id del numero en AWS ({@code phone-number-id-…}, variable {@code WHATSAPP_AWS_NUMERO_ID}); sin el, el canal no hace nada
 * @param metaApiVersion la version de la Cloud API de Meta; AWS acepta la 20 en adelante y Meta retira cada version a los dos años, mas o menos
 * @param region         la region donde esta vinculada la cuenta de WhatsApp Business; la misma del resto del servidor
 */
@ConfigurationProperties(prefix = "renaser.whatsapp.aws")
public record WhatsAppAwsProperties(@DefaultValue("") String numeroId,
                                    @DefaultValue("v23.0") String metaApiVersion,
                                    @DefaultValue("us-east-1") String region) {

    public boolean listoParaEnviar() {
        return !numeroId.isBlank() && !metaApiVersion.isBlank();
    }
}
