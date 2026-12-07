package com.renaser.os.evidence.infrastructure.adapter.out.persistence;

import com.renaser.os.TestcontainersConfiguration;
import com.renaser.os.evidence.api.DestinoEvidencia;
import com.renaser.os.evidence.api.EstadoValidacion;
import com.renaser.os.evidence.api.TipoEvidencia;
import com.renaser.os.evidence.application.ports.out.evidencia.LoadEvidenciaPort;
import com.renaser.os.evidence.application.ports.out.evidencia.SaveEvidenciaPort;
import com.renaser.os.evidence.domain.model.evidencia.Evidencia;
import com.renaser.os.evidence.domain.model.evidencia.EvidenciaId;
import com.renaser.os.points.infrastructure.adapter.in.rest.home.MedidorDeConsultas;
import com.renaser.os.shared.domain.UserId;
import com.renaser.os.shared.domain.FixedClock;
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
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Plan de escala, foco 10 (M-2, E-711): una evidencia NUEVA se guarda con un solo INSERT ({@link SaveEvidenciaPort#guardarNueva}, un
 * {@code persist} por {@link EvidenciaJpaEntity#isNew()}), y no con el {@code merge} de {@code save}, que antes de cada INSERT buscaba la
 * fila por su id (2 sentencias por evidencia). Cambiar una evidencia que ya existe sigue siendo un {@code save} que la actualiza (no la
 * duplica), y un alta con un id que ya está falla en vez de pisarla. Importa el {@link MedidorDeConsultas} con la misma configuración que
 * {@code HomeMensajeDelSemaforoIT}: comparte su contexto de Spring.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({TestcontainersConfiguration.class, MedidorDeConsultas.class})
class EvidenciaNuevaEnUnInsertIT {

    private static final Instant AHORA = Instant.parse("2026-10-21T19:00:00Z");
    private static final FixedClock CLOCK = FixedClock.at(AHORA);

    @Autowired JdbcTemplate jdbc;
    @Autowired SaveEvidenciaPort guardar;
    @Autowired LoadEvidenciaPort leer;

    private UUID participante;
    private UUID rocaDiaria;

    @BeforeEach
    void sembrar() {
        participante = UUID.randomUUID();
        jdbc.update("INSERT INTO renaser.usuarios (id, email, nombre_completo, rol, estado) VALUES (?, ?, 'Fixture foco 10', "
                + "CAST('APRENDIZ' AS renaser.rol_usuario), 'ACTIVO')", participante, participante + "@evidencia-nueva.test");
        jdbc.update("INSERT INTO renaser.participantes_programa (usuario_id, dia_programa) VALUES (?, 20)", participante);
        rocaDiaria = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO renaser.rocas_diarias (id, participante_id, fecha, posicion, titulo, color, puntaje_impacto, eje)
                VALUES (?, ?, DATE '2026-10-21', 1, 'titulo', CAST('VERDE' AS renaser.color_pareto), 5, CAST('CUERPO' AS renaser.eje_objetivo))
                """, rocaDiaria, participante);
    }

    @AfterEach
    void limpiar() {
        jdbc.update("DELETE FROM renaser.evidencias WHERE participante_id = ?", participante);
        jdbc.update("DELETE FROM renaser.rocas_diarias WHERE id = ?", rocaDiaria);
        jdbc.update("DELETE FROM renaser.participantes_programa WHERE usuario_id = ?", participante);
        jdbc.update("DELETE FROM renaser.usuarios WHERE id = ?", participante);
    }

    @Test
    @DisplayName("foco 10: una evidencia nueva cuesta 1 sentencia (antes 2) y queda igual que por el camino de siempre")
    void unaEvidenciaNuevaEsUnSoloInsert() {
        Evidencia porSave = deTexto(false);
        Evidencia nueva = deTexto(false);

        List<String> deSiempre = sentencias(() -> guardar.save(porSave));
        List<String> ahora = sentencias(() -> guardar.guardarNueva(nueva));

        assertThat(deSiempre).as("save de una evidencia nueva: busca la fila (merge) y la inserta").hasSize(2);
        assertThat(ahora).as("guardarNueva: solo el INSERT").hasSize(1).allMatch(sql -> sql.startsWith("insert"));
        assertThat(leer.byId(nueva.id()).orElseThrow()).usingRecursiveComparison().ignoringFields("id")
                .isEqualTo(leer.byId(porSave.id()).orElseThrow());
    }

    @Test
    @DisplayName("foco 10: cambiar una evidencia que ya existe la sigue actualizando, sin duplicarla; un alta con un id repetido no la pisa")
    void actualizarSigueActualizando() {
        Evidencia nueva = deTexto(true);
        guardar.guardarNueva(nueva);

        Evidencia leida = leer.byId(nueva.id()).orElseThrow();
        leida.darPorValidaSinRevision();
        guardar.save(leida);

        assertThat(leer.byId(nueva.id()).orElseThrow().estadoValidacion()).as("el save de una evidencia que existe la actualiza")
                .isEqualTo(EstadoValidacion.VALIDA);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM renaser.evidencias WHERE participante_id = ?", Integer.class, participante))
                .as("sigue habiendo una sola evidencia").isEqualTo(1);

        Evidencia conElMismoId = Evidencia.registrar(nueva.id(), UserId.of(participante), new DestinoEvidencia.RocaDiaria(rocaDiaria),
                TipoEvidencia.TEXTO, null, null, "otro texto", null, null, null, false, AHORA, CLOCK);
        assertThatThrownBy(() -> guardar.guardarNueva(conElMismoId)).as("un alta con un id que ya existe falla")
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(leer.byId(nueva.id()).orElseThrow().estadoValidacion()).as("y no pisa la evidencia que había")
                .isEqualTo(EstadoValidacion.VALIDA);
    }

    private Evidencia deTexto(boolean esPrincipal) {
        return Evidencia.registrar(EvidenciaId.of(UUID.randomUUID()), UserId.of(participante), new DestinoEvidencia.RocaDiaria(rocaDiaria),
                TipoEvidencia.TEXTO, null, null, "listo", null, -12.05, -77.03, esPrincipal, AHORA, CLOCK);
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
