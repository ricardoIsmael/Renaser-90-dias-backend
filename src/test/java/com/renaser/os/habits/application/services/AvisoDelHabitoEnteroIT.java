package com.renaser.os.habits.application.services;

import com.renaser.os.RelojDePrueba;
import com.renaser.os.TestcontainersConfiguration;
import com.renaser.os.habits.application.ports.in.preferencia.ConsultarPreferenciasHorarioUseCase;
import com.renaser.os.habits.application.ports.in.preferencia.ConsultarPreferenciasHorarioUseCase.HorarioDeHabito;
import com.renaser.os.habits.application.ports.in.preferencia.EditarHorarioSemanalUseCase;
import com.renaser.os.habits.application.ports.in.preferencia.EditarPreferenciaHorarioUseCase;
import com.renaser.os.habits.application.ports.in.preferencia.EditarPreferenciaHorarioUseCase.EditarPreferenciaHorarioCommand;
import com.renaser.os.habits.application.ports.in.preferencia.PromoverCambiosHorarioProgramadosUseCase;
import com.renaser.os.habits.domain.model.habito.HabitoId;
import com.renaser.os.habits.domain.model.preferencia.SemanaDelHabito;
import com.renaser.os.shared.domain.UserId;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * D-373, contra Postgres real: «la alarma del hábito» se prende y se apaga de una vez para toda la semana, sin gastar el cupo, y lo que se eligió hoy
 * sigue valiendo cuando mañana rige el cambio de hora que ya estaba programado.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class AvisoDelHabitoEnteroIT {

    /** Martes 22/12/2026, 10:00 en Lima. */
    private static final Instant HOY_A_LAS_10 = Instant.parse("2026-12-22T15:00:00Z");
    private static final LocalDate MANANA = LocalDate.of(2026, 12, 23);

    @Autowired
    private RelojDePrueba reloj;
    @Autowired
    private EditarPreferenciaHorarioUseCase preferencias;
    @Autowired
    private EditarHorarioSemanalUseCase semanal;
    @Autowired
    private ConsultarPreferenciasHorarioUseCase consultar;
    @Autowired
    private PromoverCambiosHorarioProgramadosUseCase promover;
    @Autowired
    private JdbcTemplate jdbc;

    private UserId persona;
    private HabitoId habito;

    @BeforeEach
    void sembrar() {
        reloj.fijar(HOY_A_LAS_10);
        persona = UserId.of(UUID.randomUUID());
        habito = HabitoId.of(UUID.randomUUID());
        jdbc.update("""
                INSERT INTO renaser.usuarios (id, email, nombre_completo, rol, estado)
                VALUES (?, ?, 'Fixture D-373', CAST('APRENDIZ' AS renaser.rol_usuario), 'ACTIVO')
                """, persona.value(), persona + "@renaser.test");
        // Día 40: fuera de la semana de acomodo libre, el cupo de cambios de hora cuenta.
        jdbc.update("INSERT INTO renaser.participantes_programa (usuario_id, dia_programa, timezone) VALUES (?, 40, 'America/Lima')",
                persona.value());
        jdbc.update("""
                INSERT INTO renaser.habitos (id, ambito, participante_id, titulo, tipo, categoria_clave)
                VALUES (?, CAST('PERSONAL' AS renaser.ambito_habito), ?, 'Nadar', CAST('CHECKBOX' AS renaser.tipo_habito), 'CUERPO')
                """, habito.value(), persona.value());
        jdbc.update("INSERT INTO renaser.horarios_habito (habito_id, dia_inicio, tipo_dia, hora_disparo) VALUES (?, 1, "
                + "CAST('TODOS' AS renaser.tipo_dia), '07:00')", habito.value());
    }

    @AfterEach
    void limpiar() {
        jdbc.update("DELETE FROM renaser.usuarios WHERE id = ?", persona.value());
    }

    private HorarioDeHabito elHabito() {
        return consultar.consultar(persona).habitos().stream().filter(h -> h.habitoId().equals(habito)).findFirst().orElseThrow();
    }

    private List<List<Integer>> avisosDeLaSemana() {
        return elHabito().diasDeLaSemana().stream().map(d -> d.recordatorio().antelaciones()).toList();
    }

    private int filasDeLaSemana() {
        Integer filas = jdbc.queryForObject("SELECT COUNT(*) FROM renaser.horario_semanal_habito WHERE participante_id = ? AND habito_id = ?",
                Integer.class, persona.value(), habito.value());
        return filas == null ? 0 : filas;
    }

    @Test
    @DisplayName("Prender y apagar vale para los siete días, no gasta el cupo y no cambia la hora")
    void vaParaTodaLaSemanaYSinCupo() {
        preferencias.fijarRecordatorio(persona, habito, true, List.of(0), true);

        assertThat(avisosDeLaSemana()).hasSize(7).allMatch(a -> a.equals(List.of(0)));
        assertThat(elHabito().horaDisparo()).as("sigue la hora del catálogo").isEqualTo(LocalTime.of(7, 0));
        assertThat(consultar.consultar(persona).cuota().cambiosUsados()).isZero();

        preferencias.fijarRecordatorio(persona, habito, false, null, true);

        assertThat(avisosDeLaSemana()).allMatch(List::isEmpty);
        assertThat(elHabito().recordatorioActivo()).isFalse();
        assertThat(consultar.consultar(persona).cuota().cambiosUsados()).isZero();
    }

    @Test
    @DisplayName("Los días con aviso propio lo sueltan; el que además tenía su hora la conserva, y no quedan filas vacías")
    void sueltaLosAvisosPropiosYConservaLaHora() {
        preferencias.fijarRecordatorio(persona, habito, true, List.of(10), true);
        semanal.fijarRecordatorio(persona, habito, DayOfWeek.SATURDAY, true, List.of(30));
        semanal.fijar(persona, habito, DayOfWeek.SUNDAY, LocalTime.of(9, 0), null);
        semanal.fijarRecordatorio(persona, habito, DayOfWeek.SUNDAY, false, null);
        assertThat(filasDeLaSemana()).isEqualTo(2);

        preferencias.fijarRecordatorio(persona, habito, true, List.of(5), false);
        assertThat(avisosDeLaSemana().get(5)).as("sin «todos los días», el sábado conserva el suyo").containsExactly(30);
        assertThat(avisosDeLaSemana().get(6)).as("y el domingo sigue callado").isEmpty();

        preferencias.fijarRecordatorio(persona, habito, true, List.of(5), true);
        assertThat(avisosDeLaSemana()).allMatch(a -> a.equals(List.of(5)));
        assertThat(elHabito().diasDeLaSemana()).filteredOn(d -> d.diaSemana() == DayOfWeek.SUNDAY).extracting(SemanaDelHabito.Dia::horaDisparo)
                .containsExactly(LocalTime.of(9, 0));
        assertThat(filasDeLaSemana()).as("queda solo la del domingo, por su hora").isEqualTo(1);
    }

    /** Falla si el pendiente conserva su aviso: esa noche la promoción lo volvía a escribir y la alarma apagada revivía. */
    @Test
    @DisplayName("Apagada hoy con un cambio de hora para mañana: mañana rige la hora nueva y la alarma sigue apagada")
    void elCambioProgramadoNoLaRevive() {
        preferencias.editar(new EditarPreferenciaHorarioCommand(persona, habito, LocalTime.of(9, 30), null, true, null, null, List.of(10)));
        assertThat(elHabito().cambioProgramado().fechaEfectiva()).isEqualTo(MANANA);

        preferencias.fijarRecordatorio(persona, habito, false, null, true);
        assertThat(elHabito().cambioProgramado().horaDisparo()).as("la hora programada no se pierde").isEqualTo(LocalTime.of(9, 30));
        reloj.fijar(HOY_A_LAS_10.plusSeconds(24 * 3600));
        assertThat(promover.promoverLosDe(persona, MANANA)).isEqualTo(1);

        assertThat(elHabito().horaDisparo()).isEqualTo(LocalTime.of(9, 30));
        assertThat(elHabito().recordatorioActivo()).isFalse();
        assertThat(avisosDeLaSemana()).allMatch(List::isEmpty);
    }
}
