package com.renaser.os.moderacion.infrastructure.adapter.in.event;

import com.renaser.os.moderacion.application.services.DenunciasDeUnaCuentaSuspendida;
import com.renaser.os.users.api.EstadoDeCuentaCambiadoEvent;
import com.renaser.os.users.api.UserStatus;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

/** Una denuncia contra quien luego es suspendido se resuelve sola como «cuenta suspendida» (spec 061, FR-014). */
@Component
class CuentaSuspendidaListener {

    private final DenunciasDeUnaCuentaSuspendida denuncias;

    CuentaSuspendidaListener(DenunciasDeUnaCuentaSuspendida denuncias) {
        this.denuncias = denuncias;
    }

    @ApplicationModuleListener
    void on(EstadoDeCuentaCambiadoEvent evento) {
        if (evento.estadoNuevo() == UserStatus.SUSPENDED) {
            denuncias.resolverLasDe(evento.usuarioId());
        }
    }
}
