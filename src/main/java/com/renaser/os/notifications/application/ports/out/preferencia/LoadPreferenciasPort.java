package com.renaser.os.notifications.application.ports.out.preferencia;

import com.renaser.os.notifications.domain.model.notificacion.TipoNotificacion;
import com.renaser.os.notifications.domain.model.preferencia.PreferenciaNotificacion;
import com.renaser.os.shared.domain.UserId;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public interface LoadPreferenciasPort {

    List<PreferenciaNotificacion> porUsuario(UserId usuarioId);

    /** Vacio = sin fila = default habilitada (ver {@code PreferenciaNotificacion.DEFAULT_HABILITADA}
     * y {@code chat/repository.ts:findNotificationEnabled} del repo viejo). Es el puerto que
     * consultan los listeners de evento antes de emitir (§ EmitirNotificacionUseCase). */
    Optional<Boolean> habilitadaPara(UserId usuarioId, TipoNotificacion tipo);

    /**
     * {@link #habilitadaPara} de muchas personas en una lectura (plan de escala, foco 6a, E-706): solo trae a quien TIENE fila; quien no está
     * en el mapa no la tiene y vale el default. El cuerpo {@code default} pregunta de a una, para los dobles de prueba; el adaptador real lo
     * sobreescribe con una consulta.
     */
    default Map<UserId, Boolean> habilitadasPara(Collection<UserId> usuarios, TipoNotificacion tipo) {
        Map<UserId, Boolean> conFila = new HashMap<>();
        for (UserId usuario : usuarios) {
            habilitadaPara(usuario, tipo).ifPresent(habilitada -> conFila.put(usuario, habilitada));
        }
        return conFila;
    }
}
