package com.renaser.os.habits.application.services;

import com.renaser.os.habits.application.ports.in.habito.ConsultarMisHabitosUseCase;
import com.renaser.os.habits.application.ports.in.habito.CrearHabitoPersonalUseCase;
import com.renaser.os.habits.application.ports.in.registro.GenerarTracksDelDiaUseCase;
import com.renaser.os.habits.application.ports.out.categoria.LoadCategoriaHabitoPort;
import com.renaser.os.habits.application.ports.out.habito.LoadHabitoPort;
import com.renaser.os.habits.application.ports.out.habito.SaveHabitoPort;
import com.renaser.os.habits.application.ports.out.horario.LoadHorarioHabitoPort;
import com.renaser.os.habits.application.ports.out.horario.SaveHorarioHabitoPort;
import com.renaser.os.habits.application.ports.out.participante.ConsultarProgresoParticipanteHabitsPort;
import com.renaser.os.habits.application.ports.out.preferencia.SavePreferenciaHorarioPort;
import com.renaser.os.habits.application.ports.out.registro.LoadRegistroHabitoPort;
import com.renaser.os.habits.domain.model.preferencia.HorarioSemanal;
import com.renaser.os.habits.domain.model.preferencia.PreferenciaHorario;
import com.renaser.os.habits.application.ports.out.participante.ConsultarProgresoParticipanteHabitsPort.ProgresoParticipanteHabits;
import com.renaser.os.habits.domain.model.habito.Habito;
import com.renaser.os.habits.domain.model.habito.HabitoId;
import com.renaser.os.habits.domain.model.habito.TipoDia;
import com.renaser.os.habits.domain.model.horario.HorarioHabito;
import com.renaser.os.habits.domain.model.horario.HorarioHabitoId;
import com.renaser.os.habits.domain.model.horario.HorariosDelHabito;
import com.renaser.os.shared.domain.Clock;
import com.renaser.os.shared.domain.IdGenerator;
import com.renaser.os.shared.domain.NotAuthorizedException;
import com.renaser.os.shared.domain.UserId;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Autoservicio: el participante ve el catalogo activo + sus propios habitos PERSONAL, y puede
 * crear nuevos habitos PERSONAL (§3, docs/historial/informes/habits-eleccion-y-personales.md). Reusa el
 * agregado {@link Habito} y su {@link SaveHabitoPort} — no hay un servicio admin duplicado para
 * esto: {@link com.renaser.os.habits.application.services.HabitoAdminService} sigue siendo solo
 * para el catalogo SISTEMA.
 */
@Service
public class MisHabitosService implements ConsultarMisHabitosUseCase, CrearHabitoPersonalUseCase {

    private final LoadHabitoPort loadPort;
    private final SaveHabitoPort savePort;
    private final SaveHorarioHabitoPort saveHorarioPort;
    private final LoadHorarioHabitoPort loadHorarioPort;
    private final ConsultarProgresoParticipanteHabitsPort progresoPort;
    private final SavePreferenciaHorarioPort savePreferenciaPort;
    /** D-200: para saber si un habito cuyo primer dia no llego ya corrio (retroceso de dia). */
    private final LoadRegistroHabitoPort loadRegistroPort;
    private final Clock clock;
    private final IdGenerator idGenerator;
    /** D-254, decision 2 del dueño: la racha de cada habito, tambien la del que hoy no tiene track. */
    private final RachasDeHabitos rachasDeHabitos;
    /** Spec 001 (D-264): el mismo filtro por rol que la generacion. */
    private final CatalogoAplicable catalogoAplicable;
    /** Spec 023: un habito propio solo puede quedar en una categoria que exista (la llave de la base lo exige; asi se dice con un motivo). */
    private final LoadCategoriaHabitoPort categoriasPort;
    /** Issue #76: el registro de HOY del habito que se acaba de crear, con la regla de siempre del armado del dia. */
    private final GenerarTracksDelDiaUseCase generarTracks;

