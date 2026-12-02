package com.renaser.os.moderacion.application.services;

import com.renaser.os.moderacion.application.ports.out.DenunciasPort;
import com.renaser.os.moderacion.domain.model.AccionDeResolucion;
import com.renaser.os.shared.domain.Clock;
import com.renaser.os.shared.domain.UserId;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Una denuncia contra quien luego es suspendido se resuelve sola como «cuenta suspendida» (spec 061, casos límite y FR-014). */
@Service
public class DenunciasDeUnaCuentaSuspendida {

    private final DenunciasPort denuncias;
    private final Clock clock;

    DenunciasDeUnaCuentaSuspendida(DenunciasPort denuncias, Clock clock) {
        this.denuncias = denuncias;
        this.clock = clock;
    }

    /** @return cuántos casos se cerraron */
    @Transactional
    public int resolverLasDe(UserId persona) {
        return denuncias.resolverLosDeUnaPersona(persona, AccionDeResolucion.CUENTA_SUSPENDIDA, clock.now());
    }
}
