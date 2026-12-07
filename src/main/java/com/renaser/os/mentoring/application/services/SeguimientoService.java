package com.renaser.os.mentoring.application.services;

import com.renaser.os.community.api.AcompanamientoFinder;
import com.renaser.os.community.api.AcompanamientoFinder.GrupoBasico;
import com.renaser.os.community.api.AcompanamientoFinder.HistorialDeMentores;
import com.renaser.os.community.api.AcompanamientoFinder.TramoDeAcompanamiento;
import com.renaser.os.community.api.AcompanamientoFinder.TramoDeAprendiz;
import com.renaser.os.evidence.api.EntregaDeEvidencia;
import com.renaser.os.evidence.api.EntregasPorRegistroFinder;
import com.renaser.os.habits.api.ObligacionHabito;
import com.renaser.os.habits.api.ObligacionesHistoricasFinder;
import com.renaser.os.mentoring.api.SemanaDelAlumno;
import com.renaser.os.mentoring.application.ports.in.ConsultarEvaluacionPropiaUseCase;
import com.renaser.os.mentoring.application.ports.in.ConsultarSeguimientoSemanalUseCase;
import com.renaser.os.mentoring.application.ports.in.ConsultarSemanaAdministrativaUseCase;
import com.renaser.os.mentoring.application.services.ArmadoDeQueSigue.QueSigueDelMes;
import com.renaser.os.points.api.CalculoCumplimientoPort;
import com.renaser.os.points.api.EstadoEvaluacion;
import com.renaser.os.points.api.EvaluacionCumplimiento;
import com.renaser.os.points.api.ObligacionEvidencia;
import com.renaser.os.points.api.VentanaEvaluacion;
import com.renaser.os.shared.domain.Clock;
import com.renaser.os.shared.domain.NotAuthorizedException;
import com.renaser.os.shared.domain.UserId;
import com.renaser.os.users.api.ParticipacionPrograma;
import com.renaser.os.users.api.ParticipacionProgramaFinder;
import com.renaser.os.users.api.UserRole;
import com.renaser.os.users.api.UserStatus;
import com.renaser.os.users.api.UserSummary;
import com.renaser.os.users.api.UserSummaryFinder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Seguimiento semanal de un alumno y evaluación mensual propia del mentor.
 *
 * <p>Las dos lecturas comparten la misma disciplina: la semana sale de las obligaciones
 * históricas —un snapshot por día, no una proyección del catálogo de hoy—, así que reprogramar
 * un hábito no reescribe la semana pasada; y la nota sale del motor único de {@code points},
 * que el frontend no recalcula.
 *
 * <p>Todo entra por APIs públicas: este módulo no conoce el agregado de asignaciones ni el de
 * evidencias.
 */
