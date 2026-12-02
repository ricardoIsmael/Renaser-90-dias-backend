package com.renaser.os.moderacion.application.ports.in;

import com.renaser.os.shared.domain.UserId;

/** Las normas de la comunidad y su aceptación (spec 061, FR-030 y FR-031). */
public interface NormasDeLaComunidadUseCase {

    NormasVigentes vigentes(UserId persona);

    /** Idempotente. Solo se acepta la versión vigente: otra es 409 {@code VERSION_DE_NORMAS_VIEJA}. */
    void aceptar(UserId persona, int version);

    /**
     * @param borrador {@code false} desde que el dueño aprobó el texto (30/11); solo sería {@code true} si se vuelve a poner en revisión
     * @param exigidas {@code true} si publicar, comentar o escribir exige haberlas aceptado hoy (el interruptor {@code muro.normas})
     */
    record NormasVigentes(int version, String texto, String correo, int plazoHoras, boolean borrador, boolean exigidas, boolean aceptada) {
    }
}
