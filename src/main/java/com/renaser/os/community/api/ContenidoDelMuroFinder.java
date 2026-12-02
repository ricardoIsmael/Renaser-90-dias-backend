package com.renaser.os.community.api;

import com.renaser.os.shared.domain.UserId;

import java.util.Optional;
import java.util.UUID;

/**
 * Lo que `moderacion` necesita leer del Muro para recibir una denuncia (spec 061): que lo denunciado exista, que quien denuncia lo pueda ver y una copia de su
 * contenido. Es una consulta con la <b>misma puerta de visibilidad</b> que el Muro (misma formación, nada oculto, autor sin cuenta cerrada): lo que quien
 * mira no ve, «no existe» (FR-003).
 */
public interface ContenidoDelMuroFinder {

    /** La publicación, si {@code quienMira} la ve. Vacío si no existe, está oculta, es de otra formación o su autor cerró la cuenta. */
    Optional<ContenidoDelMuro> publicacionVisiblePara(UUID publicacionId, UserId quienMira);

    /** El comentario, si {@code quienMira} lo ve (y ve su publicación). */
    Optional<ContenidoDelMuro> comentarioVisiblePara(UUID comentarioId, UserId quienMira);

    /**
     * @param formacion el código de la formación del Muro donde está ({@code ESCUELA}, ...)
     * @param texto     el texto tal cual está hoy (quien lo copia lo recorta)
     * @param mediaRuta la clave de la primera foto, o {@code null}
     */
    record ContenidoDelMuro(UUID id, UserId autorId, String formacion, String texto, String mediaRuta) {
    }
}
