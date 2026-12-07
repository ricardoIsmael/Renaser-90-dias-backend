package com.renaser.os.community.application.ports.out.celula;

import com.renaser.os.community.domain.model.celula.Celula;
import com.renaser.os.community.domain.model.celula.CelulaId;
import com.renaser.os.community.domain.model.cohorte.CohorteId;
import com.renaser.os.shared.domain.UserId;

import java.util.List;
import java.util.Optional;

public interface LoadCelulaPort {

    Optional<Celula> porId(CelulaId id);

    /**
     * Los grupos de esos ids en UNA consulta (plan de escala, foco 3a): las vistas del líder y la lista de chats preguntaban
     * {@link #porId} grupo por grupo. Igual que {@code porId}, incluye el grupo de prueba; el id que no existe no aparece. El
     * orden del mapa es el de los ids pedidos. El cuerpo por defecto pregunta de a uno (dobles de prueba); el adaptador real lo
     * sobreescribe.
     */
    default java.util.Map<CelulaId, Celula> porIds(java.util.Collection<CelulaId> ids) {
        java.util.Map<CelulaId, Celula> resultado = new java.util.LinkedHashMap<>();
        for (CelulaId id : new java.util.LinkedHashSet<>(ids)) {
            porId(id).ifPresent(celula -> resultado.put(id, celula));
        }
        return resultado;
    }

    List<Celula> porCohorte(CohorteId cohorteId);

    List<Celula> todas();

    /**
     * Las celulas que lidera un mentor (las que lo nombran en `celulas.mentor_id`), por nombre. Resuelve el
     * alcance de un MENTOR sin tocar `perfiles_mentor` (tabla que no es de este modulo): `mentor_id` en
     * `celulas` YA es el `usuario_id`, asi que la busqueda es puramente sobre una tabla propia.
     *
     * <p><b>Corregido 2026-09-27 (E-371).</b> Devolvia {@code Optional<Celula>} y decia que
     * {@code celulas.mentor_id} es UNIQUE, "a lo sumo una". V58 levanto ese UNIQUE (D-141: un mentor
     * puede liderar varios grupos), y con dos grupos la consulta de "uno solo" reventaba con
     * {@code NonUniqueResultException}: 500 en {@code /admin/cells?cohortId=} y en {@code /admin/cohorts}.
     */
    List<Celula> porMentor(UserId mentorId);
}
