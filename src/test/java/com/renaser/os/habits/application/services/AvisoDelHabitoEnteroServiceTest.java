package com.renaser.os.habits.application.services;

import com.renaser.os.habits.application.ports.out.habito.LoadHabitoPort;
import com.renaser.os.habits.application.ports.out.horario.LoadHorarioHabitoPort;
import com.renaser.os.habits.application.ports.out.participante.ConsultarProgresoParticipanteHabitsPort;
import com.renaser.os.habits.application.ports.out.participante.ConsultarProgresoParticipanteHabitsPort.ProgresoParticipanteHabits;
import com.renaser.os.habits.application.ports.out.participante.ConsultarProgresoParticipanteHabitsPort.RolParticipante;
import com.renaser.os.habits.application.ports.out.preferencia.HistorialCambioHorarioPort;
import com.renaser.os.habits.application.ports.out.preferencia.LoadCambioHorarioPendientePort;
import com.renaser.os.habits.application.ports.out.preferencia.LoadPreferenciaHorarioPort;
import com.renaser.os.habits.application.ports.out.preferencia.SaveCambioHorarioPendientePort;
import com.renaser.os.habits.application.ports.out.preferencia.SavePreferenciaHorarioPort;
import com.renaser.os.habits.application.ports.out.registro.LoadRegistroHabitoPort;
import com.renaser.os.habits.domain.model.habito.ExigenciaEvidencia;
import com.renaser.os.habits.domain.model.habito.Habito;
import com.renaser.os.habits.domain.model.habito.HabitoId;
import com.renaser.os.habits.domain.model.habito.TipoHabito;
import com.renaser.os.habits.domain.model.preferencia.CambioHorarioPendiente;
import com.renaser.os.habits.domain.model.preferencia.PreferenciaHorario;
import com.renaser.os.shared.domain.FixedClock;
import com.renaser.os.shared.domain.NotAuthorizedException;
import com.renaser.os.shared.domain.UserId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * D-373 (2026-12-21): el aviso del hábito ENTERO, sin su hora. Es lo que prende y apaga «la alarma del hábito» desde la app. NO consume el cupo semanal
 * de reacomodos: prender o callar una alarma no reacomoda ningún horario, igual que la combinación (spec 009) y el aviso de un día (spec 008).
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AvisoDelHabitoEnteroServiceTest {

    private static final FixedClock CLOCK = FixedClock.at(Instant.parse("2026-12-21T15:00:00Z"));
    private static final UserId ACTOR = UserId.of(UUID.randomUUID());

    @Mock ConsultarProgresoParticipanteHabitsPort progresoPort;
    @Mock LoadHabitoPort loadHabitoPort;
    @Mock LoadHorarioHabitoPort loadHorarioPort;
    @Mock LoadPreferenciaHorarioPort loadPreferenciaPort;
    @Mock SavePreferenciaHorarioPort savePreferenciaPort;
    @Mock SaveCambioHorarioPendientePort saveCambioPendientePort;
    @Mock LoadCambioHorarioPendientePort loadCambioPendientePort;
    @Mock HistorialCambioHorarioPort historialPort;
    @Mock LoadRegistroHabitoPort loadRegistroPort;

    private PreferenciaHorarioService service;
    private Habito habito;

    @BeforeEach
    void setUp() {
        service = new PreferenciaHorarioService(progresoPort, loadHabitoPort, loadHorarioPort, loadPreferenciaPort,
                savePreferenciaPort, saveCambioPendientePort, loadCambioPendientePort, historialPort, loadRegistroPort, CLOCK);
        habito = Habito.crearDeSistema(HabitoId.of(UUID.randomUUID()), "Gimnasio", TipoHabito.CHECKBOX, "CUERPO",
                ExigenciaEvidencia.OPCIONAL, CLOCK.now());
        when(loadHabitoPort.byId(habito.id())).thenReturn(Optional.of(habito));
        // Día 40 del programa, fuera de la semana de acomodo libre: acá el cupo SÍ cobraría.
        when(progresoPort.deParticipante(ACTOR)).thenReturn(Optional.of(
                new ProgresoParticipanteHabits(40, "America/Lima", RolParticipante.TRAINEE, false, false)));
        when(loadCambioPendientePort.porParticipanteYHabito(any(), any())).thenReturn(Optional.empty());
    }

    private PreferenciaHorario conPreferencia(boolean activo, List<Integer> antelaciones) {
        var general = PreferenciaHorario.crear(ACTOR, habito.id(), LocalTime.of(7, 0), null, CLOCK.now());
        general.actualizarRecordatorioConAntelaciones(activo, antelaciones, CLOCK.now());
        when(loadPreferenciaPort.porParticipanteYHabito(ACTOR, habito.id())).thenReturn(Optional.of(general));
        return general;
    }

    private PreferenciaHorario laGuardada() {
        var guardada = ArgumentCaptor.forClass(PreferenciaHorario.class);
        verify(savePreferenciaPort).save(guardada.capture());
        return guardada.getValue();
    }

    @Test
    @DisplayName("Con el cupo de la semana lleno se prende igual: guarda el aviso, no toca la hora y no mira ni escribe el historial")
    void prendeSinCupoYSinTocarLaHora() {
        var general = conPreferencia(false, List.of());
        when(historialPort.distintosHabitosCambiadosDesde(any(), any())).thenReturn(List.of(
                HabitoId.of(UUID.randomUUID()), HabitoId.of(UUID.randomUUID()), HabitoId.of(UUID.randomUUID())));

        service.fijarRecordatorio(ACTOR, habito.id(), true, List.of(0, 10), true);

        assertThat(laGuardada()).isSameAs(general);
        assertThat(general.recordatorioActivo()).isTrue();
        assertThat(general.antelacionesRecordatorio()).as("de la más temprana a la más tardía").containsExactly(10, 0);
        assertThat(general.minutosRecordatorio()).as("lo que leen las versiones anteriores de la app").isEqualTo(10);
        assertThat(general.horaDisparo()).isEqualTo(LocalTime.of(7, 0));
        verifyNoInteractions(historialPort);
    }

    @Test
    @DisplayName("Apagar deja el aviso en ninguno, aunque venga una lista")
    void apaga() {
        var general = conPreferencia(true, List.of(10));

        service.fijarRecordatorio(ACTOR, habito.id(), false, List.of(30), true);

        assertThat(general.recordatorioActivo()).isFalse();
        assertThat(general.antelacionesRecordatorio()).isNull();
        assertThat(general.minutosRecordatorio()).isNull();
    }

    @Test
    @DisplayName("Para todos los días suelta los avisos propios de la semana; si no, esos días conservan el suyo")
    void losDiasConAvisoPropio() {
        conPreferencia(true, List.of(10));

        service.fijarRecordatorio(ACTOR, habito.id(), true, List.of(5), false);
        verify(savePreferenciaPort, never()).soltarRecordatoriosDeLaSemana(any(), any(), any());

        service.fijarRecordatorio(ACTOR, habito.id(), true, List.of(5), true);
        verify(savePreferenciaPort).soltarRecordatoriosDeLaSemana(ACTOR, habito.id(), CLOCK.now());
    }

    /** Sin fila no hay hora que congelar: nace sin hora, así sigue la del catálogo. */
    @Test
    @DisplayName("Sin preferencia previa crea una sin hora")
    void sinPreferenciaCreaUnaSinHora() {
        when(loadPreferenciaPort.porParticipanteYHabito(ACTOR, habito.id())).thenReturn(Optional.empty());

        service.fijarRecordatorio(ACTOR, habito.id(), true, List.of(0), true);

        var guardada = laGuardada();
        assertThat(guardada.horaDisparo()).isNull();
        assertThat(guardada.horaLimite()).isNull();
        assertThat(guardada.antelacionesRecordatorio()).containsExactly(0);
    }

    /** El pendiente guarda el aviso que había al programar la hora y la promoción lo vuelve a escribir: apagar hoy la alarma la revivía mañana. */
    @Test
    @DisplayName("Un cambio de hora programado conserva su hora y su fecha, y deja de traer su propio aviso")
    void elCambioProgramadoSueltaSuAviso() {
        conPreferencia(true, List.of(10));
        when(loadCambioPendientePort.porParticipanteYHabito(ACTOR, habito.id())).thenReturn(Optional.of(CambioHorarioPendiente.programar(
                ACTOR, habito.id(), LocalTime.of(9, 30), null, true, 10, LocalDate.of(2026, 12, 22), CLOCK.now())));

        service.fijarRecordatorio(ACTOR, habito.id(), false, null, true);

        var pendiente = ArgumentCaptor.forClass(CambioHorarioPendiente.class);
        verify(saveCambioPendientePort).save(pendiente.capture());
        assertThat(pendiente.getValue().recordatorioActivo()).isNull();
        assertThat(pendiente.getValue().minutosRecordatorio()).isNull();
        assertThat(pendiente.getValue().horaDisparo()).isEqualTo(LocalTime.of(9, 30));
        assertThat(pendiente.getValue().fechaEfectiva()).isEqualTo(LocalDate.of(2026, 12, 22));
    }

    @Test
    @DisplayName("Un aviso activo sin antelaciones, o fuera de rango, se rechaza sin escribir nada")
    void elPedidoInvalidoNoEscribe() {
        conPreferencia(true, List.of(10));

        assertThatThrownBy(() -> service.fijarRecordatorio(ACTOR, habito.id(), true, List.of(), true)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.fijarRecordatorio(ACTOR, habito.id(), true, null, true)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.fijarRecordatorio(ACTOR, habito.id(), true, List.of(-5), true)).isInstanceOf(IllegalArgumentException.class);

        verifyNoInteractions(savePreferenciaPort, saveCambioPendientePort);
    }

    @Test
    @DisplayName("Una cuenta suspendida no puede, y un hábito que no existe es 404")
    void suspendidaEInexistente() {
        when(progresoPort.deParticipante(ACTOR)).thenReturn(Optional.of(
                new ProgresoParticipanteHabits(40, "America/Lima", RolParticipante.TRAINEE, true, false)));
        assertThatThrownBy(() -> service.fijarRecordatorio(ACTOR, habito.id(), true, List.of(0), true)).isInstanceOf(NotAuthorizedException.class);

        assertThatThrownBy(() -> service.fijarRecordatorio(ACTOR, HabitoId.of(UUID.randomUUID()), true, List.of(0), true))
                .isInstanceOf(NoSuchElementException.class);
        verifyNoInteractions(savePreferenciaPort);
    }
}
