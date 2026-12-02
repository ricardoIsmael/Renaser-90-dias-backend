package com.renaser.os.moderacion.infrastructure.config;

import com.renaser.os.moderacion.application.services.ParametrosDeModeracion;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties(ModeracionProperties.class)
class ModeracionConfig {

    @Bean
    ParametrosDeModeracion parametrosDeModeracion(ModeracionProperties propiedades) {
        return propiedades.aParametros();
    }
}
