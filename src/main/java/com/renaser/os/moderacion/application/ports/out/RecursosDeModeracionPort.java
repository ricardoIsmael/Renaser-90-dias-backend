package com.renaser.os.moderacion.application.ports.out;

import java.util.Set;

/**
 * Los textos que el dueño todavía aprueba (spec 061): las normas de la comunidad y la lista de palabras no permitidas. Viven en recursos y en la configuración,
 * no en la base: se cambian sin migración.
 */
public interface RecursosDeModeracionPort {

    /** El texto de las normas de la versión vigente. */
    String textoDeLasNormas();

    /** Las palabras no permitidas, ya normalizadas (minúsculas, sin tildes ni letras repetidas). */
    Set<String> palabrasNoPermitidas();
}
