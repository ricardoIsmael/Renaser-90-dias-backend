package com.renaser.os.community.api;

import com.renaser.os.shared.domain.Formacion;
import com.renaser.os.shared.domain.UserId;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Lo que `community` expone sobre el acompañamiento: quién acompaña a quién y entre qué fechas.
 *
 * <p><b>Por qué existe.</b> El historial de asignaciones es el agregado
 * {@code AsignacionCelula}, interno de este módulo. El seguimiento semanal y la evaluación
 * mensual lo necesitan, pero viven afuera (en {@code mentoring}) porque cruzan hacia
 * {@code habits} y {@code evidence}, y meterlos acá cerraría el ciclo
 * {@code community → evidence → points → community} que Spring Modulith rechaza — {@code points}
 * ya depende de {@code community} para el ranking de células.
 *
 * <p>Devuelve records planos, nunca el agregado: quien consume no puede cerrar un intervalo por
 * accidente.
 */
public interface AcompanamientoFinder {

    /**
     * Tramos en los que {@code mentorId} acompañó, recortados a la ventana pedida.
     *
     * @param hasta {@code null} = abierto hacia adelante.
     */
    List<TramoDeAcompanamiento> tramosDeMentor(UserId mentorId, Instant desde, Instant hasta);

    /**
     * Igual que {@link #tramosDeMentor} pero también con los tramos de función GUIA (spec 057, «Mis grupos anteriores»: mentor o guía). El
     * valor por defecto devuelve solo los de mentor; {@code community} lo sobrescribe.
     */
    default List<TramoDeAcompanamiento> tramosDeAcompanante(UserId acompananteId, Instant desde, Instant hasta) {
        return tramosDeMentor(acompananteId, desde, hasta);
    }

    /** Aprendices con pertenencia vigente a ese grupo en ese instante. */
    List<UserId> aprendicesVigentes(UUID grupoId, Instant instante);

    /**
     * Tramos de pertenencia de cada aprendiz a ese grupo, recortados a la ventana. Es lo que
     * permite atribuir una obligación al mentor que efectivamente estaba: la ventana real es la
     * intersección de las dos pertenencias.
     */
    List<TramoDeAprendiz> tramosDeAprendices(UUID grupoId, Instant desde, Instant hasta);

    /**
     * {@link #aprendicesVigentes} de varios grupos a la vez (plan de escala, foco 3a): el padrón del líder lo pedía grupo por grupo.
     * Cada lista es la misma que daría {@code aprendicesVigentes}, en el mismo orden; un grupo sin aprendices queda con la lista
     * vacía. El cuerpo por defecto pregunta de a uno (dobles de prueba); el servicio real lee las asignaciones de todos juntos.
     */
    default java.util.Map<UUID, List<UserId>> aprendicesVigentesDe(java.util.Collection<UUID> grupoIds, Instant instante) {
        java.util.Map<UUID, List<UserId>> resultado = new java.util.LinkedHashMap<>();
        for (UUID grupoId : new java.util.LinkedHashSet<>(grupoIds)) {
            resultado.put(grupoId, aprendicesVigentes(grupoId, instante));
        }
        return resultado;
    }

    /**
     * Lo que la evaluación del mes lee de {@code community} para VARIOS mentores, leído de una vez (plan de escala, foco 3b): sus
     * historiales, los grupos que acompañaron con sus políticas y las asignaciones de esos grupos. Las tres preguntas responden
     * exactamente lo mismo que {@link #tramosDeMentor}, {@link #tramosDeAprendices} y {@link #grupo}; lo que no se leyó de antemano
     * (otro mentor, otro grupo) se pregunta como siempre. El cuerpo por defecto no lee nada de antemano.
     */
    default HistorialDeMentores historialDeMentores(java.util.Collection<UserId> mentores) {
        AcompanamientoFinder deAUno = this;
        return new HistorialDeMentores() {
            @Override
            public List<TramoDeAcompanamiento> tramosDeMentor(UserId mentorId, Instant desde, Instant hasta) {
                return deAUno.tramosDeMentor(mentorId, desde, hasta);
            }

            @Override
            public List<TramoDeAprendiz> tramosDeAprendices(UUID grupoId, Instant desde, Instant hasta) {
                return deAUno.tramosDeAprendices(grupoId, desde, hasta);
            }

            @Override
            public java.util.Optional<GrupoBasico> grupo(UUID grupoId) {
                return deAUno.grupo(grupoId);
            }
        };
    }

