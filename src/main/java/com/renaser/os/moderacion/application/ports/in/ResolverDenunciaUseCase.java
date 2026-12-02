package com.renaser.os.moderacion.application.ports.in;

import com.renaser.os.moderacion.domain.model.AccionDeResolucion;
import com.renaser.os.shared.domain.UserId;

import java.util.UUID;

/** Decidir una denuncia (spec 061, FR-014 y FR-019). */
public interface ResolverDenunciaUseCase {

    /**
     * Cierra el caso con {@code accion} (una de las cuatro que elige quien atiende), ejecuta lo que la acción pide (ocultar, eliminar, restaurar al desestimar un
     * ocultamiento automático) y avisa a quien denunció y, si se ocultó algo, a su autor.
     *
     * @throws com.renaser.os.shared.domain.NotAuthorizedException (403) si no atiende denuncias
     * @throws java.util.NoSuchElementException (404) si no existe o es un caso del que está excluido
     * @throws com.renaser.os.shared.domain.RechazoConCodigoException 409 {@code DENUNCIA_YA_RESUELTA} / {@code PERSONA_SIGUE_ACTIVA}; 400 {@code ACCION_NO_VALIDA}
     */
    /** @return la acción con que quedó el caso: la pedida, o {@code YA_OCULTO} si el contenido ya estaba oculto */
    AccionDeResolucion resolver(UserId actor, UUID denunciaId, AccionDeResolucion accion);
}
