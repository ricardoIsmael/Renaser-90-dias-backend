package com.renaser.os.habits.api;

import com.renaser.os.shared.domain.UserId;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

/**
 * El horario YA RESUELTO de un dia del aprendiz, mas su cupo semanal de cambios de horario.
 *
 * <p>Primer consumidor: la herramienta {@code consultar_horarios} del acompanante de {@code rag}
 * (2026-09-23), que lo necesita antes de PROPONER un cambio ("te quedan 2 cambios esta semana").
 * Se expone aca y no se deja que {@code rag} lea {@code preferencias_horario} y compania por su
 * cuenta por la regla de siempre (D-41, regla 01): la precedencia fecha &gt; dia de semana &gt;
 * cambio general &gt; preferencia &gt; catalogo y la cuota de {@code CuotaEdicionHorario} viven en
 * este modulo y en ningun otro.
 *
 * <p><b>A diferencia de {@link AgendaDelDiaFinder}, si recibe fecha.</b> Aquel no la pide para que
 * nadie le pase la del servidor (E-91/E-105). Aca la fecha es la que el propio aprendiz pregunta
 * ("mi horario del jueves"), y el {@code null} —el caso "hoy"— se resuelve puertas adentro, en la
 * zona del participante. El llamador nunca calcula "hoy".
 *
 * <p>Ningun tipo de {@code habits.domain} cruza esta frontera: todo se traduce a los records de
 * abajo.
 */
public interface HorarioDelDiaFinder {

    /**
     * Llamada de modulo a modulo ya autorizada por quien invoca (mismo criterio que
     * {@link AgendaDelDiaFinder#deHoyDe}); el caso de uso de adentro igual rechaza a un suspendido.
     *
     * @param fecha el dia a consultar, en el calendario del participante; {@code null} = hoy en su
     *              zona
     * @throws java.util.NoSuchElementException si no tiene participacion en el programa
     * @throws com.renaser.os.shared.domain.NotAuthorizedException si la cuenta esta suspendida
     */
    HorariosDelDia deFecha(UserId participanteId, LocalDate fecha);

    /**
     * {@link #deFecha} para CADA fecha entre {@code desde} y {@code hasta} (inclusive), en una cantidad de consultas que no crece con los dias
     * (plan de escala, foco 2, issue #212). Es lo que necesitan Mi Radar y los huecos, que arman una semana entera y antes llamaban a
     * {@link #deFecha} una vez por dia (unas 20 consultas cada una). La precedencia es la misma (fecha &gt; dia de la semana &gt; cambio general &gt;
     * preferencia &gt; catalogo) y el resultado de cada fecha es identico al de {@link #deFecha}, salvo la cuota, que no viene ({@code null}):
     * ningun llamador de una semana la usa.
     *
     * <p>El cuerpo por defecto pregunta dia por dia (para los dobles de prueba, y conserva la cuota); la implementacion real lo sobreescribe.
     *
     * @return una entrada por fecha del rango, en orden
     * @throws java.util.NoSuchElementException si no tiene participacion en el programa
     * @throws com.renaser.os.shared.domain.NotAuthorizedException si la cuenta esta suspendida
     */
    default java.util.Map<LocalDate, HorariosDelDia> deFechas(UserId participanteId, LocalDate desde, LocalDate hasta) {
        java.util.Map<LocalDate, HorariosDelDia> porFecha = new java.util.LinkedHashMap<>();
        desde.datesUntil(hasta.plusDays(1)).forEach(fecha -> porFecha.put(fecha, deFecha(participanteId, fecha)));
        return porFecha;
    }

