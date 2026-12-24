package com.renaser.os.notifications.application.services;

import com.renaser.os.notifications.application.ports.out.preferencia.LoadPreferenciasPort;
import com.renaser.os.notifications.domain.model.notificacion.TipoNotificacion;
import com.renaser.os.shared.domain.UserId;
import com.renaser.os.users.api.ParticipacionPrograma;
import com.renaser.os.users.api.ParticipacionProgramaFinder;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

// spec 065 FR-023
@ExtendWith(MockitoExtension.class)
class AvisosDeHabitosTrasTerminarTest {

    private final UserId persona = UserId.of(UUID.randomUUID());

    @Mock
    private ParticipacionProgramaFinder participaciones;
    @Mock
    private LoadPreferenciasPort preferencias;

    private void conPrograma(boolean terminado) {
        ParticipacionPrograma participacion = mock(ParticipacionPrograma.class);
        when(participacion.programaTerminado()).thenReturn(terminado);
        when(participaciones.deParticipante(persona)).thenReturn(Optional.of(participacion));
    }

    private boolean apagados() {
        return new AvisosDeHabitosTrasTerminar(participaciones, preferencias).apagadosPara(persona);
    }

    @Test
    void enElProgramaNoCambiaNada() {
        conPrograma(false);

        assertThat(apagados()).isFalse();
        verifyNoInteractions(preferencias);
    }

    // spec 065 FR-024
    @Test
    void terminadoYSinElegirQuedanApagados() {
        conPrograma(true);
        when(preferencias.habilitadaPara(persona, TipoNotificacion.HABITOS_TRAS_TERMINAR)).thenReturn(Optional.empty());

        assertThat(apagados()).isTrue();
    }

    // spec 065 FR-024
    @Test
    void siLosVuelveAPrenderLeLlegan() {
        conPrograma(true);
        when(preferencias.habilitadaPara(persona, TipoNotificacion.HABITOS_TRAS_TERMINAR)).thenReturn(Optional.of(true));

        assertThat(apagados()).isFalse();
    }
}
