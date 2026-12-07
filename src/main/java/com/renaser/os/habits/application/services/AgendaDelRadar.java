package com.renaser.os.habits.application.services;

import com.renaser.os.habits.api.HorarioDelDiaFinder;
import com.renaser.os.habits.api.HorarioDelDiaFinder.HorarioResuelto;
import com.renaser.os.habits.api.HorarioDelDiaFinder.HorariosDelDia;
import com.renaser.os.habits.domain.model.radar.DiaDelRadar;
import com.renaser.os.habits.domain.model.radar.HorarioDelRadar;
import com.renaser.os.habits.domain.model.radar.MiRadar;
import com.renaser.os.habits.domain.model.radar.PlanDeMiRadar;
import com.renaser.os.shared.domain.Clock;
import com.renaser.os.shared.domain.UserId;
import org.springframework.stereotype.Component;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

/**
 * Arma Mi Radar con el horario de la persona (spec 019): para cada dia de la semana busca su Despertar y su Dormir
 * ({@link HorarioDelDiaFinder}, que ya resuelve la hora propia de cada dia —spec 008—, lo apagado y lo pausado) y deja que
 * {@link HorarioDelRadar} decida las horas. No autoriza: quien lo usa ya lo hizo. Una sola cuenta para tres lectores: la
 * propia persona (la semana), el registro (hoy) y las fichas (hoy).
 *
 * <p>Cada dia se resuelve con la PROXIMA fecha en que cae (hoy incluido): es la que dice como sonara su alarma semanal.
 */
@Component
class AgendaDelRadar {

    private final HorarioDelDiaFinder horarios;
    private final Clock clock;

    AgendaDelRadar(HorarioDelDiaFinder horarios, Clock clock) {
        this.horarios = horarios;
        this.clock = clock;
    }

    /** Hoy en la zona de la persona (regla 02). */
    LocalDate hoy(ZoneId zona) {
        return hoy(zona, clock.now());
    }

    /** El «hoy» de la persona en ese instante (spec 048: la hora real de lo hecho sin red). */
    LocalDate hoy(ZoneId zona, Instant instante) {
        return instante.atZone(zona).toLocalDate();
    }

    /** El instante del reloj del programa (para dejar la hora lógica de lo que se guarda). */
    Instant ahora() {
        return clock.now();
    }

    /**
     * Los siete dias de la semana que se muestra. Las proximas fechas de los siete dias son hoy y los seis que siguen: su horario se lee de una
     * vez ({@link HorarioDelDiaFinder#deFechas}, foco 2 del plan de escala, issue #212) y no dia por dia.
     */
    PlanDeMiRadar semana(UserId participanteId, ZoneId zona, MiRadar guardado) {
        LocalDate hoy = hoy(zona);
        LocalDate lunes = HorarioDelRadar.lunesDeLaSemanaMostrada(hoy);
        Map<LocalDate, HorariosDelDia> horariosDeLaSemana = horarios.deFechas(participanteId, hoy, hoy.plusDays(6));
        List<DiaDelRadar> dias = IntStream.rangeClosed(1, 7).mapToObj(dia -> diaResuelto(guardado, hoy,
                horariosDeLaSemana.get(HorarioDelRadar.proximaFecha(dia, hoy)), lunes.plusDays(dia - 1L), dia)).toList();
        return new PlanDeMiRadar(guardado.encendido(), hoy, dias);
    }

    /**
     * Un día cualquiera con el horario DE ESA FECHA (spec 048: el Código Renaser hecho ayer sin red se revisa con el Despertar y
     * el Dormir de ayer, no con los de hoy).
     */
    DiaDelRadar delDia(UserId participanteId, MiRadar guardado, LocalDate fecha) {
        return diaResuelto(guardado, fecha, horarios.deFecha(participanteId, fecha), fecha, fecha.getDayOfWeek().getValue());
    }

    /** Solo el dia de hoy: lo que necesitan registrar y las fichas. */
    DiaDelRadar deHoy(UserId participanteId, ZoneId zona, MiRadar guardado) {
        LocalDate hoy = hoy(zona);
        return diaResuelto(guardado, hoy, horarios.deFecha(participanteId, hoy), hoy, hoy.getDayOfWeek().getValue());
    }

    /** {@code delDia}: el horario de la fecha que dice como suena ese dia (la proxima en que cae, o la pedida). */
    private static DiaDelRadar diaResuelto(MiRadar guardado, LocalDate hoy, HorariosDelDia delDia, LocalDate fechaMostrada, int dia) {
        return HorarioDelRadar.planDelDia(guardado.dia(dia), fechaMostrada, horaDe(delDia, "WAKE_UP"),
                horaDe(delDia, "SLEEP"), HorarioDelRadar.esEditable(DayOfWeek.of(dia), hoy));
    }

    /**
     * La hora del habito de sistema que se pide ({@code claveSistema}): la primera que no este apagada, en pausa ni por
     * venir y tenga hora. Sin ninguna, {@code null}: ese dia no hay horario y no se inventa uno.
     */
    private static LocalTime horaDe(HorariosDelDia delDia, String claveSistema) {
        return delDia.habitos().stream()
                .filter(habito -> claveSistema.equals(habito.claveSistema()))
                .filter(AgendaDelRadar::cuenta)
                .map(HorarioResuelto::horaDisparo)
                .findFirst().orElse(null);
    }

    private static boolean cuenta(HorarioResuelto habito) {
        return !habito.apagado() && !habito.pausado() && !habito.todaviaNoLeToca() && habito.horaDisparo() != null;
    }
}
