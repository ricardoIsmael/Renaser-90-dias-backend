package com.renaser.os.chat.infrastructure.adapter.out.persistence.mensaje;

import com.renaser.os.TestcontainersConfiguration;
import com.renaser.os.chat.application.ports.out.mensaje.LoadMensajePort;
import com.renaser.os.chat.application.ports.out.mensaje.SaveMensajePort;
import com.renaser.os.chat.domain.model.conversacion.ConversacionId;
import com.renaser.os.chat.domain.model.mensaje.Mensaje;
import com.renaser.os.chat.domain.model.mensaje.MensajeId;
import com.renaser.os.chat.domain.model.mensaje.TipoMensaje;
import com.renaser.os.points.infrastructure.adapter.in.rest.home.MedidorDeConsultas;
import com.renaser.os.shared.domain.UserId;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Plan de escala, foco 10 (M-2, E-711): un mensaje NUEVO del chat se guarda con un solo INSERT ({@link SaveMensajePort#guardarNuevo}, un
 * {@code persist} por {@link MensajeJpaEntity#isNew()}), y no con el {@code merge} de {@code save}, que antes de cada INSERT buscaba la fila
 * por su id (2 sentencias por mensaje). Lo demás no cambia: ocultar un mensaje que ya existe sigue siendo un {@code save} que lo actualiza
 * (no lo duplica ni crea otro), y un alta con un id que ya está falla en vez de pisar el mensaje que había. Importa el
 * {@link MedidorDeConsultas} con la misma configuración que {@code HomeMensajeDelSemaforoIT}: comparte su contexto de Spring.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({TestcontainersConfiguration.class, MedidorDeConsultas.class})
class MensajeNuevoEnUnInsertIT {

    @Autowired JdbcTemplate jdbc;
    @Autowired SaveMensajePort guardar;
    @Autowired LoadMensajePort leer;

    private UUID conversacion;
    private UUID autora;

    @BeforeEach
    void sembrar() {
        autora = UUID.randomUUID();
        jdbc.update("INSERT INTO renaser.usuarios (id, email, nombre_completo, rol, estado) VALUES (?, ?, 'Autora foco 10', "
                + "CAST('APRENDIZ' AS renaser.rol_usuario), 'ACTIVO')", autora, autora + "@mensaje-nuevo.test");
        conversacion = UUID.randomUUID();
        jdbc.update("INSERT INTO renaser.conversaciones (id, tipo, clave_directa, nombre) VALUES (?, 'SOPORTE', ?, 'Soporte foco 10')",
                conversacion, "soporte:" + autora);
    }

    @AfterEach
    void limpiar() {
        jdbc.update("DELETE FROM renaser.mensajes WHERE conversacion_id = ?", conversacion);
        jdbc.update("DELETE FROM renaser.conversaciones WHERE id = ?", conversacion);
        jdbc.update("DELETE FROM renaser.usuarios WHERE id = ?", autora);
    }

    @Test
    @DisplayName("foco 10: un mensaje nuevo cuesta 1 sentencia (antes 2) y queda igual que por el camino de siempre")
    void unMensajeNuevoEsUnSoloInsert() {
        Mensaje porSave = escrito("por el camino de siempre");
        Mensaje nuevo = escrito("en un solo INSERT");

        List<String> deSiempre = sentencias(() -> guardar.save(porSave));
        List<String> ahora = sentencias(() -> guardar.guardarNuevo(nuevo));

        assertThat(deSiempre).as("save de un mensaje nuevo: busca la fila (merge) y la inserta").hasSize(2);
        assertThat(ahora).as("guardarNuevo: solo el INSERT").hasSize(1).allMatch(sql -> sql.startsWith("insert"));
        Mensaje leidoNuevo = leer.porId(nuevo.id()).orElseThrow();
        Mensaje leidoDeSiempre = leer.porId(porSave.id()).orElseThrow();
        assertThat(leidoNuevo).usingRecursiveComparison().ignoringFields("id", "texto", "creadoEn").isEqualTo(leidoDeSiempre);
        assertThat(leidoNuevo.texto()).isEqualTo("en un solo INSERT");
    }

    @Test
    @DisplayName("foco 10: ocultar un mensaje que ya existe lo sigue actualizando, sin duplicarlo; un alta con un id repetido no lo pisa")
    void actualizarSigueActualizando() {
        Mensaje nuevo = escrito("hola");
        guardar.guardarNuevo(nuevo);

        guardar.save(leer.porId(nuevo.id()).orElseThrow().ocultadoPorModeracion());

        assertThat(leer.porId(nuevo.id()).orElseThrow().oculto()).as("el save de un mensaje que existe lo actualiza").isTrue();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM renaser.mensajes WHERE conversacion_id = ?", Integer.class, conversacion))
                .as("sigue habiendo un solo mensaje").isEqualTo(1);

        Mensaje conElMismoId = Mensaje.escribir(nuevo.id(), ConversacionId.of(conversacion), UserId.of(autora), TipoMensaje.TEXTO,
                "otro texto", null, null, null, null, null, null, ahora());
        assertThatThrownBy(() -> guardar.guardarNuevo(conElMismoId)).as("un alta con un id que ya existe falla")
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(leer.porId(nuevo.id()).orElseThrow().texto()).as("y no pisa el mensaje que había").isEqualTo("hola");
    }

    private Mensaje escrito(String texto) {
        return Mensaje.escribir(MensajeId.of(UUID.randomUUID()), ConversacionId.of(conversacion), UserId.of(autora), TipoMensaje.TEXTO,
                texto, null, null, null, null, null, null, ahora());
    }

    private static Instant ahora() {
        return Instant.now().truncatedTo(ChronoUnit.MICROS);
    }

    /** Las sentencias que manda a la base {@code accion}, solo las de este hilo, en minúsculas. */
    private static List<String> sentencias(Runnable accion) {
        String hilo = Thread.currentThread().getName();
        MedidorDeConsultas.reiniciar();
        accion.run();
        return MedidorDeConsultas.sentencias().stream().filter(s -> s.hilo().equals(hilo))
                .map(s -> s.sql().stripLeading().toLowerCase(Locale.ROOT)).toList();
    }
}
