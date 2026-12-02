package com.renaser.os.moderacion.application.ports.in;

import com.renaser.os.moderacion.domain.model.MotivoDeDenuncia;
import com.renaser.os.moderacion.domain.model.TipoDeObjetoDenunciado;
import com.renaser.os.shared.domain.UserId;

import java.util.UUID;

/** Denunciar contenido de otras personas o a una persona (spec 061, FR-001 a FR-009). */
public interface DenunciarUseCase {

    /**
     * Idempotente: repetir la denuncia no suma ni da error, responde {@code yaDenunciada = true}. La respuesta nunca dice si había otras denuncias ni de quién.
     *
     * @throws java.util.NoSuchElementException (404) si lo denunciado no existe o la persona no lo puede ver
     * @throws com.renaser.os.shared.domain.RechazoConCodigoException 400 {@code NO_PUEDES_DENUNCIARTE} / 429 {@code TOPE_DE_DENUNCIAS}
     * @throws com.renaser.os.shared.domain.NotAuthorizedException (403) si la cuenta está suspendida
     */
    ResultadoDeDenunciar denunciar(DenunciarCommand command);

    /** Si la persona ya denunció ese objeto: para que la app diga «Ya la denunciaste». No dice nada de las denuncias de los demás. */
    boolean yaDenuncio(UserId persona, TipoDeObjetoDenunciado tipo, UUID objetivoId);

    record DenunciarCommand(UserId actor, TipoDeObjetoDenunciado tipo, UUID objetivoId, MotivoDeDenuncia motivo, String detalle) {
    }

    record ResultadoDeDenunciar(boolean yaDenunciada) {
    }
}
