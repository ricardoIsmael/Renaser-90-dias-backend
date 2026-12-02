package com.renaser.os.moderacion.application.ports.out;

import com.renaser.os.moderacion.domain.model.TipoDeBloqueo;
import com.renaser.os.shared.domain.UserId;

import java.time.Instant;
import java.util.List;

/** Los bloqueos y silencios de personas (spec 061). El estado «en pausa» no se guarda: lo calcula {@code ModeracionDeParticipacionService} al leer. */
public interface BloqueosPort {

    /** Idempotente: bloquear dos veces es lo mismo que una. */
    void guardar(UserId quien, UserId aQuien, TipoDeBloqueo tipo, Instant ahora);

    /** Idempotente: quitar lo que no existe no es un error. */
    void quitar(UserId quien, UserId aQuien, TipoDeBloqueo tipo);

    /** Todo lo que {@code quien} bloqueó o silenció, lo más reciente primero. */
    List<Bloqueo> deQuien(UserId quien);

    /** Quiénes bloquearon (no silenciaron) a {@code persona}, sin mirar si el bloqueo está en pausa. */
    List<UserId> quienesBloquearonA(UserId persona);

    record Bloqueo(UserId aQuien, TipoDeBloqueo tipo, Instant creadoEn) {
    }
}
