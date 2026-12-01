package com.renaser.os.notifications.infrastructure.adapter.in.event;

import com.renaser.os.community.api.AcompanantesDelAprendizFinder;
import com.renaser.os.notifications.application.ports.in.notificacion.EmitirNotificacionUseCase;
import com.renaser.os.notifications.application.ports.in.notificacion.EmitirNotificacionUseCase.EmitirNotificacionCommand;
import com.renaser.os.notifications.domain.model.notificacion.TipoNotificacion;
import com.renaser.os.shared.domain.FixedClock;
import com.renaser.os.shared.domain.UserId;
import com.renaser.os.support.api.TicketMentorAbiertoEvent;
import com.renaser.os.users.api.UserRole;
import com.renaser.os.users.api.UserStatus;
import com.renaser.os.users.api.UserSummary;
import com.renaser.os.users.api.UserSummaryFinder;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * E-217: el aprendiz abria un ticket y el mentor no se enteraba. Contra el codigo viejo estos
 * tests no compilan siquiera: no existia ningun listener de {@link TicketMentorAbiertoEvent}.
 */
@ExtendWith(MockitoExtension.class)
class TicketMentorAbiertoNotificationListenerTest {

    @Mock
    private EmitirNotificacionUseCase emitirNotificacionUseCase;
    @Mock
    private AcompanantesDelAprendizFinder acompanantes;
    @Mock
    private UserSummaryFinder userSummaryFinder;

    private final UserId aprendiz = UserId.of(UUID.randomUUID());
    private final UserId mentor = UserId.of(UUID.randomUUID());
    private final UUID ticketId = UUID.randomUUID();
    private static final Instant AHORA = Instant.parse("2026-09-23T15:00:00Z");

    private TicketMentorAbiertoNotificationListener listener() {
        return new TicketMentorAbiertoNotificationListener(emitirNotificacionUseCase, acompanantes, userSummaryFinder,
                FixedClock.at(AHORA));
    }

    private TicketMentorAbiertoEvent evento() {
        return new TicketMentorAbiertoEvent(ticketId, aprendiz, AHORA);
    }

    private void aprendizLlamado(String nombre) {
        when(userSummaryFinder.findById(aprendiz)).thenReturn(Optional.of(
                new UserSummary(aprendiz, nombre, null, UserRole.TRAINEE, UserStatus.ACTIVE)));
    }

    private EmitirNotificacionCommand comandoEmitido() {
        ArgumentCaptor<EmitirNotificacionCommand> captor = ArgumentCaptor.forClass(EmitirNotificacionCommand.class);
        verify(emitirNotificacionUseCase).emitir(captor.capture());
        return captor.getValue();
    }

    @Test
    @DisplayName("con mentor que lo acompaña hoy: le llega UNA notificacion TICKET_ABIERTO, con el ticket como clave")
    void avisaAlMentorQueLoAcompana() {
        when(acompanantes.acompanantesDe(aprendiz, AHORA)).thenReturn(Set.of(mentor));
        aprendizLlamado("Ana Quispe");

        listener().on(evento());

        EmitirNotificacionCommand comando = comandoEmitido();
        assertThat(comando.usuarioId()).isEqualTo(mentor);
        assertThat(comando.tipo()).isEqualTo(TipoNotificacion.TICKET_ABIERTO);
        // El indice unico (usuario, tipo, origen) descarta la reentrega del outbox (C-7).
        assertThat(comando.origenEventoId()).isEqualTo(ticketId);
        assertThat(comando.cuerpo()).contains("Ana Quispe");
    }

    @Test
    @DisplayName("sin nadie que lo acompañe hoy: no se avisa a nadie, ni se inventa otro destinatario")
    void sinMentorNoEmiteNada() {
        when(acompanantes.acompanantesDe(aprendiz, AHORA)).thenReturn(Set.of());

        listener().on(evento());

        verify(emitirNotificacionUseCase, never()).emitir(any());
    }

    @Test
    @DisplayName("#169: con más de un acompañante vigente (mentor y guía, o dos mentores) el aviso le llega a cada uno, una vez, y a nadie más")
    void avisaATodosLosQueLoAcompanan() {
        UserId guia = UserId.of(UUID.randomUUID());
        when(acompanantes.acompanantesDe(aprendiz, AHORA)).thenReturn(Set.of(mentor, guia));
        aprendizLlamado("Ana Quispe");

        listener().on(evento());

        ArgumentCaptor<EmitirNotificacionCommand> captor = ArgumentCaptor.forClass(EmitirNotificacionCommand.class);
        verify(emitirNotificacionUseCase, org.mockito.Mockito.times(2)).emitir(captor.capture());
        assertThat(captor.getAllValues()).extracting(EmitirNotificacionCommand::usuarioId).containsExactlyInAnyOrder(mentor, guia);
        assertThat(captor.getAllValues()).allSatisfy(c -> assertThat(c.origenEventoId()).isEqualTo(ticketId));
    }

    /**
     * El evento no trae el texto del bloqueo, y asi tiene que seguir: el cuerpo sale tambien por
     * push a la pantalla bloqueada del mentor. Se fija el texto exacto para que nadie lo "enriquezca"
     * con el contenido del ticket sin pasar por aca.
     */
    @Test
    @DisplayName("el texto solo dice quien abrio el ticket, nunca su contenido")
    void elTextoNoLlevaElContenidoDelTicket() {
        when(acompanantes.acompanantesDe(aprendiz, AHORA)).thenReturn(Set.of(mentor));
        aprendizLlamado("Ana Quispe");

        listener().on(evento());

        EmitirNotificacionCommand comando = comandoEmitido();
        assertThat(comando.titulo()).isEqualTo("Nueva consulta de un aprendiz");
        assertThat(comando.cuerpo()).isEqualTo("Ana Quispe te hizo una consulta y espera tu respuesta.");
    }

    @Test
    @DisplayName("sin nombre conocido del aprendiz, el aviso sale igual con un texto generico")
    void sinNombreUsaTextoGenerico() {
        when(acompanantes.acompanantesDe(aprendiz, AHORA)).thenReturn(Set.of(mentor));
        when(userSummaryFinder.findById(aprendiz)).thenReturn(Optional.empty());

        listener().on(evento());

        assertThat(comandoEmitido().cuerpo()).isEqualTo("Un aprendiz te hizo una consulta y espera tu respuesta.");
    }
}
