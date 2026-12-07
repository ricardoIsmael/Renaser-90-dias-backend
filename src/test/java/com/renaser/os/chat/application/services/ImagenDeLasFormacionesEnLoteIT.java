package com.renaser.os.chat.application.services;

import com.renaser.os.TestcontainersConfiguration;
import com.renaser.os.chat.application.ports.in.bienvenida.ConsultarImagenDeLaFormacionUseCase;
import com.renaser.os.chat.application.ports.in.bienvenida.ConsultarImagenDeLaFormacionUseCase.ImagenDeLaFormacionVigente;
import com.renaser.os.chat.application.ports.out.bienvenida.CambiosDeBienvenidaPort;
import com.renaser.os.chat.domain.model.bienvenida.CambioDeBienvenida;
import com.renaser.os.chat.domain.model.bienvenida.PiezaDeBienvenida;
import com.renaser.os.points.infrastructure.adapter.in.rest.home.MedidorDeConsultas;
import com.renaser.os.shared.domain.Formacion;
import com.renaser.os.shared.domain.UserId;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Plan de escala, foco 6b (E-710): la lista de chats ({@code GET /api/v1/chat/conversations}) pedía la imagen de cada formación de la lista, y
 * cada una volvía a leer la de la Escuela: con la Escuela, el Diplomado y la Certificación eran 5 lecturas de {@code cambios_bienvenida}, la
 * misma sentencia repetida. Ahora es UNA, con una o con las tres formaciones. Contra Postgres real, porque el «último cambio de cada formación»
 * ({@code DISTINCT ON}) vive en el adaptador:
 * <ul>
 *   <li><b>Equivalencia</b>: {@code ultimosDe} da, formación por formación, lo mismo que {@code ultimo}, y {@code vigentes} lo mismo que
 *   {@code vigente} de cada una (con imagen propia, heredada de la Escuela y vuelta al original).</li>
 *   <li><b>Invariancia</b>: 1 sentencia con una formación y con las tres; el camino de antes, 5.</li>
 * </ul>
 * Importa el {@link MedidorDeConsultas} con la misma configuración que {@code HomeMensajeDelSemaforoIT}: comparte su contexto de Spring.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({TestcontainersConfiguration.class, MedidorDeConsultas.class})
class ImagenDeLasFormacionesEnLoteIT {

    private static final Instant ANTES = Instant.parse("2026-11-02T10:00:00Z");
    private static final Instant DESPUES = Instant.parse("2026-11-02T12:00:00Z");

    @Autowired JdbcTemplate jdbc;
    @Autowired CambiosDeBienvenidaPort cambios;
    @Autowired ConsultarImagenDeLaFormacionUseCase imagenes;

    private UserId admin;

    @BeforeEach
    void sembrar() {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO renaser.usuarios (id, email, nombre_completo, rol, estado) VALUES (?, ?, 'Admin imagen en lote', "
                + "CAST('ADMIN' AS renaser.rol_usuario), 'ACTIVO')", id, id + "@imagen-en-lote.test");
        admin = UserId.of(id);
        // La bitácora de la imagen es de todo el contexto: la prueba arranca sin imágenes y deja todo como estaba.
        jdbc.update("DELETE FROM renaser.cambios_bienvenida WHERE pieza = 'IMAGEN_DE_LA_FORMACION'");
    }

    @AfterEach
    void limpiar() {
        jdbc.update("DELETE FROM renaser.cambios_bienvenida WHERE pieza = 'IMAGEN_DE_LA_FORMACION'");
        jdbc.update("DELETE FROM renaser.usuarios WHERE id = ?", admin.value());
    }

    @Test
    @DisplayName("foco 6b: la imagen de todas las formaciones sale de UNA lectura, igual que formación por formación")
    void unaLecturaParaTodasLasFormaciones() {
        List<Formacion> todas = List.of(Formacion.values());
        sonIguales("sin imágenes", todas);

        cambios.registrar(CambioDeBienvenida.imagenDeLaFormacion(Formacion.ESCUELA, "formaciones/imagenes/escuela", admin, ANTES));
        cambios.registrar(CambioDeBienvenida.imagenDeLaFormacion(Formacion.DIPLOMADO, "formaciones/imagenes/diplomado", admin, ANTES));
        sonIguales("la Escuela y el Diplomado con la suya; la Certificación hereda", todas);

        cambios.registrar(CambioDeBienvenida.imagenDeLaFormacion(Formacion.ESCUELA, "formaciones/imagenes/escuela-2", admin, DESPUES));
        cambios.registrar(CambioDeBienvenida.volverAlOriginal(Formacion.DIPLOMADO, PiezaDeBienvenida.IMAGEN_DE_LA_FORMACION, admin, DESPUES));
        sonIguales("la Escuela cambia y el Diplomado vuelve al original", todas);
        assertThat(imagenes.vigentes(todas).get(Formacion.DIPLOMADO)).as("el Diplomado vuelve a heredar la de la Escuela")
                .isEqualTo(new ImagenDeLaFormacionVigente("formaciones/imagenes/escuela-2", DESPUES));

        long antesConLasTres = sentencias(() -> todas.stream().map(imagenes::vigente).toList());
        long conUna = sentencias(() -> imagenes.vigentes(List.of(Formacion.DIPLOMADO)));
        long conLasTres = sentencias(() -> imagenes.vigentes(todas));

        assertThat(antesConLasTres).as("el camino de antes: la Escuela una vez y dos por cada otra formación").isEqualTo(1 + 2L * (todas.size() - 1));
        assertThat(conUna).as("una formación: una lectura").isEqualTo(1);
        assertThat(conLasTres).as("todas las formaciones: la misma lectura").isEqualTo(1);
    }

    private void sonIguales(String caso, List<Formacion> formaciones) {
        Map<Formacion, CambioDeBienvenida> deAUno = new EnumMap<>(Formacion.class);
        Map<Formacion, ImagenDeLaFormacionVigente> vigentesDeAUna = new EnumMap<>(Formacion.class);
        for (Formacion formacion : formaciones) {
            cambios.ultimo(formacion, PiezaDeBienvenida.IMAGEN_DE_LA_FORMACION).ifPresent(c -> deAUno.put(formacion, c));
            imagenes.vigente(formacion).ifPresent(imagen -> vigentesDeAUna.put(formacion, imagen));
        }
        assertThat(cambios.ultimosDe(formaciones, PiezaDeBienvenida.IMAGEN_DE_LA_FORMACION)).as(caso + ": el último cambio de cada formación")
                .isEqualTo(deAUno);
        assertThat(imagenes.vigentes(formaciones)).as(caso + ": la imagen vigente de cada formación").isEqualTo(vigentesDeAUna);
    }

    /** Las sentencias que manda a la base {@code accion}, solo las de este hilo. */
    private static long sentencias(Supplier<?> accion) {
        String hilo = Thread.currentThread().getName();
        MedidorDeConsultas.reiniciar();
        Optional.ofNullable(accion.get());
        return MedidorDeConsultas.sentencias().stream().filter(s -> s.hilo().equals(hilo)).count();
    }
}
