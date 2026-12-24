package com.renaser.os.notifications.infrastructure.adapter.out.whatsapp;

import com.renaser.os.notifications.infrastructure.config.WhatsAppAwsProperties;
import com.renaser.os.notifications.infrastructure.config.WhatsAppProperties;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.awscore.retry.AwsRetryStrategy;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.socialmessaging.SocialMessagingClient;
import software.amazon.awssdk.services.socialmessaging.SocialMessagingClientBuilder;

import java.time.Duration;

/**
 * El cliente de AWS End User Messaging Social (spec 064), solo con {@code renaser.whatsapp.proveedor=aws}. <b>Las credenciales no se declaran</b>: las busca la
 * cadena por defecto del SDK (en el servidor, el rol de la instancia).
 */
@Configuration
@ConditionalOnProperty(prefix = "renaser.whatsapp", name = "proveedor", havingValue = "aws")
class AwsSocialConfig {

    @Bean
    SocialMessagingClient socialMessagingClient(WhatsAppProperties comunes, WhatsAppAwsProperties aws) {
        return constructor(aws.region(), Duration.ofMillis(comunes.timeoutMs())).build();
    }

    /** <b>Sin reintentos automaticos</b>: el SDK reintentaria un corte o un 5xx que pudo haber salido, y la persona recibiria dos codigos. */
    static SocialMessagingClientBuilder constructor(String region, Duration maximo) {
        return SocialMessagingClient.builder()
                .region(Region.of(region))
                .credentialsProvider(DefaultCredentialsProvider.create())
                .overrideConfiguration(c -> c.retryStrategy(AwsRetryStrategy.doNotRetry()).apiCallTimeout(maximo));
    }
}
