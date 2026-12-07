package com.renaser.os.notifications.infrastructure.adapter.in.event;

import com.renaser.os.chat.api.AvisosDeMensajesFinder;
import com.renaser.os.chat.api.AvisosDeMensajesFinder.AvisoDeMensaje;
import com.renaser.os.chat.api.AvisosDeMensajesFinder.Destinatario;
import com.renaser.os.chat.api.MensajeDeChatGuardadoEvent;
import com.renaser.os.notifications.application.ports.in.notificacion.EmitirNotificacionUseCase;
import com.renaser.os.notifications.application.ports.in.notificacion.EmitirNotificacionUseCase.EmitirNotificacionCommand;
import com.renaser.os.notifications.domain.model.chat.ContenidoDelMensaje;
import com.renaser.os.notifications.domain.model.chat.RedaccionDelMensajeDeChat;
import com.renaser.os.notifications.domain.model.notificacion.TipoNotificacion;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Avisa con un push de cada mensaje nuevo de chat (D-221, pedido del dueño del 29/09: «que los chats
 * tengan notificación con el sonido tipo WhatsApp»). Hasta acá el tipo {@code MENSAJE_CHAT} existía y
 * nadie lo emitía: un mensaje no avisaba a nadie.
 *
 * <p>Quién recibe lo resuelve {@code chat} ({@link AvisosDeMensajesFinder}: participantes con la
 * regla de acceso de cada chat, menos el autor y menos quien lo tiene abierto). La preferencia
 * («Mensajes» en Yo → Notificaciones), la cuenta suspendida y el envío después del commit los pone el
 * camino de siempre, ahora en lote: {@code NotificacionService.emitirEnLote}.
 *
 * <p><b>Un solo llamado para todos (plan de escala, foco 6a, E-706).</b> Antes era un {@code emitir} por
 * destinatario, ≈ 8 sentencias cada uno: un mensaje en la comunidad general con 10.000 inscritos eran
 * ~80.000 sentencias, fuera del pedido pero en el mismo pool de conexiones. Los textos se arman acá, uno por
 * persona (el nombre del chat y los sin leer son de cada una), y {@code emitirEnLote} lee, guarda y empuja
 * por lotes. Las mismas personas reciben el mismo aviso que antes.
 *
 * <p><b>Idempotente ante un reintento del outbox:</b> el {@code origenEventoId} es el id del mensaje,
 * y el índice único de {@code notificaciones} es por (usuario, tipo, origen): cada persona recibe UN
 * aviso por mensaje aunque el evento se entregue dos veces.
 *
 * <p>La fila no se ve en la campana: la bandeja de avisos deja afuera {@code MENSAJE_CHAT} (el chat
 * tiene sus propios no leídos) y la purga la borra a los {@code Notificacion.RETENCION_MENSAJES_CHAT_DIAS}.
 */
@Component
class MensajeDeChatNotificationListener {

    private static final Logger log = LoggerFactory.getLogger(MensajeDeChatNotificationListener.class);

    private final AvisosDeMensajesFinder avisosDeMensajes;
    private final EmitirNotificacionUseCase emitirNotificacionUseCase;

    MensajeDeChatNotificationListener(AvisosDeMensajesFinder avisosDeMensajes,
                                      EmitirNotificacionUseCase emitirNotificacionUseCase) {
        this.avisosDeMensajes = avisosDeMensajes;
        this.emitirNotificacionUseCase = emitirNotificacionUseCase;
    }

    @ApplicationModuleListener
    void on(MensajeDeChatGuardadoEvent event) {
        var aviso = avisosDeMensajes.avisoDe(event.mensajeId());
        if (aviso.isEmpty()) {
            log.debug("[notifications.MensajeDeChat] el mensaje {} ya no existe: no se avisa", event.mensajeId());
            return;
        }
        List<EmitirNotificacionCommand> avisos = new ArrayList<>();
        for (Destinatario destinatario : aviso.get().destinatarios()) {
            // D-223: la tarjeta diaria del semáforo avisa solo al aprendiz, no al staff del soporte.
            if (event.alcanzaA(destinatario.usuarioId().value())) {
                avisoPara(aviso.get(), destinatario, event).ifPresent(avisos::add);
            }
        }
        if (avisos.isEmpty()) {
            return;
        }
        try {
            emitirNotificacionUseCase.emitirEnLote(avisos);
        } catch (RuntimeException e) {
            // Como antes con cada destinatario: el fallo se registra y el evento no se reintenta. Un lote que falla dentro de
            // emitirEnLote ya se reintentó de a uno; aquí solo llega lo que corta a todos (las notificaciones apagadas).
            log.warn("[notifications.MensajeDeChat] no se pudo avisar del mensaje {} a {} personas: {}",
                    event.mensajeId(), avisos.size(), e.getMessage());
        }
    }

    /** El texto de cada persona. Uno que no se puede redactar no deja sin aviso a los demás (la comunidad son cientos). */
    private Optional<EmitirNotificacionCommand> avisoPara(AvisoDeMensaje aviso, Destinatario destinatario,
                                                          MensajeDeChatGuardadoEvent event) {
        try {
            var texto = RedaccionDelMensajeDeChat.redactar(destinatario.nombreDelChat(), destinatario.sinLeer(),
                    aviso.unoAUno(), aviso.autor(), ContenidoDelMensaje.valueOf(aviso.contenido().name()),
                    aviso.texto());
            return Optional.of(new EmitirNotificacionCommand(destinatario.usuarioId(),
                    TipoNotificacion.MENSAJE_CHAT, texto.titulo(), texto.cuerpo(), aviso.rutaApp(),
                    event.mensajeId()));
        } catch (RuntimeException e) {
            log.warn("[notifications.MensajeDeChat] no se pudo avisar a {} del mensaje {}: {}",
                    destinatario.usuarioId(), event.mensajeId(), e.getMessage());
            return Optional.empty();
        }
    }
}