    /** Las tres lecturas de la evaluación de un mentor, con las mismas respuestas que las de {@link AcompanamientoFinder}. */
    interface HistorialDeMentores {

        List<TramoDeAcompanamiento> tramosDeMentor(UserId mentorId, Instant desde, Instant hasta);

        List<TramoDeAprendiz> tramosDeAprendices(UUID grupoId, Instant desde, Instant hasta);

        java.util.Optional<GrupoBasico> grupo(UUID grupoId);
    }

    /**
     * TODOS los que pertenecen hoy al grupo: aprendices, mentor, guías y soporte.
     *
     * <p>Es la "lista deseada" contra la que el chat reconcilia sus participantes. Se pide
     * entera y no como diferencia: así un evento reentregado fuera de orden no puede
     * reincorporar a quien ya salió.
     */
    List<UserId> integrantesVigentes(UUID grupoId, Instant instante);

    /**
     * Quienes acompañan hoy al grupo de persona a persona: su mentor y, en la recepción, sus
     * guías. Deja afuera a {@code SOPORTE} (ADMIN/ALCHEMIST cubriendo el grupo): el staff ya
     * tiene su propio chat con cada aprendiz (D-136), y el chat de dos es solo con quien lo
     * acompaña (D-173). Vacío si el grupo no está operativo en ese instante.
     */
    List<UserId> acompanantesVigentes(UUID grupoId, Instant instante);

    /**
     * Si {@code usuarioId} pertenece hoy al grupo, con cualquier función.
     *
     * <p>Existe para que el chat pueda revalidar en cada acción en vez de confiar en su
     * proyección de participantes: la proyección acelera las consultas, pero si se queda vieja
     * concede acceso a alguien que ya rotó (plan.md §6).
     */
    boolean esIntegranteVigente(UUID grupoId, UserId usuarioId, Instant instante);

    /**
     * Si {@code actorId} acompaña VIGENTEMENTE ese grupo. Vigente, no "alguna vez": un exmentor
     * con el token todavía válido no pasa. Y en su formación: quien trabaja en varias acompaña solo los grupos de la
     * que tiene activa (spec 022), así que el grupo de la otra se responde como un grupo ajeno. Es la pregunta de los
     * caminos con sesión; para saber si el grupo corre, sin preguntar por nadie, está {@link #grupoOperativo}.
     */
    boolean acompanaVigente(UserId actorId, UUID grupoId, Instant instante);

    /**
     * Si el grupo está corriendo en ese instante: dentro de su periodo, en el día de su cohorte. Es la
     * misma condición que exigen {@link #esIntegranteVigente} y {@link #integrantesVigentes}, sin
     * preguntar por nadie. La pide el chat (D-225) para que el Admin vea el chat de un grupo en el que
     * no está asignado solo mientras ese grupo siga en curso, igual que sus integrantes.
     */
    boolean grupoOperativo(UUID grupoId, Instant instante);

    /**
     * El día en que terminó el grupo (el último día de su periodo, inclusivo), si ya terminó mirado en el día de su cohorte en ese instante
     * (spec 057, «Mis grupos anteriores»). Vacío si el grupo no tiene periodo, todavía corre o todavía no empezó: un grupo programado no es un
     * grupo anterior.
     */
    default java.util.Optional<java.time.LocalDate> finDelGrupoYaTerminado(UUID grupoId, Instant instante) {
        return java.util.Optional.empty();
    }

    /**
     * Si el grupo es la recepción de bienvenida (el grupo inicial que atienden las guías). Spec 057: «Mis grupos anteriores» no lo lista, igual
     * que los grupos activos del mentor no lo muestran. El valor por defecto es {@code false}; {@code community} lo sobrescribe.
     */
    default boolean esGrupoDeRecepcion(UUID grupoId) {
        return false;
    }

    /** Nombre y cohorte de un grupo, sin exponer el agregado. */
    java.util.Optional<GrupoBasico> grupo(UUID grupoId);

