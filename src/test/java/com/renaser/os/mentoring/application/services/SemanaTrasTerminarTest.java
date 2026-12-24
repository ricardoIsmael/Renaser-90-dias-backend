package com.renaser.os.mentoring.application.services;

import com.renaser.os.community.api.PublicacionMuroFinder;
import com.renaser.os.evidence.api.EntregasPorRegistroFinder;
import com.renaser.os.habits.api.EstadoObligacion;
import com.renaser.os.habits.api.ObligacionHabito;
import com.renaser.os.habits.api.ObligacionesHistoricasFinder;
import com.renaser.os.shared.domain.FixedClock;
import com.renaser.os.shared.domain.UserId;
import com.renaser.os.users.api.ParticipacionPrograma;
import com.renaser.os.users.api.ParticipacionProgramaFinder;
import com.renaser.os.users.api.UserSummaryFinder;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

// spec 065 FR-022
class SemanaTrasTerminarTest {

    private final UserId alumno = UserId.of(UUID.randomUUID());
    private final LocalDate ultimo = LocalDate.of(2026, 9, 7);

    private ObligacionHabito fila(LocalDate fecha, EstadoObligacion estado, boolean opcional) {
        return new ObligacionHabito(UUID.randomUUID(), alumno, fecha, 90, "Ritual", estado, false, opcional);
    }

    @Test
    void soloSeOcultaLoOpcionalNoHechoDespuesDelUltimoDia() {
        ObligacionesHistoricasFinder obligaciones = mock(ObligacionesHistoricasFinder.class);
        when(obligaciones.porParticipantesEntre(any(), any(), any())).thenReturn(List.of(
                fila(ultimo, EstadoObligacion.EXPIRADO, true),
                fila(ultimo.plusDays(1), EstadoObligacion.EXPIRADO, true),
                fila(ultimo.plusDays(1), EstadoObligacion.COMPLETADO, true)));
        ParticipacionPrograma participacion = mock(ParticipacionPrograma.class);
        when(participacion.zona()).thenReturn(ZoneId.of("America/Lima"));
        when(participacion.terminoEl()).thenReturn(ultimo);
        ArmadoDeLaSemana armado = new ArmadoDeLaSemana(obligaciones, mock(EntregasPorRegistroFinder.class),
                mock(ParticipacionProgramaFinder.class), mock(UserSummaryFinder.class),
                mock(PublicacionMuroFinder.class), FixedClock.at(Instant.parse("2026-09-09T15:00:00Z")));

        var semana = armado.armar(alumno, participacion, null, ultimo, ultimo.plusDays(1),
                Instant.parse("2026-09-09T15:00:00Z"));

        assertThat(semana.resumen().obligaciones()).isEqualTo(2);
        assertThat(semana.resumen().sinCumplir()).isEqualTo(1);
        assertThat(semana.resumen().cumplidas()).isEqualTo(1);
    }
}