    public MisHabitosService(LoadHabitoPort loadPort, SaveHabitoPort savePort,
                              SaveHorarioHabitoPort saveHorarioPort, LoadHorarioHabitoPort loadHorarioPort,
                              ConsultarProgresoParticipanteHabitsPort progresoPort,
                              SavePreferenciaHorarioPort savePreferenciaPort, LoadRegistroHabitoPort loadRegistroPort,
                              Clock clock, IdGenerator idGenerator, RachasDeHabitos rachasDeHabitos,
                              CatalogoAplicable catalogoAplicable, LoadCategoriaHabitoPort categoriasPort,
                              GenerarTracksDelDiaUseCase generarTracks) {
        this.categoriasPort = categoriasPort;
        this.generarTracks = generarTracks;
        this.loadPort = loadPort;
        this.savePort = savePort;
        this.saveHorarioPort = saveHorarioPort;
        this.loadHorarioPort = loadHorarioPort;
        this.progresoPort = progresoPort;
        this.savePreferenciaPort = savePreferenciaPort;
        this.loadRegistroPort = loadRegistroPort;
        this.clock = clock;
        this.idGenerator = idGenerator;
        this.rachasDeHabitos = rachasDeHabitos;
        this.catalogoAplicable = catalogoAplicable;
    }

    @Override
    public List<HabitoConDias> consultar(UserId actor) {
        return vistas(actor, requireProgreso(actor));
    }

    /**
     * La racha congelada de un habito que hoy no tiene track (decision 2 del dueño, 2026-10-05) sale de la MISMA
     * regla y la MISMA lectura que la del track ({@link RachasDeHabitos}): una consulta por pagina de fechas para
     * todos los habitos a la vez, nunca una por habito. "Hoy" es el del participante en SU zona (regla 02 §1), del
     * mismo progreso que ya se leyo para el candado.
     */
    @Override
    public List<HabitoConDias> consultarConRachas(UserId actor) {
        ProgresoParticipanteHabits progreso = requireProgreso(actor);
        List<HabitoConDias> vistas = vistas(actor, progreso);
        LocalDate hoyEnSuZona = clock.now().atZone(ZoneId.of(progreso.timezone())).toLocalDate();
        Map<HabitoId, Integer> rachas = rachasDeHabitos.de(actor,
                vistas.stream().map(v -> v.habito().id()).toList(), hoyEnSuZona, progreso.fechaInicio());
        return vistas.stream().map(v -> v.conRacha(rachas.get(v.habito().id()))).toList();
    }

    /**
     * El catalogo llega ya ordenado por {@code habitos.orden} desde el adaptador (V28); los
     * PERSONAL se concatenan detras. El orden de esta lista ES el orden en que el movil los pinta.
     */
    private List<HabitoConDias> vistas(UserId actor, ProgresoParticipanteHabits progreso) {
        LocalDate hoyEnSuZona = clock.now().atZone(ZoneId.of(progreso.timezone())).toLocalDate();
        List<Habito> habitos = new ArrayList<>(catalogoAplicable.globalesPara(actor, progreso, hoyEnSuZona));
        habitos.addAll(loadPort.personalesActivosDe(actor));

        // Una sola consulta para los N habitos, nunca una por habito (el puerto existe justo para
        // esto). Sin esto el planificador semanal no puede saber que hay habitos que solo aplican
        // los domingos.
        List<HorarioHabito> horarios = loadHorarioPort.porHabitos(habitos.stream().map(Habito::id).toList());

        Map<HabitoId, Set<DayOfWeek>> diasPorHabito = horarios.stream()
                .collect(Collectors.groupingBy(HorarioHabito::habitoId,
                        Collectors.flatMapping(h -> h.tipoDia().diasDeLaSemana().stream(),
                                Collectors.toCollection(() -> EnumSet.noneOf(DayOfWeek.class)))));

        // El habito existe para el aprendiz desde el `dia_inicio` MAS CHICO de sus horarios: si
        // tiene varios tramos, el primero es el que lo habilita (HorariosDelHabito.primerDia).
        // D-216: con el habito al lado, porque el primer dia de uno PERSONAL ya esta alcanzado.
        Map<HabitoId, HorariosDelHabito> horariosPorHabito = HorariosDelHabito.porHabito(habitos, horarios);

        int diaDelAprendiz = primerDiaPlanificable(progreso.diaPrograma());
        Map<HabitoId, Integer> yaGenerados = diasMasAltosYaGenerados(actor, diaDelAprendiz, horariosPorHabito);

        return habitos.stream()
                .map(h -> {
                    HorariosDelHabito delHabito = horariosPorHabito.getOrDefault(h.id(), SIN_HORARIOS);
                    return new HabitoConDias(h, diasPorHabito.getOrDefault(h.id(), TODOS_LOS_DIAS),
                            delHabito.primerDia().orElse(PRIMER_DIA),
                            delHabito.diasParaArrancar(diaDelAprendiz, yaGenerados.get(h.id())));
                })
                .toList();
    }

