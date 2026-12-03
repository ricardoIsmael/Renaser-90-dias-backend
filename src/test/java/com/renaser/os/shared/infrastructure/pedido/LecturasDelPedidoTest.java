package com.renaser.os.shared.infrastructure.pedido;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * E-703 — la memoria de un pedido: dentro de un pedido HTTP la misma lectura sale una vez; fuera de un pedido (tareas
 * programadas, otros hilos) va siempre a la base; una escritura la apaga para el resto del pedido; y no pasa de un
 * pedido a otro.
 */
class LecturasDelPedidoTest {

    private final AtomicInteger lecturas = new AtomicInteger();

    private Optional<String> leer() {
        return Optional.of("fila " + lecturas.incrementAndGet());
    }

    /** Un pedido HTTP como lo deja el filtro: con el RequestContextHolder y la memoria abierta. */
    private static MockHttpServletRequest abrirPedido(String metodo) {
        MockHttpServletRequest pedido = new MockHttpServletRequest(metodo, "/x");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(pedido));
        LecturasDelPedido.abrir(pedido);
        return pedido;
    }

    @AfterEach
    void cerrarPedido() {
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    @DisplayName("sin pedido HTTP (tarea programada, oyente en otro hilo) cada lectura va a la base")
    void sinPedidoSiempreLee() {
        LecturasDelPedido.recordar("e", 1, this::leer);
        LecturasDelPedido.recordar("e", 1, this::leer);
        LecturasDelPedido.anotar("e", 1, Optional.of("anotada"));

        assertThat(LecturasDelPedido.recordar("e", 1, this::leer)).contains("fila 3");
        assertThat(lecturas).hasValue(3);
    }

    @Test
    @DisplayName("un RequestContextHolder sin la memoria abierta por el filtro (el pedido simulado de las pruebas de Spring) no recuerda nada")
    void sinElFiltroNoHayMemoria() {
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(new MockHttpServletRequest("GET", "/x")));

        LecturasDelPedido.recordar("e", 1, this::leer);
        LecturasDelPedido.recordar("e", 1, this::leer);

        assertThat(lecturas).hasValue(2);
    }

    @Test
    @DisplayName("el filtro abre la memoria para el pedido y la cierra al salir")
    void elFiltroAbreYCierra() throws Exception {
        MockHttpServletRequest pedido = new MockHttpServletRequest("GET", "/x");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(pedido));

        new MemoriaDelPedidoFilter().doFilter(pedido, new org.springframework.mock.web.MockHttpServletResponse(),
                (req, res) -> {
                    LecturasDelPedido.recordar("e", 1, this::leer);
                    LecturasDelPedido.recordar("e", 1, this::leer);
                });
        assertThat(lecturas).as("una vez dentro del pedido").hasValue(1);

        LecturasDelPedido.recordar("e", 1, this::leer);
        assertThat(lecturas).as("cerrada al salir del filtro").hasValue(2);
    }

    @Test
    @DisplayName("dentro de un pedido la misma lectura sale una vez; otra clave u otro espacio, otra lectura")
    void dentroDeUnPedidoLeeUnaVezPorClave() {
        abrirPedido("GET");

        assertThat(LecturasDelPedido.recordar("e", 1, this::leer)).contains("fila 1");
        assertThat(LecturasDelPedido.recordar("e", 1, this::leer)).contains("fila 1");
        assertThat(LecturasDelPedido.recordar("e", 2, this::leer)).contains("fila 2");
        assertThat(LecturasDelPedido.recordar("otro", 1, this::leer)).contains("fila 3");
        assertThat(lecturas).hasValue(3);
    }

    @Test
    @DisplayName("lo que trajo una lectura en lote lo reusa la lectura de a uno")
    void loAnotadoEnLoteSeReusa() {
        abrirPedido("GET");
        LecturasDelPedido.anotar("e", 7, Optional.of("del lote"));

        assertThat(LecturasDelPedido.recordar("e", 7, this::leer)).contains("del lote");
        assertThat(lecturas).hasValue(0);
    }

    @Test
    @DisplayName("una escritura la apaga para el resto del pedido: ni lo de antes ni lo de después se recuerda (cubre el rollback)")
    void unaEscrituraLaApagaHastaElFinDelPedido() {
        abrirPedido("POST");
        LecturasDelPedido.recordar("e", 1, this::leer);

        LecturasDelPedido.olvidarTodo();

        assertThat(LecturasDelPedido.recordar("e", 1, this::leer)).contains("fila 2");
        assertThat(LecturasDelPedido.recordar("e", 1, this::leer)).contains("fila 3");
        LecturasDelPedido.anotar("e", 9, Optional.of("del lote"));
        assertThat(LecturasDelPedido.recordar("e", 9, this::leer)).contains("fila 4");
    }

    @Test
    @DisplayName("una escritura antes de la primera lectura también la apaga")
    void escribirAntesDeLeerTambienLaApaga() {
        abrirPedido("PUT");
        LecturasDelPedido.olvidarTodo();

        LecturasDelPedido.recordar("e", 1, this::leer);
        LecturasDelPedido.recordar("e", 1, this::leer);
        assertThat(lecturas).hasValue(2);
    }

    @Test
    @DisplayName("no pasa de un pedido al siguiente: el pedido nuevo vuelve a leer")
    void nadaSobreviveAlPedido() {
        abrirPedido("GET");
        LecturasDelPedido.recordar("e", 1, this::leer);
        RequestContextHolder.resetRequestAttributes();

        abrirPedido("GET");
        assertThat(LecturasDelPedido.recordar("e", 1, this::leer)).contains("fila 2");
    }

    @Test
    @DisplayName("otro hilo lanzado por el pedido no ve su memoria y lee de la base")
    void otroHiloNoVeLaMemoria() throws Exception {
        abrirPedido("GET");
        LecturasDelPedido.recordar("e", 1, this::leer);

        Optional<String> enOtroHilo = CompletableFuture.supplyAsync(() -> LecturasDelPedido.recordar("e", 1, this::leer)).get();

        assertThat(enOtroHilo).contains("fila 2");
    }

    @Test
    @DisplayName("una lectura que adentro hace otra lectura recordada no rompe la memoria")
    void lecturaAnidada() {
        abrirPedido("GET");

        Optional<String> afuera = LecturasDelPedido.recordar("a", 1,
                () -> LecturasDelPedido.recordar("b", 1, this::leer).map(v -> v + " + a"));

        assertThat(afuera).contains("fila 1 + a");
        assertThat(LecturasDelPedido.recordar("a", 1, this::leer)).contains("fila 1 + a");
        assertThat(LecturasDelPedido.recordar("b", 1, this::leer)).contains("fila 1");
        assertThat(lecturas).hasValue(1);
    }
}
