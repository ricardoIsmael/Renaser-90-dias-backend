package com.renaser.os.notifications.infrastructure.adapter.out.whatsapp;

import com.renaser.os.notifications.application.ports.out.whatsapp.EnvioDeWhatsAppPort;
import com.renaser.os.notifications.infrastructure.config.WhatsAppAwsProperties;
import com.renaser.os.notifications.infrastructure.config.WhatsAppProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import static org.assertj.core.api.Assertions.assertThat;

/** La propiedad {@code renaser.whatsapp.proveedor} elige un adaptador y solo uno (spec 064). */
class ProveedorDeWhatsAppTest {

    @Configuration
    @EnableConfigurationProperties({WhatsAppProperties.class, WhatsAppAwsProperties.class})
    static class Propiedades {
    }

    private final ApplicationContextRunner contexto = new ApplicationContextRunner()
            .withUserConfiguration(Propiedades.class, AwsSocialConfig.class, YCloudAdapter.class, AwsSocialAdapter.class);

    // spec 064 FR-001
    @Test
    @DisplayName("sin la propiedad, o con ycloud, queda YCloud")
    void porDefectoYCloud() {
        contexto.run(c -> assertThat(c.getBean(EnvioDeWhatsAppPort.class)).isInstanceOf(YCloudAdapter.class));
        contexto.withPropertyValues("renaser.whatsapp.proveedor=ycloud")
                .run(c -> assertThat(c.getBean(EnvioDeWhatsAppPort.class)).isInstanceOf(YCloudAdapter.class));
    }

    // spec 064 FR-001
    @Test
    @DisplayName("con aws queda el adaptador de AWS, configurado solo con el id del numero")
    void conAws() {
        contexto.withPropertyValues("renaser.whatsapp.proveedor=aws", "renaser.whatsapp.aws.numero-id=phone-number-id-de-prueba").run(c -> {
            assertThat(c.getBean(EnvioDeWhatsAppPort.class)).isInstanceOf(AwsSocialAdapter.class);
            assertThat(c.getBean(EnvioDeWhatsAppPort.class).configuradoParaCodigos()).isTrue();
        });
    }
}