    /**
     * D-200: el candado es el mismo que decide la generacion. Un habito cuyo primer dia no llego
     * pero que YA CORRIO (se retrocedio a la persona por debajo de ese dia) no viaja bloqueado,
     * porque se sigue generando ({@code RegistroService}). "Ya corrio" se deriva del snapshot
     * {@code registros_habito.dia_programa}, en UNA consulta y solo para los habitos cuyo primer
     * dia todavia no llego: sin candidatos no se lee nada. Un habito PERSONAL nunca es candidato:
     * crearlo ya prueba que la persona llego a su primer dia (D-216, TZ-15).
     */
    private Map<HabitoId, Integer> diasMasAltosYaGenerados(UserId actor, int diaDelAprendiz,
                                                           Map<HabitoId, HorariosDelHabito> horariosPorHabito) {
        List<HabitoId> sinArrancar = horariosPorHabito.entrySet().stream()
                .filter(e -> e.getValue().diasParaArrancar(diaDelAprendiz, null) > 0)
                .map(Map.Entry::getKey)
                .toList();
        return sinArrancar.isEmpty() ? Map.of()
                : loadRegistroPort.diaProgramaMasAltoGeneradoPorHabito(actor, sinArrancar);
    }

    /**
     * El dia contra el que se mide todo en este servicio: el {@code diaPrograma} del aprendiz, o
     * el {@link #PRIMER_DIA} si todavia esta en el dia 0.
     *
     * <p><b>Por que el dia 0 cuenta como 1 (D-103).</b> "Hoy se organiza mañana" (D-91/D-98): el
     * Dia 1 nunca puede ser hoy ({@code ParticipacionPrograma.activarPrograma} solo acepta
     * [hoy+1, hoy+3]), asi que TODO aprendiz recien aprobado pasa su primera jornada en dia 0. Si
     * ese dia se mide contra 0, los 13 habitos del catalogo que arrancan el dia 1 viajan con
     * {@code diasParaDesbloqueo = 1} y {@code bloqueado = true} — con candado, sin hora editable y
     * sin interruptor —, que es justo lo contrario de lo que D-103 decidio: <i>"quien eligio
     * empezar mañana tiene que poder armar su plan hoy"</i>. {@code DesbloqueoHabitoService}
     * ({@code resolverDiaDesbloqueo}) ya aplica este mismo {@code Math.max(1, dia)} desde D-103;
     * aca faltaba, y por eso el plan se veia entero bajo llave el dia previo a empezar.
     *
     * <p>Solo cambia algo en el dia 0: para cualquier {@code dia >= 1} devuelve el mismo valor.
     */
    private static int primerDiaPlanificable(int diaPrograma) {
        return Math.max(PRIMER_DIA, diaPrograma);
    }

