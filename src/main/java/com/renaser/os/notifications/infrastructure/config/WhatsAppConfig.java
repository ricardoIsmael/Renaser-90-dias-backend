package com.renaser.os.notifications.infrastructure.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/** Registra las propiedades de WhatsApp: para los adaptadores de YCloud y de AWS (spec 064) y para la puerta del webhook (spec 041). */
@Configuration
@EnableConfigurationProperties({WhatsAppProperties.class, WhatsAppAwsProperties.class})
class WhatsAppConfig {
}
