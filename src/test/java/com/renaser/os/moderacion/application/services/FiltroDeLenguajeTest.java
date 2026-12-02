package com.renaser.os.moderacion.application.services;

import com.renaser.os.moderacion.application.ports.out.RecursosDeModeracionPort;
import com.renaser.os.moderacion.domain.model.NormalizadorDeTexto;
import com.renaser.os.shared.domain.RechazoConCodigoException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FiltroDeLenguajeTest {

    private final RecursosDeModeracionPort recursos = new RecursosDeModeracionPort() {
        @Override
        public String textoDeLasNormas() {
            return "";
        }

        @Override
        public Set<String> palabrasNoPermitidas() {
            return Set.of(NormalizadorDeTexto.normalizada("palabrota"));
        }
    };
    private final FiltroDeLenguaje filtro = new FiltroDeLenguaje(recursos);

    // spec 061 FR-033
    @Test
    @DisplayName("rechaza con 422 CONTENIDO_NO_PERMITIDO y el motivo en tuteo")
    void rechaza() {
        assertThatThrownBy(() -> filtro.exigirPermitido("hola", "PALABROOOTA"))
                .isInstanceOfSatisfying(RechazoConCodigoException.class, e -> {
                    assertThat(e.estado()).isEqualTo(422);
                    assertThat(e.codigo()).isEqualTo("CONTENIDO_NO_PERMITIDO");
                    assertThat(e.getMessage()).isEqualTo("Tu mensaje incluye lenguaje que no está permitido en la comunidad. Cámbialo para enviarlo.");
                });
    }

    // spec 061 FR-033
    @Test
    @DisplayName("deja pasar texto normal, nulo o una foto sin texto")
    void dejaPasar() {
        assertThatCode(() -> filtro.exigirPermitido("análisis de la reputación", null, "")).doesNotThrowAnyException();
        assertThatCode(() -> filtro.exigirPermitido((String[]) null)).doesNotThrowAnyException();
    }
}
