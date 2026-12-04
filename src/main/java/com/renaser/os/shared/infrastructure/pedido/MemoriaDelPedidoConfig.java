package com.renaser.os.shared.infrastructure.pedido;

import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;

/** Registra {@link MemoriaDelPedidoFilter} como instancia propia, antes que la seguridad (E-307, E-703). */
@Configuration(proxyBeanMethods = false)
class MemoriaDelPedidoConfig {

    @Bean
    FilterRegistrationBean<MemoriaDelPedidoFilter> memoriaDelPedidoFilter() {
        FilterRegistrationBean<MemoriaDelPedidoFilter> registro = new FilterRegistrationBean<>(new MemoriaDelPedidoFilter());
        registro.setOrder(Ordered.HIGHEST_PRECEDENCE + 1);
        return registro;
    }
}
