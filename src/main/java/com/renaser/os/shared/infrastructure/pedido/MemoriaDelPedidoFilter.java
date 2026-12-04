package com.renaser.os.shared.infrastructure.pedido;

import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;

import java.io.IOException;

/**
 * Abre {@link LecturasDelPedido} al entrar un pedido HTTP y la cierra al salir (E-703). Que la abra un filtro, y no la
 * mera presencia de un {@code RequestContextHolder}, es lo que deja afuera al pedido simulado que las pruebas de Spring
 * mantienen durante todo un método: ahí no hay memoria y cada lectura va a la base, como fuera de un pedido.
 *
 * <p>Es un {@link Filter} simple, registrado por {@link MemoriaDelPedidoConfig} y no como bean del módulo, por lo mismo
 * que {@code TiempoDeRespuestaFilter} (E-307).
 */
class MemoriaDelPedidoFilter implements Filter {

    @Override
    public void doFilter(ServletRequest pedido, ServletResponse respuesta, FilterChain cadena)
            throws IOException, ServletException {
        LecturasDelPedido.abrir(pedido);
        try {
            cadena.doFilter(pedido, respuesta);
        } finally {
            LecturasDelPedido.cerrar(pedido);
        }
    }
}
