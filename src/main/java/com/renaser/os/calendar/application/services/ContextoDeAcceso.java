package com.renaser.os.calendar.application.services;

import com.renaser.os.calendar.domain.model.evento.RolUsuario;
import com.renaser.os.calendar.domain.model.evento.TipoEvento;
import com.renaser.os.calendar.domain.model.nivelmembresia.NivelMembresia;
import com.renaser.os.shared.domain.AlcanceDeFormacion;
import com.renaser.os.shared.domain.UserId;

import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Las preguntas que decide {@link AccesoEventoService#puedeAcceder} sobre UN visor y que no dependen del evento: los niveles de membresía, a qué
 * grupos pertenece hoy, a qué cursos tiene acceso, si su semáforo lo deja ver cada tipo de evento, su alcance de formación, de qué mentor es alumno
 * y el rol de quien creó cada evento.
 *
 * <p><b>Por qué existe (plan de escala, foco 5, A-3; E-705).</b> Hoy ({@code GET /api/v1/home}, el «Próximo evento») y el calendario
 * ({@code GET /api/v1/calendar/events}) traen todos los eventos candidatos de hasta 90 días y deciden uno por uno si el visor los ve. Cada evento
 * volvía a preguntar lo mismo: la tabla de niveles entera, si el visor pertenece al grupo del evento (tres consultas), si tiene el curso, su
 * semáforo; hasta 9 consultas por evento. Con cientos de grupos con sesiones semanales, cientos o miles de consultas en cada apertura de Hoy.
 *
 * <p>Dos formas, con las MISMAS respuestas:
 * <ul>
 *   <li>{@link #directo}: cada pregunta va al puerto, igual que antes. La usan el detalle de un evento y la confirmación, que miran uno solo.</li>
 *   <li>{@link #memorizado}: cada respuesta se pide una vez y se recuerda lo que dura la lista; los grupos del visor se leen todos de una vez
 *   ({@code GruposDeHoyPort}). No se guarda entre pedidos: la lista siguiente pregunta de nuevo.</li>
 * </ul>
 */
final class ContextoDeAcceso {

    private final AccesoEventoService acceso;
    private final UserId actor;
    private final boolean memoriza;

    private List<NivelMembresia> niveles;
    private AlcanceDeFormacion alcance;
    private Set<UUID> gruposDeHoy;
    private boolean gruposLeidos;
    private final Map<UUID, Boolean> grupos = new HashMap<>();
    private final Map<String, Boolean> cursos = new HashMap<>();
    private final Map<TipoEvento, Boolean> elegibilidad = new EnumMap<>(TipoEvento.class);
    private final Map<UserId, Optional<RolUsuario>> roles = new HashMap<>();
    private final Map<UserId, Boolean> alumnoDe = new HashMap<>();

    private ContextoDeAcceso(AccesoEventoService acceso, UserId actor, boolean memoriza) {
        this.acceso = acceso;
        this.actor = actor;
        this.memoriza = memoriza;
    }

    /** Pregunta por pregunta, sin recordar nada: el camino de antes. */
    static ContextoDeAcceso directo(AccesoEventoService acceso, UserId actor) {
        return new ContextoDeAcceso(acceso, actor, false);
    }

    /** Recuerda cada respuesta lo que dura la lista de eventos de este visor. */
    static ContextoDeAcceso memorizado(AccesoEventoService acceso, UserId actor) {
        return new ContextoDeAcceso(acceso, actor, true);
    }

    List<NivelMembresia> niveles() {
        if (!memoriza) {
            return acceso.leerNiveles();
        }
        if (niveles == null) {
            niveles = acceso.leerNiveles();
        }
        return niveles;
    }

    AlcanceDeFormacion alcance() {
        if (!memoriza) {
            return acceso.leerAlcance(actor);
        }
        if (alcance == null) {
            alcance = acceso.leerAlcance(actor);
        }
        return alcance;
    }

    /** Si el visor pertenece hoy al grupo: con el puerto en lote, todos sus grupos se leen una vez; sin él, cada grupo se pregunta una vez. */
    boolean perteneceA(UUID grupoId) {
        if (!memoriza) {
            return acceso.leerSiPerteneceHoy(grupoId, actor);
        }
        if (!gruposLeidos) {
            gruposDeHoy = acceso.leerGruposDeHoy(actor);
            gruposLeidos = true;
        }
        if (gruposDeHoy != null) {
            return gruposDeHoy.contains(grupoId);
        }
        return grupos.computeIfAbsent(grupoId, grupo -> acceso.leerSiPerteneceHoy(grupo, actor));
    }

    boolean tieneCurso(String cursoId) {
        if (!memoriza) {
            return acceso.leerSiTieneCurso(actor, cursoId);
        }
        return cursos.computeIfAbsent(cursoId, curso -> acceso.leerSiTieneCurso(actor, curso));
    }

    /** El semáforo del visor decide por TIPO de evento (D-293): una vez por tipo, no una por evento. */
    boolean esElegible(TipoEvento tipo) {
        if (!memoriza) {
            return acceso.leerSiEsElegible(actor, tipo);
        }
        return elegibilidad.computeIfAbsent(tipo, t -> acceso.leerSiEsElegible(actor, t));
    }

    /** El rol de hoy de quien creó un evento (P7 del líder): una vez por persona que creó, no una por evento. */
    Optional<RolUsuario> rolDe(UserId persona) {
        if (!memoriza) {
            return acceso.rolDe(persona);
        }
        return roles.computeIfAbsent(persona, acceso::rolDe);
    }

    /** Si el visor es hoy alumno del mentor (regla «Mis alumnos» de una audiencia elegida). */
    boolean esAlumnoDe(UserId mentor) {
        if (!memoriza) {
            return acceso.leerSiEsAlumnoDe(actor, mentor);
        }
        return alumnoDe.computeIfAbsent(mentor, m -> acceso.leerSiEsAlumnoDe(actor, m));
    }
}
