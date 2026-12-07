package com.renaser.os.calendar.application.ports.out.celula;

import com.renaser.os.shared.domain.UserId;

import java.util.Set;
import java.util.UUID;

/**
 * Todos los grupos a los que una persona pertenece HOY, de una vez: {@code g} está en {@code gruposDe(u)} si y solo si
 * {@link ConsultarPertenenciaAGrupoPort#perteneceHoy perteneceHoy(g, u)}.
 *
 * <p>Plan de escala, foco 5 (A-3): la lista de eventos de Hoy y del calendario preguntaba {@code perteneceHoy} por cada evento de grupo de los
 * próximos 90 días; con cientos de grupos con sesiones semanales eran cientos de consultas por cada apertura de Hoy. Puerto aparte (y no un
 * método {@code default} del otro) para que los dobles de prueba de {@code ConsultarPertenenciaAGrupoPort} sigan siendo una lambda: sin este
 * puerto, el acceso pregunta grupo por grupo y recuerda la respuesta.
 */
@FunctionalInterface
public interface GruposDeHoyPort {

    Set<UUID> gruposDe(UserId usuarioId);
}