@Service
public class SeguimientoService implements ConsultarSeguimientoSemanalUseCase,
        ConsultarSemanaAdministrativaUseCase, ConsultarEvaluacionPropiaUseCase {

    private static final ZoneId ZONA_POR_DEFECTO = ZoneId.of("America/Lima");

    private final AcompanamientoFinder acompanamientoFinder;
    private final ArmadoDeLaSemana armadoDeLaSemana;
    private final ObligacionesHistoricasFinder obligacionesFinder;
    private final EntregasPorRegistroFinder entregasFinder;
    private final CalculoCumplimientoPort calculoCumplimiento;
    private final ParticipacionProgramaFinder participacionProgramaFinder;
    private final UserSummaryFinder userSummaryFinder;
    private final ArmadoDeQueSigue armadoDeQueSigue;
    private final Clock clock;

    SeguimientoService(AcompanamientoFinder acompanamientoFinder, ArmadoDeLaSemana armadoDeLaSemana,
                       ObligacionesHistoricasFinder obligacionesFinder, EntregasPorRegistroFinder entregasFinder,
                       CalculoCumplimientoPort calculoCumplimiento,
                       ParticipacionProgramaFinder participacionProgramaFinder,
                       UserSummaryFinder userSummaryFinder, ArmadoDeQueSigue armadoDeQueSigue, Clock clock) {
        this.acompanamientoFinder = acompanamientoFinder;
        this.armadoDeLaSemana = armadoDeLaSemana;
        this.obligacionesFinder = obligacionesFinder;
        this.entregasFinder = entregasFinder;
        this.calculoCumplimiento = calculoCumplimiento;
        this.participacionProgramaFinder = participacionProgramaFinder;
        this.userSummaryFinder = userSummaryFinder;
        this.armadoDeQueSigue = armadoDeQueSigue;
        this.clock = clock;
    }

    // ── Seguimiento semanal ─────────────────────────────────────────────────

    @Override
    @Transactional(readOnly = true)
    public SemanaDelAlumno semanaDe(ConsultaSemana consulta) {
        Instant ahora = clock.now();
        UserId alumnoId = UserId.of(consulta.alumnoId());

        if (!acompanamientoFinder.acompanaVigente(consulta.actorId(), consulta.grupoId(), ahora)) {
            throw new NotAuthorizedException("No acompanas ese grupo");
        }
        // El interceptor no mira a MENTOR (A-1): un mentor SUSPENDIDO con la asignacion abierta
        // llegaba hasta aca con su token todavia valido (E-258).
        requireCuentaActiva(consulta.actorId());
        // Y ademas que el alumno pedido sea de ESE grupo: sin esto, un mentor legitimo podria
        // pedir el detalle de cualquiera pasando el id de su propio grupo (V12).
        if (!acompanamientoFinder.aprendicesVigentes(consulta.grupoId(), ahora).contains(alumnoId)) {
            throw new NotAuthorizedException("Ese alumno no pertenece al grupo que acompanas");
        }

        GrupoBasico grupo = acompanamientoFinder.grupo(consulta.grupoId())
                .orElseThrow(() -> new NoSuchElementException("Grupo no encontrado"));

        ParticipacionPrograma delAlumno = participacionProgramaFinder.deParticipante(alumnoId)
                .orElseThrow(() -> new NoSuchElementException("Alumno no encontrado"));
        LocalDate lunes = lunesDe(consulta.inicioDeSemana(), delAlumno, ahora);
        return armadoDeLaSemana.armar(alumnoId, delAlumno, grupo.grupoId(), lunes, lunes.plusDays(6), ahora);
    }

    /**
     * Lectura administrativa de la misma semana. La autorizacion es OTRA —rol, no relacion— y por
     * eso vive en su propio metodo: el guard del mentor de {@link #semanaDe} no se toca ni se
     * parametriza, que es como se abren los agujeros que despues nadie encuentra (ARF-15).
     */
    @Override
    @Transactional(readOnly = true)
    public SemanaDelAlumno semanaDe(ConsultaSemanaAdministrativa consulta) {
        requireAdminActivo(consulta.actorId());
        UserId alumnoId = UserId.of(consulta.alumnoId());
        ParticipacionPrograma delAlumno = participacionProgramaFinder.deParticipante(alumnoId)
                .orElseThrow(() -> new NoSuchElementException("Alumno no encontrado"));
        // Sin grupo vigente igual tiene semana: el administrador mira a la persona. El grupo viaja
        // null y la pantalla lo dice, en vez de fingir que no hay datos.
        Instant ahora = clock.now();
        LocalDate lunes = lunesDe(consulta.inicioDeSemana(), delAlumno, ahora);
        return armadoDeLaSemana.armar(alumnoId, delAlumno, delAlumno.celulaId(), lunes, lunes.plusDays(6), ahora);
    }

    /**
     * Las fichas del mentor y de administración siguen mirando de lunes a domingo (R-2). La semana se ancla en la
     * zona DEL ALUMNO, no en la del servidor ni en la de quien mira: sus días son los que se están mirando.
     */
    private static LocalDate lunesDe(LocalDate inicioPedido, ParticipacionPrograma participacion, Instant ahora) {
        LocalDate dia = inicioPedido != null ? inicioPedido : ahora.atZone(participacion.zona()).toLocalDate();
        return dia.with(DayOfWeek.MONDAY);
    }

    /**
     * Rol administrativo, cuenta activa. Se resuelve con {@code users.api} y no importando el
     * guard interno de `users`: ese es suyo y no es API publica (ARF-15).
     */
    private void requireAdminActivo(UserId actorId) {
        UserSummary actor = requireCuentaActiva(actorId);
        if (actor.role() != UserRole.ADMIN && actor.role() != UserRole.ALCHEMIST) {
            throw new NotAuthorizedException("Solo ADMIN/ALCHEMIST consultan la semana de cualquier aprendiz");
        }
    }

    private UserSummary requireCuentaActiva(UserId actorId) {
        UserSummary actor = userSummaryFinder.findById(actorId)
                .orElseThrow(() -> new NoSuchElementException("Actor no encontrado: " + actorId));
        if (actor.status() != UserStatus.ACTIVE) {
            throw new NotAuthorizedException("La cuenta esta suspendida");
        }
        return actor;
    }

    // ── Evaluación mensual propia ───────────────────────────────────────────

    @Override
    @Transactional(readOnly = true)
    public EvaluacionPropia evaluacionDe(UserId actorId, YearMonth mes) {
        ZoneId zona = zonaDe(actorId);
        MesEvaluado delMes = evaluarMes(actorId, mes, zona);
        if (delMes.evaluacion() == null) {
            // El mes pedido todavia no empezo.
            return sinDatos(mes, zona);
        }
        EvaluacionCumplimiento evaluacion = delMes.evaluacion();
        // Spec 057 (FR-010): el mes anterior sale del mismo motor y solo cuenta si esta CALCULADA.
        YearMonth anterior = mes.minusMonths(1);
        BigDecimal porcentajeAnterior = porcentajeCalculado(evaluarMes(actorId, anterior, zona).evaluacion());
        Instant ahora = clock.now();
        QueSigueDelMes queSigue = armadoDeQueSigue.armar(actorId, evaluacion, porcentajeAnterior, anterior, ahora);

        return new EvaluacionPropia(mes.toString(), zona.getId(), evaluacion.porcentaje(),
                evaluacion.entregadas(), evaluacion.esperadas(), evaluacion.aprendicesEvaluados(),
                evaluacion.aprendicesExcluidos(), evaluacion.tardiasFueraDeVentana(),
                evaluacion.verificadas(), evaluacion.estado().name(), evaluacion.versionFormula(),
                ahora, tramosVisibles(delMes.tramos(), zona), porcentajeAnterior, queSigue.quienBaja(), queSigue.acciones());
    }

    private static BigDecimal porcentajeCalculado(EvaluacionCumplimiento evaluacion) {
        return evaluacion != null && evaluacion.estado() == EstadoEvaluacion.CALCULADA ? evaluacion.porcentaje() : null;
    }

    /** El resultado de un mes y los tramos en los que acompañó; {@code evaluacion} null si el mes todavia no empezo. */
    private record MesEvaluado(EvaluacionCumplimiento evaluacion, List<TramoDeAcompanamiento> tramos) {
    }

    private MesEvaluado evaluarMes(UserId actorId, YearMonth mes, ZoneId zona) {
        VentanasDelMes delMes = ventanasDelMes(actorId, mes, zona, deAUno());
        if (delMes == null) {
            return new MesEvaluado(null, List.of());
        }
        EvaluacionCumplimiento evaluacion = delMes.porAlumno().isEmpty()
                ? calculoCumplimiento.evaluar(List.of(), Map.of())
                : calcular(delMes.porAlumno(), zona);
        return new MesEvaluado(evaluacion, delMes.tramos());
    }

    /** Las ventanas de cada alumno en el mes y los tramos del mentor; {@code null} si el mes todavía no empezó. */
    private record VentanasDelMes(Map<UUID, List<VentanaEvaluacion>> porAlumno, List<TramoDeAcompanamiento> tramos) {
    }

    private VentanasDelMes ventanasDelMes(UserId actorId, YearMonth mes, ZoneId zona, HistorialDeMentores historial) {
        Instant inicioDelMes = mes.atDay(1).atStartOfDay(zona).toInstant();
        /*
         * El corte nunca va hacia adelante. Una obligacion "vencio" cuando termino su dia local;
         * las de hoy todavia estan corriendo y las de mañana ni existen. Sin este tope, evaluar
         * a mitad de mes contaba todo lo que falta como incumplido y le bajaba la nota al mentor
         * por dias que la persona todavia tiene por delante (plan.md §8.2: "excluir futuras").
         */
        Instant finDelMes = mes.plusMonths(1).atDay(1).atStartOfDay(zona).toInstant();
        Instant corte = clock.now().isBefore(finDelMes) ? clock.now() : finDelMes;

        if (!corte.isAfter(inicioDelMes)) {
            return null;
        }
        List<TramoDeAcompanamiento> tramos =
                historial.tramosDeMentor(actorId, inicioDelMes, corte);

        // Ventana por alumno = interseccion de las dos pertenencias: la del mentor al grupo y la
        // del alumno al grupo. Es lo que impide atribuirle obligaciones de alguien que entro
        // despues de que el se fue (plan.md §8.1).
        Map<UUID, List<VentanaEvaluacion>> ventanasPorAlumno = new LinkedHashMap<>();
        for (TramoDeAcompanamiento tramo : tramos) {
            Instant hasta = tramo.hasta() == null ? corte : tramo.hasta();
            for (TramoDeAprendiz deAlumno :
                    historial.tramosDeAprendices(tramo.grupoId(), tramo.desde(), hasta)) {
                ventanasPorAlumno.computeIfAbsent(deAlumno.aprendizId().value(), a -> new ArrayList<>())
                        .add(new VentanaEvaluacion(deAlumno.desde(),
                                deAlumno.hasta() == null ? hasta : deAlumno.hasta()));
            }
        }

        return new VentanasDelMes(ventanasPorAlumno, tramos);
    }

    /** Las lecturas de {@code community} de a una, como siempre: lo usa la evaluación propia del mentor. */
    private HistorialDeMentores deAUno() {
        return new HistorialDeMentores() {
            @Override
            public List<TramoDeAcompanamiento> tramosDeMentor(UserId mentorId, Instant desde, Instant hasta) {
                return acompanamientoFinder.tramosDeMentor(mentorId, desde, hasta);
            }

            @Override
            public List<TramoDeAprendiz> tramosDeAprendices(UUID grupoId, Instant desde, Instant hasta) {
                return acompanamientoFinder.tramosDeAprendices(grupoId, desde, hasta);
            }

            @Override
            public Optional<GrupoBasico> grupo(UUID grupoId) {
                return acompanamientoFinder.grupo(grupoId);
            }
        };
    }

    // ── Evaluación del mes de varios mentores (plan de escala, foco 3b) ─────

    /**
     * La nota del mes de VARIOS mentores con lecturas fijas: el padrón del líder pedía {@link #evaluacionDe} mentor por mentor
     * (≈ 20 consultas cada uno, A-2). Es la MISMA nota: las mismas ventanas por alumno ({@link #ventanasDelMes}), el mismo motor y las
     * mismas obligaciones, que salen de UNA lectura para todos los alumnos y se reparten a cada mentor con el mismo filtro que la
     * consulta de uno (sus alumnos, entre su primer y su último día). Lo que el líder no muestra no se calcula: ni el mes anterior ni
     * «Qué sigue»; la respuesta es la de antes de la spec 057 ({@link EvaluacionPropia} sin esos campos).
     *
     * <p>Un mentor cuya evaluación falla no aparece en el mapa: quien llama lo vuelve a pedir de a uno, que es lo que decide si su
     * fuente queda «no disponible» (RL-21), igual que antes.
     */
    @Transactional(readOnly = true)
    public Map<UserId, EvaluacionPropia> evaluacionesDelMes(Collection<UserId> mentores, YearMonth mes) {
        List<UserId> ids = new LinkedHashSet<>(mentores).stream().toList();
        HistorialDeMentores historial = acompanamientoFinder.historialDeMentores(ids);
        Map<UserId, EvaluacionPropia> resultado = new LinkedHashMap<>();
        List<PorCalcular> porCalcular = new ArrayList<>();
        for (UserId mentor : ids) {
            try {
                ZoneId zona = zonaDe(mentor, historial);
                VentanasDelMes delMes = ventanasDelMes(mentor, mes, zona, historial);
                if (delMes == null) {
                    resultado.put(mentor, sinDatos(mes, zona));
                } else {
                    porCalcular.add(new PorCalcular(mentor, zona, delMes));
                }
            } catch (RuntimeException e) {
                // Se vuelve a pedir de a uno (ver arriba).
            }
        }
        List<ObligacionHabito> obligaciones = obligacionesDeTodos(porCalcular);
        Map<UUID, EntregaDeEvidencia> entregas = obligaciones.isEmpty() ? Map.of()
                : entregasFinder.porRegistros(obligaciones.stream().map(ObligacionHabito::registroId).toList());
        for (PorCalcular uno : porCalcular) {
            try {
                EvaluacionCumplimiento evaluacion = uno.delMes().porAlumno().isEmpty()
                        ? calculoCumplimiento.evaluar(List.of(), Map.of())
                        : evaluar(uno.obligacionesDe(obligaciones), entregas, uno.delMes().porAlumno(), uno.zona());
                resultado.put(uno.mentor(), propia(mes, uno.zona(), evaluacion, uno.delMes().tramos()));
            } catch (RuntimeException e) {
                // Se vuelve a pedir de a uno (ver arriba).
            }
        }
        return resultado;
    }

    /**
     * Las obligaciones de los alumnos de todos los mentores en UNA consulta, del primer día de alguno al último de alguno. Un mentor
     * cuyo rango iría al revés queda afuera: la consulta de uno lo rechaza, y así su evaluación falla igual que antes.
     */
    private List<ObligacionHabito> obligacionesDeTodos(List<PorCalcular> porCalcular) {
        Set<UserId> alumnos = new LinkedHashSet<>();
        LocalDate desde = null;
        LocalDate hasta = null;
        for (PorCalcular uno : porCalcular) {
            if (uno.delMes().porAlumno().isEmpty() || uno.rangoAlReves()) {
                continue;
            }
            uno.delMes().porAlumno().keySet().forEach(alumno -> alumnos.add(UserId.of(alumno)));
            desde = desde == null || uno.desde().isBefore(desde) ? uno.desde() : desde;
            hasta = hasta == null || uno.hasta().isAfter(hasta) ? uno.hasta() : hasta;
        }
        return alumnos.isEmpty() ? List.of() : obligacionesFinder.porParticipantesEntre(alumnos, desde, hasta);
    }

    /** Un mentor del lote con sus ventanas del mes, y el rango de días que pediría la consulta de uno ({@link #calcular}). */
    private final class PorCalcular {

        private final UserId mentor;
        private final ZoneId zona;
        private final VentanasDelMes delMes;
        private final LocalDate desde;
        private final LocalDate hasta;

        PorCalcular(UserId mentor, ZoneId zona, VentanasDelMes delMes) {
            this.mentor = mentor;
            this.zona = zona;
            this.delMes = delMes;
            this.desde = delMes.porAlumno().isEmpty() ? null : primerDia(delMes.porAlumno(), zona);
            this.hasta = delMes.porAlumno().isEmpty() ? null : ultimoDia(delMes.porAlumno(), zona);
        }

        UserId mentor() {
            return mentor;
        }

        ZoneId zona() {
            return zona;
        }

        VentanasDelMes delMes() {
            return delMes;
        }

        LocalDate desde() {
            return desde;
        }

        LocalDate hasta() {
            return hasta;
        }

        boolean rangoAlReves() {
            return hasta.isBefore(desde);
        }

        /** Lo mismo que devuelve la consulta de uno: sus alumnos, entre su primer y su último día, en el mismo orden. */
        List<ObligacionHabito> obligacionesDe(List<ObligacionHabito> deTodos) {
            if (rangoAlReves()) {
                throw new IllegalArgumentException("El rango va al reves: " + desde + " → " + hasta);
            }
            Set<UUID> suyos = new HashSet<>(delMes.porAlumno().keySet());
            return deTodos.stream()
                    .filter(o -> suyos.contains(o.participanteId().value()))
                    .filter(o -> !o.fecha().isBefore(desde) && !o.fecha().isAfter(hasta))
                    .toList();
        }
    }

    private EvaluacionPropia propia(YearMonth mes, ZoneId zona, EvaluacionCumplimiento evaluacion, List<TramoDeAcompanamiento> tramos) {
        return new EvaluacionPropia(mes.toString(), zona.getId(), evaluacion.porcentaje(),
                evaluacion.entregadas(), evaluacion.esperadas(), evaluacion.aprendicesEvaluados(),
                evaluacion.aprendicesExcluidos(), evaluacion.tardiasFueraDeVentana(),
                evaluacion.verificadas(), evaluacion.estado().name(), evaluacion.versionFormula(),
                clock.now(), tramosVisibles(tramos, zona));
    }

    private EvaluacionPropia sinDatos(YearMonth mes, ZoneId zona) {
        EvaluacionCumplimiento vacia = calculoCumplimiento.evaluar(List.of(), Map.of());
        return new EvaluacionPropia(mes.toString(), zona.getId(), null, 0, 0, 0, 0, 0, 0,
                vacia.estado().name(), vacia.versionFormula(), clock.now(), List.of());
    }

    private EvaluacionCumplimiento calcular(Map<UUID, List<VentanaEvaluacion>> ventanasPorAlumno, ZoneId zona) {
        LocalDate desde = primerDia(ventanasPorAlumno, zona);
        LocalDate hasta = ultimoDia(ventanasPorAlumno, zona);

        List<ObligacionHabito> obligaciones = obligacionesFinder.porParticipantesEntre(
                ventanasPorAlumno.keySet().stream().map(UserId::of).toList(), desde, hasta);
        Map<UUID, EntregaDeEvidencia> entregas =
                entregasFinder.porRegistros(obligaciones.stream().map(ObligacionHabito::registroId).toList());

        return evaluar(obligaciones, entregas, ventanasPorAlumno, zona);
    }

    private EvaluacionCumplimiento evaluar(List<ObligacionHabito> obligaciones, Map<UUID, EntregaDeEvidencia> entregas,
                                           Map<UUID, List<VentanaEvaluacion>> ventanasPorAlumno, ZoneId zona) {
        return calculoCumplimiento.evaluar(obligaciones.stream()
                .filter(ObligacionHabito::exigible)
                .map(o -> aObligacionDeEvidencia(o, entregas.get(o.registroId()), zona))
                .toList(), ventanasPorAlumno);
    }

    private static LocalDate primerDia(Map<UUID, List<VentanaEvaluacion>> ventanasPorAlumno, ZoneId zona) {
        return ventanasPorAlumno.values().stream().flatMap(List::stream)
                .map(v -> v.desde().atZone(zona).toLocalDate()).min(Comparator.naturalOrder()).orElseThrow();
    }

    private LocalDate ultimoDia(Map<UUID, List<VentanaEvaluacion>> ventanasPorAlumno, ZoneId zona) {
        return ventanasPorAlumno.values().stream().flatMap(List::stream)
                .map(v -> (v.hasta() == null ? clock.now() : v.hasta()).atZone(zona).toLocalDate())
                .max(Comparator.naturalOrder()).orElseThrow();
    }

    /**
     * El vencimiento se toma al cierre del día local de la obligación. Es lo que decide a qué
     * tramo pertenece cuando el mentor cambió a mitad de mes.
     */
    private static ObligacionEvidencia aObligacionDeEvidencia(ObligacionHabito obligacion,
                                                               EntregaDeEvidencia entrega, ZoneId zona) {
        Instant venceEn = obligacion.fecha().plusDays(1).atStartOfDay(zona).toInstant().minusMillis(1);
        return new ObligacionEvidencia(obligacion.registroId(), obligacion.participanteId().value(), venceEn,
                entrega == null ? null : entrega.primeraEntregaEn(),
                entrega != null && entrega.verificada());
    }

    private List<TramoEvaluado> tramosVisibles(List<TramoDeAcompanamiento> tramos, ZoneId zona) {
        return tramos.stream()
                .map(t -> new TramoEvaluado(t.grupoNombre(), t.desde().atZone(zona).toLocalDate(),
                        t.hasta() == null ? null : t.hasta().atZone(zona).toLocalDate()))
                .toList();
    }

    /** Zona de la cohorte del grupo que acompaña; Lima como último recurso. */
    private ZoneId zonaDe(UserId actorId) {
        return zonaDe(actorId, deAUno());
    }

    private static ZoneId zonaDe(UserId actorId, HistorialDeMentores historial) {
        return historial.tramosDeMentor(actorId, Instant.EPOCH, null).stream()
                .findFirst()
                .flatMap(t -> historial.grupo(t.grupoId()))
                .map(g -> ZoneId.of(g.zonaHoraria()))
                .orElse(ZONA_POR_DEFECTO);
    }
}
