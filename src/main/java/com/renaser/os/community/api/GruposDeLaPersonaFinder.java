package com.renaser.os.community.api;

import com.renaser.os.shared.domain.UserId;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;

/**
 * Los grupos de los que una persona es integrante en un instante, leídos de SU historial y no grupo por grupo (plan de escala, foco 5, A-3).
 *
 * <p>Es la misma pregunta que {@link AcompanamientoFinder#esIntegranteVigente} hecha al revés: {@code g} está en
 * {@code gruposDondeEsIntegranteVigente(u, t)} si y solo si {@code esIntegranteVigente(g, u, t)}. La pide el calendario para decidir qué eventos de
 * grupo ve alguien en Hoy y en su agenda: antes preguntaba {@code esIntegranteVigente} por cada evento de cada grupo ajeno de los próximos 90
 * días (tres consultas por evento); así son una consulta más una por cada grupo propio.
 */
public interface GruposDeLaPersonaFinder {

    /** Los grupos operativos en ese instante donde la persona tiene una asignación vigente, con cualquier función. */
    Set<UUID> gruposDondeEsIntegranteVigente(UserId usuarioId, Instant instante);
}
