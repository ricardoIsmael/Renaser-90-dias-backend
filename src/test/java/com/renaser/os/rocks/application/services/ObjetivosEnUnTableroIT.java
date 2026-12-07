package com.renaser.os.rocks.application.services;

import com.renaser.os.FormacionesDePrueba;
import com.renaser.os.RelojDePrueba;
import com.renaser.os.TestcontainersConfiguration;
import com.renaser.os.points.infrastructure.adapter.in.rest.home.MedidorDeConsultas;
import com.renaser.os.rocks.api.ObjetivosDelAprendizFinder;
import com.renaser.os.rocks.api.ObjetivosDelAprendizFinder.FaseDelPrograma;
import com.renaser.os.rocks.api.ObjetivosDelAprendizFinder.ObjetivoDeLaSemana;
import com.renaser.os.rocks.api.ObjetivosDelAprendizFinder.ObjetivosDeLaSemana;
import com.renaser.os.rocks.api.ObjetivosDelAprendizFinder.ObjetivosDelAprendiz;
import com.renaser.os.rocks.api.ObjetivosDelAprendizFinder.ObjetivosDelMes;
import com.renaser.os.rocks.api.RocasDelAprendizFinder;
import com.renaser.os.rocks.api.RocasDelAprendizFinder.DiaDeLaSemana;
import com.renaser.os.rocks.api.RocasDelAprendizFinder.ObjetivoDelMesDelEje;
import com.renaser.os.rocks.api.RocasDelAprendizFinder.RocasDeLaSemana;
import com.renaser.os.rocks.application.ports.out.participante.ConsultarProgresoParticipanteRocksPort;
import com.renaser.os.rocks.application.ports.out.participante.ConsultarProgresoParticipanteRocksPort.ProgresoParticipanteRocks;
import com.renaser.os.shared.domain.CortesDeFase;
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
import java.util.ArrayList;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Plan de escala, foco 11: los objetivos de una persona ({@code GET /leadership/people/{id}/objetivos} y el de la ficha del mentor) leen
 * las rocas de la semana y su grilla de UN tablero, y responden EXACTAMENTE lo mismo que el camino de antes, que componía cuatro
 * lecturas de {@link RocasDelAprendizFinder} (sin cambios): {@code deLaSemana} y {@code progresoDeLaSemana} armaban cada una su tablero
 * entero, y la segunda además las rocas de mañana, la zona y el balance por eje.
 *
 * <p>Casos: con objetivos del mes y de la semana y acciones diarias (cumplidas, sin cumplir, de hoy y de mañana), sin objetivos, sin
 * Día 1, del Diplomado, un mentor que sigue su programa, uno que no (el error tiene que ser el mismo), una cuenta suspendida y un id que
 * no existe. La segunda prueba cuenta las sentencias con el {@link MedidorDeConsultas} (solo las del hilo de la prueba); usa su
 * configuración para compartir el contexto de Spring con las otras pruebas que lo importan.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({TestcontainersConfiguration.class, MedidorDeConsultas.class})
class ObjetivosEnUnTableroIT {

    /** Miércoles 18 de noviembre de 2026, 10:00 en Lima: semana 7 de quien eligió su Día 1 el 5 de octubre. */
    private static final Instant AHORA = Instant.parse("2026-11-18T15:00:00Z");
    private static final String DIA_UNO = "2026-10-05";

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private RelojDePrueba reloj;

    @Autowired
    private ObjetivosDelAprendizFinder objetivos;
    @Autowired
    private RocasDelAprendizFinder rocas;
    @Autowired
    private ConsultarProgresoParticipanteRocksPort progreso;

    private final List<UUID> usuarios = new ArrayList<>();
    private UUID ana;
    private UUID beto;
    private UUID dani;
    private UUID mentorConPrograma;
    private UUID mentorSinPrograma;

    @BeforeEach
    void sembrar() {
        reloj.fijar(AHORA);
        ana = usuario("APRENDIZ", "Ana Pérez", "ACTIVO");
        beto = usuario("APRENDIZ", "Beto Álvarez", "ACTIVO");
        dani = usuario("APRENDIZ", "Dani Gómez", "ACTIVO");
        mentorConPrograma = usuario("MENTOR", "Marco Con Programa", "ACTIVO");
        mentorSinPrograma = usuario("MENTOR", "Nora Sin Programa", "ACTIVO");
        programa(ana, "ESCUELA");
        programa(beto, "ESCUELA");
        programa(dani, "DIPLOMADO");
        programa(mentorConPrograma, "ESCUELA");
    }

    @AfterEach
    void limpiar() {
        usuarios.reversed().forEach(id -> jdbc.update("DELETE FROM renaser.usuarios WHERE id = ?", id));
        usuarios.clear();
    }

