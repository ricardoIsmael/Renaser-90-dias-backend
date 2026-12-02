package com.renaser.os.moderacion.domain.model;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class NormalizadorDeTextoTest {

    private static final Set<String> LISTA = Set.of(NormalizadorDeTexto.normalizada("palabrota"), NormalizadorDeTexto.normalizada("grosería"));

    // spec 061 FR-033
    @Test
    @DisplayName("frena la palabra aunque venga con mayúsculas, tildes, signos metidos o letras repetidas")
    void frenaLasVariantes() {
        assertThat(NormalizadorDeTexto.contieneAlguna("eres una PALABROOOTA", LISTA)).isTrue();
        assertThat(NormalizadorDeTexto.contieneAlguna("pala-brota", LISTA)).isTrue();
        assertThat(NormalizadorDeTexto.contieneAlguna("p.a.l.a.b.r.o.t.a", LISTA)).isTrue();
        assertThat(NormalizadorDeTexto.contieneAlguna("¡Grosería!", LISTA)).isTrue();
        assertThat(NormalizadorDeTexto.contieneAlguna("hola,palabrota", LISTA)).isTrue();
    }

    // spec 061 FR-033
    @Test
    @DisplayName("compara palabra completa: una palabra normal que lleva letras de otra no se frena")
    void noFrenaLoQueSoloContieneLasLetras() {
        assertThat(NormalizadorDeTexto.contieneAlguna("el análisis de la reputación", LISTA)).isFalse();
        assertThat(NormalizadorDeTexto.contieneAlguna("palabrotas no, solo palabras", LISTA)).isFalse();
        assertThat(NormalizadorDeTexto.contieneAlguna(null, LISTA)).isFalse();
        assertThat(NormalizadorDeTexto.contieneAlguna("   ", LISTA)).isFalse();
    }
}
