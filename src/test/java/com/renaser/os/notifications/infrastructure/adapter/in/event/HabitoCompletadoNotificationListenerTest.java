package com.renaser.os.notifications.infrastructure.adapter.in.event;

import com.renaser.os.habits.api.HabitoCompletadoEvent;
import com.renaser.os.notifications.application.ports.in.notificacion.EmitirNotificacionUseCase;
import com.renaser.os.notifications.application.ports.in.notificacion.EmitirNotificacionUseCase.EmitirNotificacionCommand;
import com.renaser.os.notifications.domain.model.notificacion.EntregaPush;
import com.renaser.os.notifications.domain.model.notificacion.TipoNotificacion;
import com.renaser.os.notifications.application.services.AvisosDeHabitosTrasTerminar;
import com.renaser.os.shared.domain.UserId;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;

/** Unit puro (sin Spring): confirma que el listener traduce el evento a un
 * {@link EmitirNotificacionCommand} correcto — la prueba de que el MECANISMO de outbox
 * realmente entrega el evento vive en {@link NotificationsEventOutboxIT} (Testcontainers). */
@ExtendWith(MockitoExtension.class)
class HabitoCompletadoNotificationListenerTest {

    @Mock
    private EmitirNotificacionUseCase emitirNotificacionUseCase;

    @Mock
    private AvisosDeHabitosTrasTerminar trasTerminar;

    // spec 065 FR-023
    @Test
    void conElProgramaTerminadoYLosAvisosApagadosNoHayLogro() {
        UserId participante = UserId.of(UUID.randomUUID());
        org.mockito.Mockito.when(trasTerminar.apagadosPara(participante)).thenReturn(true);

        new HabitoCompletadoNotificationListener(emitirNotificacionUseCase, trasTerminar)
                .on(new HabitoCompletadoEvent(UUID.randomUUID(), participante, UUID.randomUUID(), 10, Instant.now()));

        org.mockito.Mockito.verifyNoInteractions(emitirNotificacionUseCase);
    }

    @Test
    void traduceElEventoAUnaNotificacionDeLogroConLosPuntosOtorgados() {
        var listener = new HabitoCompletadoNotificationListener(emitirNotificacionUseCase, trasTerminar);
        UserId participante = UserId.of(UUID.randomUUID());
        UUID registroId = UUID.randomUUID();
        var event = new HabitoCompletadoEvent(registroId, participante, UUID.randomUUID(), 10, Instant.now());

        listener.on(event);

        ArgumentCaptor<EmitirNotificacionCommand> captor = ArgumentCaptor.forClass(EmitirNotificacionCommand.class);
        // D-184 (E-303): logro de todos los dias, solo bandeja. El codigo viejo llamaba a emitir()
        // sin entrega, es decir con push a todos los dispositivos.
        verify(emitirNotificacionUseCase).emitir(captor.capture(), eq(EntregaPush.NINGUNO));
        assertThat(captor.getValue().usuarioId()).isEqualTo(participante);
        assertThat(captor.getValue().tipo()).isEqualTo(TipoNotificacion.LOGRO_DESBLOQUEADO);
        assertThat(captor.getValue().cuerpo()).contains("10");
        // C-7: registroId viaja como origenEventoId -- es la clave que deduplica una redelivery.
        assertThat(captor.getValue().origenEventoId()).isEqualTo(registroId);
    }
}