    @Test
    @DisplayName("foco 11: los objetivos de cada persona salen idénticos a los del camino de antes (dos tableros y el progreso entero)")
    void losObjetivosSonLosMismosQueAntes() {
        UUID trabajo = maestra(ana, "TRABAJO", "Facturar S/ 1500");
        UUID cuerpo = maestra(ana, "CUERPO", "Volver a correr");
        maestra(ana, "RELACIONES", "Cenar en familia");
        jdbc.update("INSERT INTO renaser.rocas_mensuales (roca_maestra_id, numero_mes, titulo) VALUES (?, 2, 'Cerrar 2 ventas')", trabajo);
        jdbc.update("INSERT INTO renaser.rocas_semanales (roca_maestra_id, numero_semana, titulo) VALUES (?, 7, 'Enviar 3 propuestas')", trabajo);
        jdbc.update("INSERT INTO renaser.rocas_semanales (roca_maestra_id, numero_semana, titulo) VALUES (?, 7, 'Correr 5 km')", cuerpo);
        diaria(ana, "2026-11-16", "TRABAJO", 1, true);
        diaria(ana, "2026-11-16", "CUERPO", 1, false);
        diaria(ana, "2026-11-17", "TRABAJO", 1, true);
        diaria(ana, "2026-11-18", "CUERPO", 1, true);
        diaria(ana, "2026-11-18", "TRABAJO", 2, false);
        diaria(ana, "2026-11-19", "TRABAJO", 1, false);
        UUID deDani = maestra(dani, "TRABAJO", "Terminar el diplomado");
        jdbc.update("INSERT INTO renaser.rocas_semanales (roca_maestra_id, numero_semana, titulo) VALUES (?, 7, 'Leer el módulo 3')", deDani);
        diaria(dani, "2026-11-17", "TRABAJO", 1, true);
        UUID gaby = usuario("APRENDIZ", "Gaby Sin Día 1", "ACTIVO");
        jdbc.update("INSERT INTO renaser.participantes_programa (usuario_id, dia_programa, fecha_inicio, timezone) "
                + "VALUES (?, 0, DATE '2026-11-19', 'America/Lima')", gaby);
        UUID suspendida = usuario("APRENDIZ", "Sara Suspendida", "SUSPENDIDO");
        programa(suspendida, "ESCUELA");

        for (UUID persona : List.of(ana, beto, dani, gaby, mentorConPrograma, mentorSinPrograma, suspendida, UUID.randomUUID())) {
            UserId id = UserId.of(persona);
            Resultado antes = resultado(() -> comoAntes(id));
            Resultado ahora = resultado(() -> objetivos.objetivosDe(id));
            assertThat(ahora).as("los objetivos de %s", persona).isEqualTo(antes);
        }
        ObjetivosDelAprendiz deAna = objetivos.objetivosDe(UserId.of(ana));
        assertThat(deAna.semana()).as("la semana de Ana tiene objetivos y acciones que comparar").isNotNull();
        assertThat(deAna.semana().planificadas()).isEqualTo(5);
        assertThat(deAna.semana().cumplidas()).isEqualTo(3);
    }

    @Test
    @DisplayName("foco 11: los objetivos cuestan menos sentencias que el camino de antes y lo mismo con 1 objetivo semanal que con 3")
    void cuestaMenosYNoCreceConLasRocas() {
        UUID trabajo = maestra(ana, "TRABAJO", "Facturar S/ 1500");
        UUID cuerpo = maestra(ana, "CUERPO", "Volver a correr");
        UUID relaciones = maestra(ana, "RELACIONES", "Cenar en familia");
        jdbc.update("INSERT INTO renaser.rocas_semanales (roca_maestra_id, numero_semana, titulo) VALUES (?, 7, 'Enviar 3 propuestas')", trabajo);
        diaria(ana, "2026-11-17", "TRABAJO", 1, true);
        UserId persona = UserId.of(ana);
        objetivos.objetivosDe(persona);
        long conPocas = sentencias(() -> objetivos.objetivosDe(persona));
        long antes = sentencias(() -> comoAntes(persona));

        jdbc.update("INSERT INTO renaser.rocas_semanales (roca_maestra_id, numero_semana, titulo) VALUES (?, 7, 'Correr 5 km')", cuerpo);
        jdbc.update("INSERT INTO renaser.rocas_semanales (roca_maestra_id, numero_semana, titulo) VALUES (?, 7, 'Cenar 3 veces')", relaciones);
        diaria(ana, "2026-11-16", "CUERPO", 1, true);
        diaria(ana, "2026-11-18", "RELACIONES", 1, false);
        long conMuchas = sentencias(() -> objetivos.objetivosDe(persona));

        assertThat(conPocas).as("hubo sentencias que contar").isPositive();
        assertThat(conPocas).as("los objetivos (%s sentencias) cuestan menos que el camino de antes (%s)", conPocas, antes).isLessThan(antes);
        assertThat(conMuchas).as("sentencias con 3 objetivos semanales y 3 acciones contra 1 y 1").isEqualTo(conPocas);
    }

