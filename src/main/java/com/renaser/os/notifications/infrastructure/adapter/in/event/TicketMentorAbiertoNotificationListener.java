package com.renaser.os.notifications.infrastructure.adapter.in.event;

import com.renaser.os.community.api.AcompanantesDelAprendizFinder;
import com.renaser.os.notifications.application.ports.in.notificacion.EmitirNotificacionUseCase;
import com.renaser.os.notifications.application.ports.in.notificacion.EmitirNotificacionUseCase.EmitirNotificacionCommand;
import com.renaser.os.notifications.domain.model.notificacion.TipoNotificacion;
import com.renaser.os.shared.domain.Clock;
import com.renaser.os.shared.domain.UserId;
import com.renaser.os.support.api.TicketMentorAbiertoEvent;
import com.renaser.os.users.api.UserSummary;
import com.renaser.os.users.api.UserSummaryFinder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

import java.util.Set;

/**
 * Le avisa al mentor que acompaña hoy a un aprendiz que le abrio un ticket (E-217: hasta aca el evento
 * se publicaba y nadie lo escuchaba, y el mentor solo se enteraba si entraba a su bandeja).
 *
 * <p><b>A quien.</b> A quienes acompañan HOY al aprendiz según la asignación vigente de su grupo (su mentor y, en la recepción, sus
 * guías): es el mismo criterio con el que {@code support} decide quien puede responder ese ticket, y el mismo que la lista de «los míos»
 * del mentor. <b>Corregido 2026-12-01 (#169, misma causa que #167).</b> Decía «al {@code mentorId} de la participacion del aprendiz»
 * ({@code participantes_programa.mentor_id}), que puede estar vacío —y entonces el aviso no le llegaba a nadie— o ser de un mentor
 * anterior —y le llegaba a quien ya no lo acompaña—. Ese campo no se usa ni como respaldo. Sin nadie que lo acompañe (el aprendiz
 * todavía no tiene grupo, o su grupo no está corriendo) no se avisa a nadie: elegir otro destinatario (ADMIN, el lider de celula) es una
 * decision de producto que no esta tomada, y se registra en INFO para que el caso quede a la vista.
 *
 * <p><b>Que dice.</b> Solo quien lo abrio. Nunca el texto del bloqueo: es contenido personal, y el
 * mismo cuerpo sale por push a la pantalla bloqueada del mentor. El detalle se lee dentro de la
 * app, contra un endpoint que revalida que siga siendo su mentor.
 *
 * <p>El id del ticket viaja como {@code origenEventoId}: el indice unico de {@code notificaciones}
 * descarta la segunda entrega del outbox de Modulith, que es at-least-once (C-7).
 */
@Component
class TicketMentorAbiertoNotificationListener {

    private static final Logger log = LoggerFactory.getLogger(TicketMentorAbiertoNotificationListener.class);

    private static final String TITULO = "Nueva consulta de un aprendiz";
    private static final String QUIEN_SIN_NOMBRE = "Un aprendiz";

    private final EmitirNotificacionUseCase emitirNotificacionUseCase;
    private final AcompanantesDelAprendizFinder acompanantes;
    private final UserSummaryFinder userSummaryFinder;
    private final Clock clock;

    TicketMentorAbiertoNotificationListener(EmitirNotificacionUseCase emitirNotificacionUseCase,
                                             AcompanantesDelAprendizFinder acompanantes,
                                             UserSummaryFinder userSummaryFinder, Clock clock) {
        this.emitirNotificacionUseCase = emitirNotificacionUseCase;
        this.acompanantes = acompanantes;
        this.userSummaryFinder = userSummaryFinder;
        this.clock = clock;
    }

    @ApplicationModuleListener
    void on(TicketMentorAbiertoEvent event) {
        Set<UserId> destinatarios = acompanantes.acompanantesDe(event.participanteId(), clock.now());
        if (destinatarios.isEmpty()) {
            log.info("[notifications.TicketMentorAbiertoNotificationListener] ticket {} abierto por un aprendiz "
                    + "que nadie acompaña hoy: no se avisa a nadie", event.ticketId());
            return;
        }
        String cuerpo = cuerpo(event.participanteId());
        for (UserId destinatario : destinatarios) {
            emitirNotificacionUseCase.emitir(new EmitirNotificacionCommand(destinatario, TipoNotificacion.TICKET_ABIERTO,
                    TITULO, cuerpo, null, event.ticketId()));
        }
    }

    private String cuerpo(UserId participanteId) {
        String quien = userSummaryFinder.findById(participanteId)
                .map(UserSummary::fullName)
                .filter(nombre -> !nombre.isBlank())
                .orElse(QUIEN_SIN_NOMBRE);
        return quien + " te hizo una consulta y espera tu respuesta.";
    }
}