    /**
     * Grupos regulares con mentor vigente, para el barrido de avisos. La recepción queda fuera:
     * es transitoria y la atienden guías, no un mentor evaluado.
     */
    List<GrupoAcompanado> gruposConMentorVigente(Instant instante);

    /**
     * Los grupos regulares EN CURSO en ese instante (en el día de su cohorte), tengan mentor o no:
     * {@code mentorId} es null en los que no tienen. La recepción queda fuera. Lo pide el semáforo
     * por grupos del líder de la semana en curso (D-240): un grupo sin mentor tiene que verse ahí,
     * no desaparecer como en {@link #gruposConMentorVigente}.
     */
    List<GrupoAcompanado> gruposRegularesEnCurso(Instant instante);

    /**
     * Los grupos regulares que estuvieron en curso al menos un día entre {@code desde} y
     * {@code hasta} (los dos incluidos, días locales de la cohorte de cada grupo), con el mentor de
     * ESE periodo: el último cuyo tramo tocó esos días, o null si no tuvo ninguno. Es lo que piden el
     * ranking de un mes pasado y el semáforo de una semana pasada (D-240): los grupos de entonces,
     * no los de hoy. La recepción queda fuera.
     */
    List<GrupoAcompanado> gruposRegularesEnCursoEntre(java.time.LocalDate desde, java.time.LocalDate hasta);

    /**
     * TODOS los grupos que están corriendo en ese instante —regulares y recepción, con o sin
     * mentor— con sus aprendices vigentes. Lo pide la lista de administración «¿A quién atiendo
     * hoy?» (S-4, 2026-09-26), que no puede dejar afuera a nadie activo: {@link #gruposConMentorVigente}
     * descarta la recepción y los grupos sin mentor, y por eso no sirve para esa pregunta.
     */
    List<GrupoConAprendices> gruposOperativos(Instant instante);

    /** {@code hasta} null = el tramo sigue abierto. Semiabierto {@code [desde, hasta)}. */
    record TramoDeAcompanamiento(UUID grupoId, String grupoNombre, Instant desde, Instant hasta) {
    }

    record TramoDeAprendiz(UserId aprendizId, Instant desde, Instant hasta) {
    }

    record GrupoBasico(UUID grupoId, String nombre, UUID cohorteId, String zonaHoraria) {
    }

    /**
     * @param recepcion  si es el grupo de bienvenida (lo atienden guías, no un mentor)
     * @param mentorId   su mentor vigente; null si no tiene (o si es la recepción)
     * @param aprendices los aprendices vigentes del grupo, sin repetir
     */
    record GrupoConAprendices(UUID grupoId, String nombre, boolean recepcion, UserId mentorId,
                              List<UserId> aprendices, Formacion formacion) {

        /** Firma de antes de las formaciones (spec 022): un grupo sin dato es de la Escuela. */
        public GrupoConAprendices(UUID grupoId, String nombre, boolean recepcion, UserId mentorId, List<UserId> aprendices) {
            this(grupoId, nombre, recepcion, mentorId, aprendices, Formacion.POR_DEFECTO);
        }
    }

    /**
     * @param mentorId               su mentor; nunca null en {@link #gruposConMentorVigente}, puede
     *                               serlo en {@link #gruposRegularesEnCurso} y
     *                               {@link #gruposRegularesEnCursoEntre} (grupo sin mentor)
     * @param diasSinActividadAlerta umbral de la política de su cohorte (P-06). Viaja acá para
     *                               que quien barre no tenga que volver a preguntar por cohorte.
     */
    record GrupoAcompanado(UUID grupoId, String nombre, UserId mentorId, UUID cohorteId, String zonaHoraria,
                            int diasSinActividadAlerta, Formacion formacion) {

        /** Firma de antes de las formaciones (spec 022): un grupo sin dato es de la Escuela. */
        public GrupoAcompanado(UUID grupoId, String nombre, UserId mentorId, UUID cohorteId, String zonaHoraria,
                               int diasSinActividadAlerta) {
            this(grupoId, nombre, mentorId, cohorteId, zonaHoraria, diasSinActividadAlerta, Formacion.POR_DEFECTO);
        }
    }
}
