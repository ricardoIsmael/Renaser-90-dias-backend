package com.renaser.os.moderacion.application.ports.out;

import com.renaser.os.shared.domain.UserId;

import java.time.Instant;

/** Quién aceptó qué versión de las normas de la comunidad (spec 061, FR-030). */
public interface NormasAceptadasPort {

    boolean aceptada(UserId persona, int version);

    /** Idempotente: aceptar la misma versión dos veces no cambia nada (queda la primera fecha). */
    void aceptar(UserId persona, int version, Instant ahora);
}
