package com.renaser.os.calendar.infrastructure.adapter.out.persistence.participante;

import com.renaser.os.calendar.application.ports.out.participante.ConsultarProgresoParticipanteCalendarPort;
import com.renaser.os.calendar.domain.model.evento.RolUsuario;
import com.renaser.os.shared.domain.UserId;
import com.renaser.os.users.api.ParticipacionPrograma;
import com.renaser.os.users.api.ParticipacionProgramaFinder;
import com.renaser.os.users.api.UserRole;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Delega en el contrato publico de `users` (D-41).
 *
 * <p><b>Semantica preservada (CL-6):</b> NO se filtra por {@code inscrito}. El rol y el
 * estado existen para cualquier usuario, tenga o no fila de programa, y un ADMIN sin
 * inscripcion tiene que poder ver y administrar la agenda. Una version anterior de este
 * adaptador hacia INNER JOIN y por eso devolvia 404 a los administradores: el contrato
 * publico ya nace con esa leccion incorporada ({@code inscrito=false}, nunca vacio).
 */
@Component
class ConsultarProgresoParticipanteCalendarPersistenceAdapter implements ConsultarProgresoParticipanteCalendarPort {

    /** Tope de ids por consulta: una audiencia de 10.000 personas va en 10 consultas, no en una con un arreglo enorme. */
    static final int LOTE = 1_000;

    private final ParticipacionProgramaFinder participacionFinder;

    ConsultarProgresoParticipanteCalendarPersistenceAdapter(ParticipacionProgramaFinder participacionFinder) {
        this.participacionFinder = participacionFinder;
    }

    @Override
    public Optional<ProgresoParticipanteCalendar> deParticipante(UserId participanteId) {
        return participacionFinder.deParticipante(participanteId)
                .map(ConsultarProgresoParticipanteCalendarPersistenceAdapter::aProgreso);
    }

    /** Una consulta por cada {@value #LOTE} personas ({@code ParticipacionProgramaFinder.deParticipantes}), no una por persona. */
    @Override
    public Map<UserId, ProgresoParticipanteCalendar> deVarios(Collection<UserId> participantes) {
        List<UserId> distintos = participantes.stream().distinct().toList();
        Map<UserId, ProgresoParticipanteCalendar> resultado = new LinkedHashMap<>();
        for (int desde = 0; desde < distintos.size(); desde += LOTE) {
            List<UserId> lote = new ArrayList<>(distintos.subList(desde, Math.min(desde + LOTE, distintos.size())));
            participacionFinder.deParticipantes(lote)
                    .forEach((persona, participacion) -> resultado.put(persona, aProgreso(participacion)));
        }
        return resultado;
    }

    private static ProgresoParticipanteCalendar aProgreso(ParticipacionPrograma participacion) {
        return new ProgresoParticipanteCalendar(participacion.diaPrograma(), participacion.zona(),
                mapearRol(participacion.rol()), participacion.suspendido(), participacion.celulaId(),
                participacion.duracionDias());
    }

    private static RolUsuario mapearRol(UserRole rol) {
        return switch (rol) {
            case ALCHEMIST -> RolUsuario.ALCHEMIST;
            // Soporte TI tiene lo de Administración (D-267): en este módulo cuenta como ADMIN.
            case ADMIN, IT_SUPPORT -> RolUsuario.ADMIN;
            case MENTOR_LEAD -> RolUsuario.MENTOR_LEAD;
            // El guía de aprendiz hace lo mismo que un mentor (D-265): en este módulo cuenta como MENTOR.
            case MENTOR, TRAINEE_GUIDE -> RolUsuario.MENTOR;
            case TRAINEE -> RolUsuario.TRAINEE;
        };
    }
}