    /**
     * La hora de UN habito ese dia para VARIAS personas, en pocas consultas que no crecen con la cantidad de personas (auditoria de consultas del
     * 2026-11-02, H-01). Es lo que necesita una lista con una fila por persona («Habitos de todos → personas de un habito»), que antes llamaba a
     * {@link #deFecha} por fila (unas 20 consultas cada una). La precedencia es la misma (fecha &gt; dia de la semana &gt; cambio general &gt; preferencia &gt;
     * catalogo). Quien llama ya establecio que el habito le aplica a esas personas.
     *
     * <p>Sin entrada en el mapa = la persona no tiene hora ese dia (cuenta suspendida, sin programa, o ni ella ni el catalogo le fijan una). El cuerpo por
     * defecto pregunta de a una (para los dobles de prueba); la implementacion real lo sobreescribe.
     */
    default java.util.Map<UserId, LocalTime> horaDeUnHabito(java.util.Collection<UserId> personas, UUID habitoId, LocalDate fecha) {
        java.util.Map<UserId, LocalTime> horas = new java.util.LinkedHashMap<>();
        for (UserId persona : personas) {
            try {
                deFecha(persona, fecha).habitos().stream().filter(h -> h.habitoId().equals(habitoId)).map(HorarioResuelto::horaDisparo)
                        .filter(java.util.Objects::nonNull).findFirst().ifPresent(hora -> horas.put(persona, hora));
            } catch (java.util.NoSuchElementException | com.renaser.os.shared.domain.NotAuthorizedException sinHorario) {
                // sin hora: la cuenta no tiene programa o esta suspendida
            }
        }
        return horas;
    }

    /**
     * @param fecha       el dia efectivamente consultado (ya resuelto si se pidio "hoy")
     * @param diaPrograma el dia del programa que le corresponde a {@code fecha}: el de hoy mas la
     *                    distancia en dias. Puede caer fuera de [0, 90] si la fecha esta fuera del
     *                    programa — decidir que hacer con eso es del llamador
     * @param cuota       {@code null} solo cuando viene de {@link HorarioDelDiaFinder#deFechas}
     */
    record HorariosDelDia(LocalDate fecha, int diaPrograma, List<HorarioResuelto> habitos,
                          CuotaCambiosHorario cuota) {
    }

    /**
     * @param horaDisparo       {@code null} si ni el aprendiz ni el catalogo le fijan hora ese dia
     * @param personalizado     el horario lo eligio el aprendiz, no vino del catalogo
     * @param apagado           el aprendiz apago el habito para esa fecha o para ese dia de la
     *                          semana (V38/V40)
     * @param pausado           la pausa del plan ({@code habit-unlocks}) cubre esa fecha
     * @param obligatorio       {@code habitos.desactivable = false} (V18): no se puede pausar ni
     *                          apagar un dia
     * @param cambioProgramado  {@code null} salvo que haya un cambio general diferido esperando su
     *                          fecha
     * @param todaviaNoLeToca   el habito se eligio para mas adelante y su dia de desbloqueo no llego a esa fecha
     *                          (y nunca corrio): el generador diario no le crea registro. Spec 015: sin esta marca
     *                          un habito del plan que todavia no empieza ocuparia tiempo en los huecos
     * @param claveSistema      {@code habitos.clave_sistema} ({@code WAKE_UP}, {@code SLEEP}...), o {@code null}
     *                          si no tiene. Para reconocer a Despertar y Dormir por lo que son y no por su titulo,
     *                          que se renombra
     */
    record HorarioResuelto(UUID habitoId, String titulo, LocalTime horaDisparo, LocalTime horaLimite,
                           boolean personalizado, boolean apagado, boolean pausado, boolean obligatorio,
                           CambioHorarioProgramado cambioProgramado, boolean todaviaNoLeToca, String claveSistema) {

        /** La forma anterior a la spec 015, sin las dos marcas nuevas: no se sabe, asi que van en {@code false}/{@code null}. */
        public HorarioResuelto(UUID habitoId, String titulo, LocalTime horaDisparo, LocalTime horaLimite,
                               boolean personalizado, boolean apagado, boolean pausado, boolean obligatorio,
                               CambioHorarioProgramado cambioProgramado) {
            this(habitoId, titulo, horaDisparo, horaLimite, personalizado, apagado, pausado, obligatorio,
                    cambioProgramado, false, null);
        }
    }

    record CambioHorarioProgramado(LocalTime horaDisparo, LocalTime horaLimite, LocalDate desde) {
    }

    /**
     * La misma cuota que cobra el PATCH de horario, de la semana de programa de la fecha consultada.
     *
     * @param semanaDeAcomodoLibre la primera semana del programa los cambios inmediatos no cuestan
     *                             cupo ({@code CuotaEdicionHorario.DIAS_DE_ACOMODO_LIBRE})
     */
    record CuotaCambiosHorario(int usados, int restantes, int limite, boolean semanaDeAcomodoLibre) {
    }
}
