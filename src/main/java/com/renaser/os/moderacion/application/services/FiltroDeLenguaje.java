package com.renaser.os.moderacion.application.services;

import com.renaser.os.moderacion.application.ports.out.RecursosDeModeracionPort;
import com.renaser.os.moderacion.domain.model.NormalizadorDeTexto;
import com.renaser.os.shared.domain.RechazoConCodigoException;
import org.springframework.stereotype.Component;

import java.util.Arrays;

/**
 * El filtro de lenguaje no permitido (spec 061, FR-033): compara palabra completa, sin importar mayúsculas, tildes ni letras repetidas, contra la lista que
 * cambia por recursos y configuración. Si coincide, rechaza con 422 {@code CONTENIDO_NO_PERMITIDO} y el motivo, y el texto no se guarda.
 */
@Component
class FiltroDeLenguaje {

    static final String CODIGO = "CONTENIDO_NO_PERMITIDO";
    static final String MENSAJE = "Tu mensaje incluye lenguaje que no está permitido en la comunidad. Cámbialo para enviarlo.";

    private final RecursosDeModeracionPort recursos;

    FiltroDeLenguaje(RecursosDeModeracionPort recursos) {
        this.recursos = recursos;
    }

    /** @throws RechazoConCodigoException 422 si algún texto trae una palabra no permitida; los nulos y vacíos pasan */
    void exigirPermitido(String... textos) {
        if (textos == null) {
            return;
        }
        var prohibidas = recursos.palabrasNoPermitidas();
        if (prohibidas.isEmpty()) {
            return;
        }
        if (Arrays.stream(textos).anyMatch(texto -> NormalizadorDeTexto.contieneAlguna(texto, prohibidas))) {
            throw RechazoConCodigoException.contenidoRechazado(CODIGO, MENSAJE);
        }
    }
}
