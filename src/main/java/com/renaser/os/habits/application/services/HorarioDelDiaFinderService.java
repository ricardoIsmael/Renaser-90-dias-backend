package com.renaser.os.habits.application.services;

import com.renaser.os.habits.api.HorarioDelDiaFinder;
import com.renaser.os.habits.application.ports.in.preferencia.ConsultarPreferenciasHorarioUseCase;
import com.renaser.os.habits.application.ports.in.preferencia.ConsultarPreferenciasHorarioUseCase.CambioProgramado;
import com.renaser.os.habits.application.ports.in.preferencia.ConsultarPreferenciasHorarioUseCase.CuotaEdicion;
import com.renaser.os.habits.application.ports.in.preferencia.ConsultarPreferenciasHorarioUseCase.HorarioDeHabito;
import com.renaser.os.habits.application.ports.in.preferencia.ConsultarPreferenciasHorarioUseCase.ResumenPreferenciasHorario;
import com.renaser.os.habits.application.ports.out.desbloqueo.LoadDesbloqueoHabitoPort;
import com.renaser.os.habits.application.ports.out.habito.LoadHabitoPort;
import com.renaser.os.habits.application.ports.out.participante.ConsultarProgresoParticipanteHabitsPort;
import com.renaser.os.habits.application.ports.out.participante.ConsultarProgresoParticipanteHabitsPort.ProgresoParticipanteHabits;
import com.renaser.os.habits.application.ports.out.preferencia.LoadPreferenciaHorarioPort;
import com.renaser.os.habits.application.ports.out.registro.LoadRegistroHabitoPort;
import com.renaser.os.habits.domain.model.desbloqueo.DesbloqueoHabito;
import com.renaser.os.habits.domain.model.habito.Habito;
import com.renaser.os.habits.domain.model.habito.HabitoId;
import com.renaser.os.habits.domain.model.preferencia.CuotaEdicionHorario;
import com.renaser.os.shared.domain.Clock;
import com.renaser.os.shared.domain.UserId;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Implementa {@link HorarioDelDiaFinder} (2026-09-23). Fachada delgada, mismo patron que
 * {@link AgendaDelDiaFinderService}: el horario resuelto y la cuota los da
 * {@link ConsultarPreferenciasHorarioUseCase} — el mismo que responde
 * {@code GET /api/v1/habit-preferences?date=} —, y aca NO se reimplementa ni la precedencia ni el
 * conteo de cupo.
 *
 * <p>Lo unico que suma son tres marcas que aquel GET no trae y que el acompanante necesita para no
 * proponer algo imposible, cada una leida con la regla que ya existe:
 * <ul>
 *   <li><b>apagado</b>: los mismos dos puertos que junta {@code RegistroService.generarInterno}
 *       (apagado por fecha, V38, y por dia de semana, V40);</li>
 *   <li><b>pausado</b>: {@link DesbloqueoHabito#estaPausadoEl}, igual que el generador;</li>
 *   <li><b>obligatorio</b>: {@code Habito.desactivable()} (V18);</li>
 *   <li><b>todaviaNoLeToca</b> (spec 015): {@link DesbloqueoHabito#todaviaNoLeToca}, la misma cuenta del generador
 *       con el dia de programa de LA FECHA consultada. {@code claveSistema} viaja con el habito.</li>
 * </ul>
 *
 * <p><b>"Hoy" se resuelve aca, en la zona del participante</b> (regla 02, E-91), y se le pasa al
 * caso de uso ya como fecha explicita: asi las marcas y el horario hablan del MISMO dia.
 */
@Service
public class HorarioDelDiaFinderService implements HorarioDelDiaFinder {

    private final ConsultarPreferenciasHorarioUseCase consultarPreferenciasUseCase;
    private final ConsultarProgresoParticipanteHabitsPort progresoPort;
    private final LoadHabitoPort loadHabitoPort;
    private final LoadPreferenciaHorarioPort loadPreferenciaPort;
    private final LoadDesbloqueoHabitoPort loadDesbloqueoPort;
    private final LoadRegistroHabitoPort loadRegistroPort;
    private final Clock clock;
    private final HoraDeUnHabitoEnLote horaDeUnHabitoEnLote;

    public HorarioDelDiaFinderService(ConsultarPreferenciasHorarioUseCase consultarPreferenciasUseCase,
                                      ConsultarProgresoParticipanteHabitsPort progresoPort,
                                      LoadHabitoPort loadHabitoPort, LoadPreferenciaHorarioPort loadPreferenciaPort,
                                      LoadDesbloqueoHabitoPort loadDesbloqueoPort,
                                      LoadRegistroHabitoPort loadRegistroPort, Clock clock,
                                      HoraDeUnHabitoEnLote horaDeUnHabitoEnLote) {
        this.consultarPreferenciasUseCase = consultarPreferenciasUseCase;
        this.progresoPort = progresoPort;
        this.loadHabitoPort = loadHabitoPort;
        this.loadPreferenciaPort = loadPreferenciaPort;
        this.loadDesbloqueoPort = loadDesbloqueoPort;
        this.loadRegistroPort = loadRegistroPort;
        this.clock = clock;
        this.horaDeUnHabitoEnLote = horaDeUnHabitoEnLote;
    }

    @Override
    public Map<UserId, java.time.LocalTime> horaDeUnHabito(java.util.Collection<UserId> personas, java.util.UUID habitoId, LocalDate fecha) {
        return horaDeUnHabitoEnLote.de(personas, HabitoId.of(habitoId), fecha);
    }

    @Override
    @Transactional(readOnly = true)
    public HorariosDelDia deFecha(UserId participanteId, LocalDate fecha) {
        ProgresoParticipanteHabits progreso = progresoPort.deParticipante(participanteId)
                .orElseThrow(() -> new NoSuchElementException("Participante no encontrado: " + participanteId));
        ZoneId zona = ZoneId.of(progreso.timezone());
        LocalDate hoy = clock.now().atZone(zona).toLocalDate();
        DiaConsultado dia = new DiaConsultado(participanteId, fecha == null ? hoy : fecha, zona);
        // El caso de uso valida suspension y resuelve horario + cuota: no se repite nada de eso.
        ResumenPreferenciasHorario resumen = consultarPreferenciasUseCase.consultar(participanteId, dia.fecha());
        // Misma cuenta que usa el caso de uso para su `diaObjetivo`, que no la expone.
        int diaPrograma = Math.toIntExact(progreso.diaPrograma() + ChronoUnit.DAYS.between(hoy, dia.fecha()));
        return new HorariosDelDia(dia.fecha(), diaPrograma, horariosDe(dia, diaPrograma, resumen.habitos()),
                cuotaDe(resumen.cuota()));
    }

    private List<HorarioResuelto> horariosDe(DiaConsultado dia, int diaPrograma, List<HorarioDeHabito> horarios) {
        if (horarios.isEmpty()) {
            return List.of();
        }
        Set<HabitoId> apagados = apagadosEn(dia);
        List<DesbloqueoHabito> plan = loadDesbloqueoPort.deParticipante(dia.participanteId());
        List<HabitoId> candidatos = candidatosANoTocarAun(diaPrograma, plan);
        Map<HabitoId, Integer> yaGenerados = candidatos.isEmpty() ? Map.of()
                : loadRegistroPort.diaProgramaMasAltoGeneradoPorHabito(dia.participanteId(), candidatos);
        return resueltos(dia, diaPrograma, horarios, apagados, plan, yaGenerados, habitosEntre(horarios));
    }

    /**
     * Foco 2 del plan de escala (A-1, issue #212): {@link #deFecha} para cada fecha del rango, con cada capa leida UNA vez para todo el rango: la
     * participacion, los horarios ({@link ConsultarPreferenciasHorarioUseCase#horariosEntre}), los apagados por fecha y por dia de la semana, el
     * plan de desbloqueos, «ya corrio» (una consulta con los candidatos de todas las fechas) y los habitos por id. Cada fecha se arma con
     * {@link #resueltos}, lo mismo que la lectura de un dia. Sin cuota: ningun llamador de una semana la usa.
     */
    @Override
    @Transactional(readOnly = true)
    public Map<LocalDate, HorariosDelDia> deFechas(UserId participanteId, LocalDate desde, LocalDate hasta) {
        ProgresoParticipanteHabits progreso = progresoPort.deParticipante(participanteId)
                .orElseThrow(() -> new NoSuchElementException("Participante no encontrado: " + participanteId));
        ZoneId zona = ZoneId.of(progreso.timezone());
        LocalDate hoy = clock.now().atZone(zona).toLocalDate();
        Map<LocalDate, List<HorarioDeHabito>> horarios = consultarPreferenciasUseCase.horariosEntre(participanteId, desde, hasta);
        boolean algunoConHabitos = horarios.values().stream().anyMatch(delDia -> !delDia.isEmpty());
        Map<LocalDate, Set<HabitoId>> apagados = algunoConHabitos
                ? loadPreferenciaPort.habitosApagadosEntre(participanteId, desde, hasta) : Map.of();
        List<DesbloqueoHabito> plan = algunoConHabitos ? loadDesbloqueoPort.deParticipante(participanteId) : List.of();
        Map<LocalDate, Integer> diaDelPrograma = new LinkedHashMap<>();
        Set<HabitoId> todosLosCandidatos = new LinkedHashSet<>();
        List<HorarioDeHabito> todosLosHorarios = new ArrayList<>();
        desde.datesUntil(hasta.plusDays(1)).forEach(fecha -> {
            int dia = Math.toIntExact(progreso.diaPrograma() + ChronoUnit.DAYS.between(hoy, fecha));
            diaDelPrograma.put(fecha, dia);
            List<HorarioDeHabito> delDia = horarios.getOrDefault(fecha, List.of());
            if (!delDia.isEmpty()) {
                todosLosCandidatos.addAll(candidatosANoTocarAun(dia, plan));
                todosLosHorarios.addAll(delDia);
            }
        });
        Map<HabitoId, Integer> yaGenerados = todosLosCandidatos.isEmpty() ? Map.of()
                : loadRegistroPort.diaProgramaMasAltoGeneradoPorHabito(participanteId, List.copyOf(todosLosCandidatos));
        Map<HabitoId, Habito> habitos = todosLosHorarios.isEmpty() ? Map.of() : habitosEntre(todosLosHorarios);
        Map<LocalDate, HorariosDelDia> porFecha = new LinkedHashMap<>();
        diaDelPrograma.forEach((fecha, dia) -> {
            List<HorarioDeHabito> delDia = horarios.getOrDefault(fecha, List.of());
            List<HorarioResuelto> resueltos = delDia.isEmpty() ? List.of()
                    : resueltos(new DiaConsultado(participanteId, fecha, zona), dia, delDia, apagados.getOrDefault(fecha, Set.of()), plan,
                            soloDe(yaGenerados, candidatosANoTocarAun(dia, plan)), habitos);
            porFecha.put(fecha, new HorariosDelDia(fecha, dia, resueltos, null));
        });
        return porFecha;
    }

    /** Lo ya leido de UN dia armado como horarios resueltos: el MISMO armado para la lectura de un dia y para la de un rango. */
    private static List<HorarioResuelto> resueltos(DiaConsultado dia, int diaPrograma, List<HorarioDeHabito> horarios, Set<HabitoId> apagados,
                                                   List<DesbloqueoHabito> plan, Map<HabitoId, Integer> yaGenerados,
                                                   Map<HabitoId, Habito> habitos) {
        Set<HabitoId> pausados = pausadosEn(dia, plan);
        Set<HabitoId> sinTocarAun = sinTocarAunEn(diaPrograma, plan, yaGenerados);
        return horarios.stream()
                .map(horario -> resuelto(horario, habitos.get(horario.habitoId()),
                        new Marcas(apagados.contains(horario.habitoId()), pausados.contains(horario.habitoId()),
                                sinTocarAun.contains(horario.habitoId()))))
                .toList();
    }

    /** De «ya corrio», solo lo de los candidatos de ESE dia: lo mismo que la lectura de un dia habria pedido. */
    private static Map<HabitoId, Integer> soloDe(Map<HabitoId, Integer> yaGenerados, List<HabitoId> candidatos) {
        Map<HabitoId, Integer> delDia = new java.util.HashMap<>();
        candidatos.stream().filter(yaGenerados::containsKey).forEach(id -> delDia.put(id, yaGenerados.get(id)));
        return delDia;
    }

    private static HorarioResuelto resuelto(HorarioDeHabito horario, Habito habito, Marcas marcas) {
        boolean obligatorio = habito != null && !habito.desactivable();
        return new HorarioResuelto(horario.habitoId().value(), horario.titulo(), horario.horaDisparo(),
                horario.horaLimite(), horario.personalizado(), marcas.apagado(), marcas.pausado(), obligatorio,
                cambioDe(horario.cambioProgramado()), marcas.sinTocarAun(),
                habito == null ? null : habito.claveSistema());
    }

    /** Los dos interruptores que junta el generador diario: por fecha (V38) y por dia de semana (V40). */
    private Set<HabitoId> apagadosEn(DiaConsultado dia) {
        Set<HabitoId> apagados = new HashSet<>(loadPreferenciaPort.habitosApagadosEn(dia.participanteId(),
                dia.fecha()));
        apagados.addAll(loadPreferenciaPort.habitosApagadosEnDiaSemana(dia.participanteId(),
                dia.fecha().getDayOfWeek()));
        return apagados;
    }

    private static Set<HabitoId> pausadosEn(DiaConsultado dia, List<DesbloqueoHabito> plan) {
        return plan.stream()
                .filter(desbloqueo -> desbloqueo.estaPausadoEl(dia.fecha(), dia.zona()))
                .map(DesbloqueoHabito::habitoId)
                .collect(Collectors.toSet());
    }

    /**
     * Los que el generador no crearia ese dia porque su desbloqueo no llego (D-196: salvo que ya hayan corrido).
     * La cuenta usa el dia de programa de LA FECHA, no el de hoy: para un dia por venir, es cuando llegara.
     * {@code yaGenerados} trae solo los candidatos de {@link #candidatosANoTocarAun} (una consulta para todos, y solo si hay alguno).
     */
    private static Set<HabitoId> sinTocarAunEn(int diaPrograma, List<DesbloqueoHabito> plan, Map<HabitoId, Integer> yaGenerados) {
        return plan.stream()
                .filter(d -> d.todaviaNoLeToca(diaPrograma, yaGenerados.get(d.habitoId())))
                .map(DesbloqueoHabito::habitoId)
                .collect(Collectors.toSet());
    }

    /** Los habitos del plan cuyo desbloqueo es posterior a ese dia del programa: los unicos para los que importa si ya corrieron. */
    private static List<HabitoId> candidatosANoTocarAun(int diaPrograma, List<DesbloqueoHabito> plan) {
        return plan.stream().filter(d -> d.diaDesbloqueo() > diaPrograma).map(DesbloqueoHabito::habitoId).toList();
    }

    /** UNA consulta para todos los habitos del dia, nunca una por habito. */
    private Map<HabitoId, Habito> habitosEntre(List<HorarioDeHabito> horarios) {
        Set<HabitoId> ids = horarios.stream().map(HorarioDeHabito::habitoId).collect(Collectors.toSet());
        return loadHabitoPort.porIds(ids).stream().collect(Collectors.toMap(Habito::id, habito -> habito));
    }

    private static CambioHorarioProgramado cambioDe(CambioProgramado cambio) {
        return cambio == null ? null
                : new CambioHorarioProgramado(cambio.horaDisparo(), cambio.horaLimite(), cambio.fechaEfectiva());
    }

    private static CuotaCambiosHorario cuotaDe(CuotaEdicion cuota) {
        return new CuotaCambiosHorario(cuota.cambiosUsados(), cuota.cambiosRestantes(), cuota.cambiosLimite(),
                CuotaEdicionHorario.PERIODO_LIBRE.equals(cuota.periodo()));
    }

    /** El dia que se consulta, ya en el calendario del participante, con lo necesario para leerlo. */
    private record DiaConsultado(UserId participanteId, LocalDate fecha, ZoneId zona) {
    }

    /** Las tres marcas que dicen que un habito no va ese dia, ya resueltas para un habito. */
    private record Marcas(boolean apagado, boolean pausado, boolean sinTocarAun) {
    }
}
