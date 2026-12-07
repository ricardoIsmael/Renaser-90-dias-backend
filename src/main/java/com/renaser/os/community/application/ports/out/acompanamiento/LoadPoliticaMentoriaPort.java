package com.renaser.os.community.application.ports.out.acompanamiento;

import com.renaser.os.community.domain.model.acompanamiento.PoliticaMentoria;
import com.renaser.os.community.domain.model.cohorte.CohorteId;

import java.util.Optional;

public interface LoadPoliticaMentoriaPort {

    /**
     * Vacío cuando la cohorte se creó después de V45 y nadie configuró nada. Quien llama
     * resuelve con {@code PoliticaMentoria.porDefecto}: la ausencia de fila no es un error.
     */
    Optional<PoliticaMentoria> porCohorte(CohorteId cohorteId);

    /**
     * Las políticas de varias cohortes en UNA consulta (plan de escala, foco 3a/13): cada grupo de una lista volvía a leer la de
     * su cohorte, hasta 18 veces en un pedido. La cohorte sin fila no aparece (quien llama usa {@code PoliticaMentoria.porDefecto},
     * igual que con {@link #porCohorte}). El cuerpo por defecto pregunta de a una; el adaptador real lo sobreescribe.
     */
    default java.util.Map<CohorteId, PoliticaMentoria> porCohortes(java.util.Collection<CohorteId> cohorteIds) {
        java.util.Map<CohorteId, PoliticaMentoria> resultado = new java.util.LinkedHashMap<>();
        for (CohorteId cohorteId : new java.util.LinkedHashSet<>(cohorteIds)) {
            porCohorte(cohorteId).ifPresent(politica -> resultado.put(cohorteId, politica));
        }
        return resultado;
    }
}
