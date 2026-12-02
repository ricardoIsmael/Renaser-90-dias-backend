package com.renaser.os.moderacion.application.ports.in;

import com.renaser.os.moderacion.domain.model.TipoDeBloqueo;
import com.renaser.os.shared.domain.UserId;

import java.time.Instant;
import java.util.List;

/** Bloquear, silenciar y deshacerlo (spec 061, FR-021 a FR-027). La otra persona no se entera de nada. */
public interface AdministrarBloqueosUseCase {

    /**
     * Idempotente. Un {@code BLOQUEO} hacia una relación protegida (mentor, guía, líder, Administración) es 409 {@code RELACION_PROTEGIDA}; el
     * {@code SILENCIO} siempre se puede.
     *
     * @throws java.util.NoSuchElementException (404) si la persona no existe o es de otra formación
     * @throws com.renaser.os.shared.domain.NotAuthorizedException (403) si la cuenta está suspendida
     */
    void bloquear(UserId actor, UserId aQuien, TipoDeBloqueo tipo);

    /** Idempotente. */
    void deshacer(UserId actor, UserId aQuien, TipoDeBloqueo tipo);

    List<PersonaBloqueada> listar(UserId actor);

    /** {@code estado}: {@code ACTIVO}, {@code EN_PAUSA} (te acompaña en el programa) o {@code SILENCIADA}. */
    record PersonaBloqueada(UserId id, String nombre, String avatarUrl, String estado, Instant desde) {
    }
}
