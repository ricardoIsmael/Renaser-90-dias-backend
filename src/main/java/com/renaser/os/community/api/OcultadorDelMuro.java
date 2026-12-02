package com.renaser.os.community.api;

import com.renaser.os.shared.domain.UserId;

import java.util.UUID;

/**
 * Lo que `moderacion` le pide al Muro cuando una denuncia termina en ocultar o eliminar (spec 061, FR-010 y FR-014). Es el mismo «ocultar» que ya usa
 * Administración (la columna {@code oculta} / {@code oculto}), sin pasar por el permiso de un actor: lo decide la regla de las tres denuncias o quien atiende la
 * bandeja, y eso ya lo autorizó `moderacion`.
 */
public interface OcultadorDelMuro {

    /** Oculta la publicación. {@code false} si ya estaba oculta o no existe (idempotente: nada que hacer). */
    boolean ocultarPublicacion(UUID publicacionId);

    /** Oculta el comentario. {@code false} si ya estaba oculto o no existe. */
    boolean ocultarComentario(UUID comentarioId);

    /** Vuelve a mostrar la publicación (al desestimar una denuncia que la había ocultado sola). {@code false} si no estaba oculta o no existe. */
    boolean restaurarPublicacion(UUID publicacionId);

    /** Vuelve a mostrar el comentario. {@code false} si no estaba oculto o no existe. */
    boolean restaurarComentario(UUID comentarioId);

    /**
     * Borrado permanente de una publicación YA oculta, con su foto del bucket (el mismo de «Publicaciones ocultas»). Lo pide una persona con permiso de moderar el
     * Muro: Administración o Alquimista.
     *
     * @throws com.renaser.os.shared.domain.NotAuthorizedException (403) si quien lo pide no modera el Muro
     * @throws java.util.NoSuchElementException (404) si no existe o no está oculta
     */
    void eliminarPublicacionOculta(UUID publicacionId, UserId quienModera);
}
