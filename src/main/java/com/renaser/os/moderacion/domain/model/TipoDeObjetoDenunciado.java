package com.renaser.os.moderacion.domain.model;

/** Qué se denuncia (spec 061, FR-001): contenido del Muro, un mensaje de chat o a una persona (su foto y su perfil). */
public enum TipoDeObjetoDenunciado {
    PUBLICACION,
    COMENTARIO,
    MENSAJE,
    PERSONA;

    /** Si se puede retirar de la vista de los demás: una persona no se oculta, se suspende. */
    public boolean esContenido() {
        return this != PERSONA;
    }
}