    /**
     * Un habito sin ningun horario no genera tracks, pero en el planificador semanal se muestra
     * disponible los 7 dias en vez de desaparecer: es el comportamiento que ya habia antes de
     * exponer los dias, y esconder un habito del plan por una fila de horario faltante seria un
     * fallo mas dificil de notar que verlo de mas.
     */
    private static final Set<DayOfWeek> TODOS_LOS_DIAS = EnumSet.allOf(DayOfWeek.class);

    /** Un habito sin horarios no tiene dia de desbloqueo propio: se considera disponible desde el 1. */
    private static final int PRIMER_DIA = 1;

    private static final HorariosDelHabito SIN_HORARIOS = HorariosDelHabito.de(List.of());

    /**
     * {@code ambito}/{@code participanteId} NO vienen del comando — {@link Habito#crearPersonal}
     * los fija siempre a PERSONAL/{@code command.actorId()} (blindaje de mass-assignment,
     * CLAUDE.MD §5.3.3, ver javadoc de {@link CrearHabitoPersonalUseCase}).
     *
     * <p><b>Atomicidad (docs/historial/informes/habits-personal-con-horario.md):</b> el {@link Habito} y
     * su {@link HorarioHabito} se guardan en el MISMO metodo {@code @Transactional} — no hace
     * falta {@code TransactionTemplate} ni una segunda anotacion, es el mismo patron que ya usa
     * {@code HorarioHabitoAdminService.crear} para habito+horario. Si {@code saveHorarioPort.save}
     * falla (ej. el invariante de {@link HorarioHabito#crear} rechaza {@code horaLimite} anterior
     * a {@code horaDisparo}, o un {@code diaPrograma} fuera de 1..90), Postgres deshace tambien el
     * {@code savePort.save(habito)} anterior: nunca queda un habito personal sin horario, que es
     * exactamente el bug que este cambio cierra.
     *
     * <p><b>Aparece hoy, no manana (issue #76).</b> Los registros del dia se arman una sola vez, cuando el dia
     * empieza; un habito creado a media manana no tenia el suyo hasta el dia siguiente y no se veia en Training. Al
     * final se pide su registro de hoy a {@link GenerarTracksDelDiaUseCase#generarElDeHoyDe}, que aplica la MISMA regla
     * del armado del dia (el programa ya empezo, hoy es uno de sus dias, no esta pausado) y es idempotente. En el
     * Dia 0 no crea nada: el habito arranca el dia 1.
     *
     * <p><b>{@code diaInicio}/{@code tipoDia} elegidos</b> (ver informe para la traza completa
     * contra {@code aplicaEnDia}): {@code diaInicio = primerDiaPlanificable(diaPrograma)} (aplica
     * desde HOY, el dia de programa del participante en el momento de la creacion, nunca en el
     * pasado), {@code diaFin = null} (abierto, no vence), {@code tipoDia = TipoDia.TODOS} (aplica
     * cualquier dia de la semana — un habito personal no tiene el concepto de "solo domingo" ni
     * "solo dia de disciplina" que si tiene el catalogo).
     *
     * <p><b>Dia 0 (E-137).</b> Antes esto pasaba {@code progreso.diaPrograma()} tal cual, y para
     * un aprendiz recien aprobado —que forzosamente esta en dia 0, porque el Dia 1 nunca puede ser
     * hoy— {@link HorarioHabito#crear} lo rechazaba con {@code "diaInicio fuera de rango 1..90:
     * 0"}: el alta entera se caia con un 400 que hablaba de un campo que el cliente jamas mando.
     * El propio informe {@code docs/historial/informes/habits-personal-con-horario.md} lo dejo anotado como
     * hueco abierto ("¿bloquear antes con un mensaje claro? ¿usar diaInicio = 1?") por ser una
     * decision de negocio sin confirmar; <b>D-103 la confirmo</b> para la operacion hermana
     * ({@code DesbloqueoHabitoService.resolverDiaDesbloqueo}, mismo {@code Math.max(1, dia)}), asi
     * que aca se aplica la misma: lo que se crea en dia 0 arranca el dia 1.
     */
    @Override
    @Transactional
    public Habito crear(CrearHabitoPersonalCommand command) {
        ProgresoParticipanteHabits progreso = requireProgreso(command.actorId());
        if (categoriasPort.byClave(command.categoriaClave()).isEmpty()) {
            throw new IllegalArgumentException("Esa categoría no existe.");
        }
        HabitoId id = HabitoId.of(idGenerator.newId());
        Habito habito = Habito.crearPersonal(id, command.actorId(), command.titulo(), command.tipo(),
                command.categoriaClave(), command.plantilla(), command.etiquetaMeta(), command.iconoClave(),
                clock.now());
        Habito guardado = savePort.save(habito);

        HorarioHabitoId horarioId = HorarioHabitoId.of(idGenerator.newId());
        HorarioHabito horario = HorarioHabito.crear(horarioId, id, primerDiaPlanificable(progreso.diaPrograma()),
                null, TipoDia.TODOS, command.horaDisparo(), command.horaLimite(), clock.now());
        saveHorarioPort.save(horario);
        apagarLosDiasNoElegidos(command.actorId(), id, command.diasActivos());
        // Issue #76: el dia de hoy ya estaba armado cuando la persona lo creo, y el barrido no vuelve a pasar hasta
        // manana. Va DESPUES de apagar los dias no elegidos, porque el armado los respeta, y en esta misma transaccion.
        generarTracks.generarElDeHoyDe(command.actorId(), List.of(id));

        return guardado;
    }

