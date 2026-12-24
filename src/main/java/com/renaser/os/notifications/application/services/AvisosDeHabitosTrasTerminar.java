package com.renaser.os.notifications.application.services;

import com.renaser.os.notifications.application.ports.out.preferencia.LoadPreferenciasPort;
import com.renaser.os.notifications.domain.model.notificacion.TipoNotificacion;
import com.renaser.os.shared.domain.UserId;
import com.renaser.os.users.api.ParticipacionPrograma;
import com.renaser.os.users.api.ParticipacionProgramaFinder;
import org.springframework.stereotype.Component;

/**
 * Spec 065 (D-378): al terminar el programa se apagan los avisos automáticos de los hábitos, salvo que la persona los haya
 * vuelto a prender en Yo → Notificaciones. No toca chat, eventos, pagos ni los avisos del mentor o de Administración: solo
 * lo llaman los listeners de hábitos.
 */
@Component
public class AvisosDeHabitosTrasTerminar {

    private final ParticipacionProgramaFinder participaciones;
    private final LoadPreferenciasPort preferencias;

    AvisosDeHabitosTrasTerminar(ParticipacionProgramaFinder participaciones, LoadPreferenciasPort preferencias) {
        this.participaciones = participaciones;
        this.preferencias = preferencias;
    }

    public boolean apagadosPara(UserId persona) {
        boolean termino = participaciones.deParticipante(persona).map(ParticipacionPrograma::programaTerminado).orElse(false);
        return termino && !preferencias.habilitadaPara(persona, TipoNotificacion.HABITOS_TRAS_TERMINAR)
                .orElse(TipoNotificacion.HABITOS_TRAS_TERMINAR.habilitadaPorDefecto());
    }
}