    /** Lo que hacía {@code ObjetivosDelAprendizService} antes del foco 11, con las lecturas públicas que no cambiaron. */
    private ObjetivosDelAprendiz comoAntes(UserId persona) {
        var noventaDias = rocas.objetivosDeNoventaDias(persona);
        List<ObjetivoDelMesDelEje> delMes = rocas.delMes(persona);
        ObjetivosDelMes mes = delMes.isEmpty() ? null
                : new ObjetivosDelMes(delMes.getFirst().numeroMes(), delMes.getFirst().diaDeCierre(), delMes);
        RocasDeLaSemana semana = rocas.deLaSemana(persona);
        ObjetivosDeLaSemana deLaSemana = null;
        if (!semana.rocas().isEmpty()) {
            List<DiaDeLaSemana> dias = rocas.progresoDeLaSemana(persona).dias();
            deLaSemana = new ObjetivosDeLaSemana(semana.numeroSemana(), semana.inicio(), semana.fin(),
                    semana.rocas().stream().map(roca -> new ObjetivoDeLaSemana(roca.eje(), roca.titulo())).toList(),
                    suma(dias, DiaDeLaSemana::total), suma(dias, DiaDeLaSemana::completadas));
        }
        ProgresoParticipanteRocks delPrograma = progreso.deParticipante(persona)
                .orElseThrow(() -> new NoSuchElementException("Participante no encontrado: " + persona));
        int numero = CortesDeFase.numeroDeFase(delPrograma.diaPrograma(), delPrograma.duracionDias());
        return new ObjetivosDelAprendiz(noventaDias, mes, deLaSemana, delPrograma.duracionDias(),
                new FaseDelPrograma(numero, CortesDeFase.inicioDeFase(numero, delPrograma.duracionDias()),
                        CortesDeFase.finDeFase(numero, delPrograma.duracionDias())));
    }

    private static int suma(List<DiaDeLaSemana> dias, Function<DiaDeLaSemana, Integer> valor) {
        return dias.stream().map(valor).filter(Objects::nonNull).mapToInt(Integer::intValue).sum();
    }

    /** La respuesta o el error (su clase y su mensaje): un camino que falla tiene que fallar igual que el otro. */
    private record Resultado(ObjetivosDelAprendiz valor, Class<?> error, String mensaje) {
    }

    private static Resultado resultado(Supplier<ObjetivosDelAprendiz> lectura) {
        try {
            return new Resultado(lectura.get(), null, null);
        } catch (RuntimeException e) {
            return new Resultado(null, e.getClass(), e.getMessage());
        }
    }

    private static long sentencias(Runnable accion) {
        String hilo = Thread.currentThread().getName();
        MedidorDeConsultas.reiniciar();
        accion.run();
        return MedidorDeConsultas.sentencias().stream().filter(sentencia -> sentencia.hilo().equals(hilo)).count();
    }

    private UUID usuario(String rol, String nombre, String estado) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO renaser.usuarios (id, email, nombre_completo, rol, estado)
                VALUES (?, ?, ?, CAST(? AS renaser.rol_usuario), CAST(? AS renaser.estado_usuario))
                """, id, "objetivos-" + id + "@renaser.test", nombre, rol, estado);
        FormacionesDePrueba.alPersonalLeAsignaLaEscuela(jdbc, id, rol);
        usuarios.add(id);
        return id;
    }

    /** El Día 1 elegido (programa activado) en la zona de Lima, en esa formación: el día 44 al 18/11. */
    private void programa(UUID persona, String formacion) {
        jdbc.update("INSERT INTO renaser.participantes_programa (usuario_id, dia_programa, fecha_inicio, programa_activado_en, "
                + "timezone, formacion) VALUES (?, 44, CAST(? AS date), CAST(? AS date) - 1, 'America/Lima', ?)",
                persona, DIA_UNO, DIA_UNO, formacion);
    }

    private UUID maestra(UUID persona, String eje, String objetivo) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO renaser.rocas_maestras (id, participante_id, eje, objetivo) VALUES (?, ?, ?::renaser.eje_objetivo, ?)",
                id, persona, eje, objetivo);
        return id;
    }

    private void diaria(UUID persona, String fecha, String eje, int posicion, boolean completada) {
        jdbc.update("""
                INSERT INTO renaser.rocas_diarias (participante_id, fecha, posicion, titulo, color, puntaje_impacto, eje, completada, completada_en)
                VALUES (?, CAST(? AS date), ?, 'Acción', CAST('VERDE' AS renaser.color_pareto), 5, CAST(? AS renaser.eje_objetivo), ?,
                        CASE WHEN ? THEN now() END)
                """, persona, fecha, posicion, eje, completada, completada);
    }
}
