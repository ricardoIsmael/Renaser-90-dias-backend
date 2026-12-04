package com.renaser.os.calendar.application.ports.out.participante;

import com.renaser.os.calendar.domain.model.evento.RolUsuario;
import com.renaser.os.shared.domain.DuracionDelPrograma;
import com.renaser.os.shared.domain.UserId;

import java.time.ZoneId;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Copia PROPIA de `calendar` del patron documentado en
 * {@code rocks.application.ports.out.participante.ConsultarProgresoParticipanteRocksPort}
 * (CLAUDE.MD §5.1: cada modulo lee `participantes_programa`+`usuarios` con su propia query
 * nativa en vez de importar {@code users.api}).
 *
 * <p>El nombre es historico ("de participante") pero {@code deParticipante} resuelve por
 * {@code usuarios}, no por {@code participantes_programa}: {@code rol}/{@code suspendido}
 * existen para CUALQUIER usuario, tenga o no fila de programa (el programa de 90 dias es
 * obligatorio solo para APRENDIZ — baseline V1, tabla `participantes_programa`). Por eso
 * este puerto devuelve {@code Optional.empty()} solo cuando el {@code UserId} no existe en
 * {@code usuarios}; un ADMIN/ALCHEMIST/MENTOR sin perfil de programa SI aparece, con
 * {@code diaPrograma=0} y {@code celulaId=null} — el equivalente a como {@code
 * findViewerProgressPercent}/{@code findViewerCellId} (repository.ts, repo viejo) devuelven
 * 0/null para quien no tiene {@code traineeProfile}/{@code mentorProfile} en vez de fallar.
 *
 * <p>{@code celulaId} es la propia/liderada: para TRAINEE, {@code participantes_programa
 * .celula_id}; para MENTOR, la celula cuyo {@code celulas.mentor_id} es este usuario (a lo
 * sumo una — UNIQUE); {@code null} para el resto de roles y para quien aun no tiene celula.
 * Mismo criterio que {@code findViewerCellId} (repository.ts, repo viejo).
 *
 * <blockquote><b>Corregido 2026-09-27 (E-363).</b> Lo del MENTOR dejo de ser cierto cuando el adaptador
 * paso a {@code users.api.ParticipacionProgramaFinder} (D-41): {@code celulaId} es SIEMPRE
 * {@code participantes_programa.celula_id}, que un mentor no tiene, y {@code celulas.mentor_id} ya no es
 * UNIQUE (D-141). Por eso el mentor del grupo recibia 403 al abrir el evento de su grupo. La pertenencia a
 * un grupo sale ahora de {@code ConsultarPertenenciaAGrupoPort} (asignaciones vigentes); este campo queda
 * como el grupo principal del aprendiz.</blockquote>
 *
 * <p>{@code zona} cae a {@code 'America/Lima'} (el mismo default de la columna
 * {@code participantes_programa.timezone} en el baseline) cuando no hay fila de programa.
 * Ningun caso de uso de este modulo la consume todavia — el fallback existe para que el
 * adaptador no tenga que inventar un {@code ZoneId} nulo, no porque haya una regla de
 * negocio detras.
 */
public interface ConsultarProgresoParticipanteCalendarPort {

    Optional<ProgresoParticipanteCalendar> deParticipante(UserId participanteId);

    /**
     * El progreso de VARIAS personas de una vez (plan de escala, foco 9 / A-7): quien recorre una audiencia entera (los recordatorios cada
     * 5 minutos, «Quién respondió», el despacho) no puede llamar a {@link #deParticipante} dentro de un {@code for}, porque un evento para
     * todos con 10.000 inscritos serían 10.000 consultas. Mismo contrato: quien no existe en {@code usuarios} no aparece en el mapa.
     *
     * <p>El cuerpo por defecto pregunta de a una (para los dobles de prueba); el adaptador real lo resuelve en lote.
     */
    default Map<UserId, ProgresoParticipanteCalendar> deVarios(Collection<UserId> participantes) {
        Map<UserId, ProgresoParticipanteCalendar> resultado = new LinkedHashMap<>();
        for (UserId participante : participantes) {
            deParticipante(participante).ifPresent(progreso -> resultado.put(participante, progreso));
        }
        return resultado;
    }

    /**
     * @param duracionDias la duración del programa de la persona (90 o 365, spec 022): el nivel de membresía se mide sobre ella
     */
    record ProgresoParticipanteCalendar(int diaPrograma, ZoneId zona, RolUsuario rol, boolean suspendido,
                                         UUID celulaId, int duracionDias) {

        /** Firma de antes de las formaciones: el programa de 90 días de siempre. */
        public ProgresoParticipanteCalendar(int diaPrograma, ZoneId zona, RolUsuario rol, boolean suspendido, UUID celulaId) {
            this(diaPrograma, zona, rol, suspendido, celulaId, DuracionDelPrograma.POR_DEFECTO);
        }
    }
}