    /**
     * "Este habito lo hago lunes, miercoles y viernes" — desde el alta y no en dos pasos.
     *
     * <p><b>Por que apagando y no con un `tipoDia` nuevo.</b> {@code TipoDia} tiene cuatro valores
     * (TODOS, DISCIPLINA, DOMINGO, INTOXICACION) y NO es un conjunto libre de dias: no existe un
     * valor que diga "lunes, miercoles y viernes", y agregarlo obligaria a inventar uno por cada
     * combinacion. El mecanismo que si lo expresa ya existe desde V40 —{@code
     * horario_semanal_habito.activo}, el mismo que usa "apagar un dia de la semana"— y el barrido
     * diario ya lo respeta ({@code RegistroService} filtra por {@code habitosApagadosEnDiaSemana}).
     * Asi que el horario del catalogo sigue siendo TODOS y lo que se guarda es que esos dias estan
     * apagados para ESTE participante.
     *
     * <p>Se escribe por el puerto y no llamando a {@code PreferenciaHorarioService.apagar} para no
     * cruzar dos servicios de aplicacion: la guarda que aquel aplica —el habito tiene que ser
     * desactivable— aca es siempre cierta, porque un habito PERSONAL nace {@code desactivable} por
     * definicion ({@code Habito.crearPersonal}).
     */
    private void apagarLosDiasNoElegidos(UserId actorId, HabitoId habitoId, Set<DayOfWeek> diasActivos) {
        Instant ahora = clock.now();
        for (DayOfWeek dia : DayOfWeek.values()) {
            if (diasActivos.contains(dia)) {
                continue;
            }
            // Sin horas: apagar un dia no fija horario propio, se sigue heredando del general.
            var sinHorario = PreferenciaHorario.crear(actorId, habitoId, null, null, ahora);
            savePreferenciaPort.saveParaDiaSemana(actorId, habitoId, new HorarioSemanal(dia, sinHorario, false));
        }
    }

    private ProgresoParticipanteHabits requireProgreso(UserId participanteId) {
        var progreso = progresoPort.deParticipante(participanteId)
                .orElseThrow(() -> new NoSuchElementException("Participante no encontrado: " + participanteId));
        if (progreso.suspendido()) {
            throw new NotAuthorizedException("Cuenta suspendida");
        }
        return progreso;
    }
}
