package com.renaser.os.users.api;

import com.renaser.os.shared.domain.DuracionDelPrograma;
import com.renaser.os.shared.domain.Formacion;
import com.renaser.os.shared.domain.UserId;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;

/**
 * Proyeccion PUBLICA de `participantes_programa` + `usuarios` — el contrato que
 * `points`, `phasecontracts`, `habits`, `rocks`, `calendar` y `community` deberian usar
 * en vez de su propia query nativa contra la BD ajena (CLAUDE.MD: "expongo un endpoint,
 * la forma senior, no quiero exponer la BD de frente"). Ninguno de esos 6 modulos fue
 * refactorizado todavia para consumir esto — lo hace el dueño del repo en otra sesion,
 * una vez que los agentes en paralelo terminen.
 *
 * <p><b>{@code inscrito=false} es un caso legitimo y frecuente, NUNCA {@code Optional.empty()}.</b>
 * El programa de 90 dias es obligatorio solo para APRENDIZ — opcional para el resto de
 * roles (comentario de `participantes_programa` en el baseline). {@link ParticipacionProgramaFinder#deParticipante}
 * devuelve {@code Optional.empty()} SOLO cuando el {@link UserId} no existe en `usuarios`;
 * un usuario real sin fila de programa aparece igual, con {@code inscrito=false} y
 * defaults seguros. Ya causo un bug real cuando `calendar` hacia INNER JOIN: un ADMIN sin
 * fila de participante desaparecia entero y el endpoint devolvia 404.
 *
 * <p>{@code fechaInicio}/{@code celulaId}/{@code mentorId} son {@code null} cuando
 * {@code inscrito=false} — no tienen un default seguro que no sea enganoso. {@code
 * diaPrograma} (0), {@code zona} ('America/Lima', el mismo default de la columna) y
 * {@code fase} (fase inicial) si tienen default seguro y nunca son null: los consumidores
 * que ya los usan sin chequear {@code inscrito} (ver `ConsultarProgresoParticipanteAcademyPort`)
 * no revientan.
 *
 * @param participanteId id del usuario (= `usuarios.id` = `participantes_programa.usuario_id`)
 * @param inscrito       si existe fila en `participantes_programa`
 * @param diaPrograma    `participantes_programa.dia_programa`, 0 si no inscrito
 * @param fechaInicio    `participantes_programa.fecha_inicio`, null si no inscrito. <b>Antes de la
 *                       activacion es PROVISIONAL</b> (mañana en su zona, la pone el alta) y no es
 *                       un Dia 1: para mostrar el inicio del programa, {@link #diaUnoElegido()}
 * @param zona           `participantes_programa.timezone`, 'America/Lima' si no inscrito
 * @param fase           `participantes_programa.fase`, fase inicial si no inscrito
 * @param celulaId       `participantes_programa.celula_id`, null si no inscrito o sin celula
 * @param mentorId       `participantes_programa.mentor_id`, null si no inscrito o sin mentor asignado
 * @param rol            `usuarios.rol` — existe para CUALQUIER usuario, inscrito o no
 * @param suspendido     `usuarios.estado = 'SUSPENDIDO'` — idem
 * @param formacion      `participantes_programa.formacion` (spec 022): la formación en la que hace su programa; la Escuela si no está inscrito
 * @param duracionDias   `participantes_programa.duracion_dias`: SU duración en días (90 o 365); 90 si no está inscrito
 * @param terminoEl      el último día de su programa SOLO si ya pasó en su zona (spec 065); {@code null} si sigue en él
 * @param activado       `participantes_programa.programa_activado_en IS NOT NULL`. Es distinto
 *                       de {@code inscrito}: una cuenta aprobada tiene fila pero el reloj no
 *                       arranca hasta que firma los Terminos, y el cron nocturno la saltea.
 *                       El acompañamiento lo necesita para no meter a recepcion a alguien
 *                       cuyo programa todavia no empezo (plan.md §4.1).
 */
public record ParticipacionPrograma(
        UserId participanteId,
        boolean inscrito,
        int diaPrograma,
        LocalDate fechaInicio,
        ZoneId zona,
        FasePrograma fase,
        UUID celulaId,
        UserId mentorId,
        UserRole rol,
        boolean suspendido,
        boolean activado,
        Formacion formacion,
        int duracionDias,
        LocalDate terminoEl) {

    /** Firma sin {@code terminoEl}: un programa que todavía no terminó. */
    public ParticipacionPrograma(UserId participanteId, boolean inscrito, int diaPrograma, LocalDate fechaInicio, ZoneId zona,
                                 FasePrograma fase, UUID celulaId, UserId mentorId, UserRole rol, boolean suspendido,
                                 boolean activado, Formacion formacion, int duracionDias) {
        this(participanteId, inscrito, diaPrograma, fechaInicio, zona, fase, celulaId, mentorId, rol, suspendido, activado,
                formacion, duracionDias, null);
    }

    /**
     * Ya pasó el último día de su programa, en SU zona (spec 065). El propio último día todavía es parte del programa, aunque
     * {@code programa_completado} se marque ese mismo día.
     */
    public boolean programaTerminado() {
        return terminoEl != null;
    }

    /**
     * Firma de antes de las formaciones (11 campos): una persona sin dato es de la Escuela y su programa dura 90 días (spec 022, FR-018). Se
     * conserva para no obligar a cada módulo y a cada prueba que arma una proyección a decir una formación que no le interesa.
     */
    public ParticipacionPrograma(UserId participanteId, boolean inscrito, int diaPrograma, LocalDate fechaInicio, ZoneId zona,
                                 FasePrograma fase, UUID celulaId, UserId mentorId, UserRole rol, boolean suspendido,
                                 boolean activado) {
        this(participanteId, inscrito, diaPrograma, fechaInicio, zona, fase, celulaId, mentorId, rol, suspendido, activado,
                Formacion.POR_DEFECTO, DuracionDelPrograma.POR_DEFECTO);
    }

    /**
     * El Dia 1 que la persona eligio, o {@code null} si todavia no lo eligio (D-201, E-336).
     *
     * <p>Antes de la activacion {@link #fechaInicio} es un valor provisional: al aprobar la cuenta
     * se guarda "mañana en su zona" ({@code ParticipacionPrograma.inscribirTraineeAprobado}) porque
     * la columna es {@code NOT NULL}, y {@code activarPrograma} lo pisa con la fecha que la persona
     * elige. Si la persona tarda en activar, ese valor queda en el pasado: mostrarlo como el inicio
     * del programa es mostrar un Dia 1 que nunca existio. {@link #diaPrograma} ya se protege igual
     * (queda en 0 mientras no esta activado).
     */
    public LocalDate diaUnoElegido() {
        return activado ? fechaInicio : null;
    }
}
