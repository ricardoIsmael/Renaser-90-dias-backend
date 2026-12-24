package com.renaser.os.notifications.infrastructure.adapter.in.event;

import com.renaser.os.notifications.application.services.AvisosDeHabitosTrasTerminar;
import com.renaser.os.habits.api.HabitoCompletadoEvent;
import com.renaser.os.notifications.application.ports.in.notificacion.EmitirNotificacionUseCase;
import com.renaser.os.notifications.application.ports.in.notificacion.EmitirNotificacionUseCase.EmitirNotificacionCommand;
import com.renaser.os.notifications.domain.model.notificacion.EntregaPush;
import com.renaser.os.notifications.domain.model.notificacion.TipoNotificacion;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

/**
 * Primer consumidor real del outbox de Spring Modulith (docs/MODULO_NOTIFICATIONS.md §0):
 * escucha {@link HabitoCompletadoEvent}, publicado por `habits` DENTRO de la misma transaccion
 * que completa el registro (`habits` ya actualiza `points` de forma sincrona, este evento es
 * solo para consumidores eventuales — ver `docs/MODULO_HABITS.md` §4).
 *
 * <p>{@code @ApplicationModuleListener} (no {@code @EventListener} a secas) es el que activa el
 * mecanismo de outbox + reintento de Modulith: corre en su propia transaccion, async, DESPUES
 * de que la transaccion que publico el evento haya hecho commit.
 *
 * <p><b>DN-1 (pregunta abierta, docs/MODULO_NOTIFICATIONS.md §5):</b> el repo viejo NUNCA
 * notificaba la finalizacion de un habito (solo tickets/chat/personal-habits/post-program lo
 * hacian, ver paso 0). No hay tipo de {@code TipoNotificacion} especifico para "habito
 * completado" en el baseline — se usa {@code LOGRO_DESBLOQUEADO} como aproximacion razonable,
 * NO confirmada por negocio. Riesgo real: esto emite una notificacion por CADA habito
 * completado (varias por dia), lo cual puede ser ruido — a revisar.
 *
 * <p><b>Solo bandeja, sin push (D-184, 2026-09-26).</b> Ese ruido se confirmo con la
 * retroalimentacion de los usuarios (E-303): el telefono sonaba por cada habito que la misma
 * persona acababa de marcar. La fila sigue en la bandeja; los logros que si merecen el push (la
 * racha sin celular, {@code RachaCompletadaNotificationListener}; la roca completada) no cambian.
 */
@Component
class HabitoCompletadoNotificationListener {

    private final EmitirNotificacionUseCase emitirNotificacionUseCase;

    private final AvisosDeHabitosTrasTerminar trasTerminar;

    HabitoCompletadoNotificationListener(EmitirNotificacionUseCase emitirNotificacionUseCase,
                                         AvisosDeHabitosTrasTerminar trasTerminar) {
        this.trasTerminar = trasTerminar;
        this.emitirNotificacionUseCase = emitirNotificacionUseCase;
    }

    @ApplicationModuleListener
    void on(HabitoCompletadoEvent event) {
        if (trasTerminar.apagadosPara(event.participanteId())) {
            return; // Spec 065: terminado el programa, los logros automáticos de hábitos tampoco salen.
        }
        // C-7: registroId es la clave de deduplicacion si el outbox reentrega este evento.
        emitirNotificacionUseCase.emitir(new EmitirNotificacionCommand(event.participanteId(),
                TipoNotificacion.LOGRO_DESBLOQUEADO, "Habito completado",
                "Sumaste " + event.puntosOtorgados() + " puntos.", null, event.registroId()),
                EntregaPush.NINGUNO);
    }
}
