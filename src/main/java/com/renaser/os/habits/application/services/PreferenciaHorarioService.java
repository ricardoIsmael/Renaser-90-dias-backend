package com.renaser.os.habits.application.services;

import com.renaser.os.habits.domain.model.horario.VentanaDelDia;
import com.renaser.os.habits.application.ports.in.preferencia.CambiarEstadoHabitoEnFechaUseCase;
import com.renaser.os.habits.application.ports.in.preferencia.EditarHorarioSemanalUseCase;
import com.renaser.os.habits.application.ports.in.preferencia.EditarPreferenciaHorarioUseCase;
import com.renaser.os.habits.application.ports.out.habito.LoadHabitoPort;
import com.renaser.os.habits.application.ports.out.horario.LoadHorarioHabitoPort;
import com.renaser.os.habits.application.ports.out.participante.ConsultarProgresoParticipanteHabitsPort.ProgresoParticipanteHabits;
import com.renaser.os.habits.application.ports.out.participante.ConsultarProgresoParticipanteHabitsPort;
import com.renaser.os.habits.application.ports.out.preferencia.HistorialCambioHorarioPort;
import com.renaser.os.habits.application.ports.out.preferencia.LoadCambioHorarioPendientePort;
import com.renaser.os.habits.application.ports.out.preferencia.LoadPreferenciaHorarioPort;
import com.renaser.os.habits.application.ports.out.preferencia.SaveCambioHorarioPendientePort;
import com.renaser.os.habits.application.ports.out.preferencia.SavePreferenciaHorarioPort;
import com.renaser.os.habits.application.ports.out.registro.LoadRegistroHabitoPort;
import com.renaser.os.habits.domain.model.habito.Habito;
import com.renaser.os.habits.domain.model.habito.HabitoId;
import com.renaser.os.habits.domain.model.horario.HorarioHabito;
import com.renaser.os.habits.domain.model.horario.HorariosDelHabito;
import com.renaser.os.habits.domain.model.preferencia.AjusteDeAlarma;
import com.renaser.os.habits.domain.model.preferencia.AntelacionDelRecordatorio;
import com.renaser.os.habits.domain.model.preferencia.AntelacionesDelRecordatorio;
import com.renaser.os.habits.domain.model.preferencia.CambioHorarioPendiente;
import com.renaser.os.habits.domain.model.preferencia.CombinacionDeAlarma;
import com.renaser.os.habits.domain.model.preferencia.CuotaEdicionHorario;
import com.renaser.os.habits.domain.model.preferencia.HorarioPorFecha;
import com.renaser.os.habits.domain.model.preferencia.HorarioSemanal;
import com.renaser.os.habits.domain.model.preferencia.PreferenciaHorario;
import com.renaser.os.habits.domain.model.preferencia.RecordatorioDelDia;
import com.renaser.os.habits.domain.model.preferencia.SemanaDelHabito;
import com.renaser.os.habits.domain.model.registro.RegistroHabito;
import com.renaser.os.shared.domain.Clock;
import com.renaser.os.shared.domain.NotAuthorizedException;
import com.renaser.os.shared.domain.UserId;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Hueco #12 — edicion de horario personal (`preferencias_horario`/`cambios_horario_pendientes`).
 * Traduccion SIMPLIFICADA de {@code updateHabitPreference} (repo viejo, service.ts:2021) — ver
 * javadoc de {@link EditarPreferenciaHorarioUseCase} para lo que quedo afuera.
 */
@Service
public class PreferenciaHorarioService implements EditarPreferenciaHorarioUseCase, CambiarEstadoHabitoEnFechaUseCase,
        EditarHorarioSemanalUseCase {

    /** limits.ts — semana 1 de acomodo, sin cupo. */
    public static final int FREE_SCHEDULE_EDITS_UNTIL_DAY = CuotaEdicionHorario.DIAS_DE_ACOMODO_LIBRE;
    /** limits.ts — habitos DISTINTOS reacomodables por semana de programa, pasada la semana libre. */
    public static final int WEEKLY_SCHEDULE_EDIT_LIMIT = CuotaEdicionHorario.HABITOS_POR_SEMANA;

    private final ConsultarProgresoParticipanteHabitsPort progresoPort;
    private final LoadHabitoPort loadHabitoPort;
    private final LoadHorarioHabitoPort loadHorarioPort;
    private final LoadPreferenciaHorarioPort loadPreferenciaPort;
    private final SavePreferenciaHorarioPort savePreferenciaPort;
    private final SaveCambioHorarioPendientePort saveCambioPendientePort;
    /** D-91: hace falta para que la cuota vea los cambios ya PROGRAMADOS, no solo los ya aplicados. */
    private final LoadCambioHorarioPendientePort loadCambioPendientePort;
    private final HistorialCambioHorarioPort historialPort;
    private final LoadRegistroHabitoPort loadRegistroPort;
    private final Clock clock;

    public PreferenciaHorarioService(ConsultarProgresoParticipanteHabitsPort progresoPort,
                                      LoadHabitoPort loadHabitoPort, LoadHorarioHabitoPort loadHorarioPort,
                                      LoadPreferenciaHorarioPort loadPreferenciaPort,
                                      SavePreferenciaHorarioPort savePreferenciaPort,
                                      SaveCambioHorarioPendientePort saveCambioPendientePort,
                                      LoadCambioHorarioPendientePort loadCambioPendientePort,
                                      HistorialCambioHorarioPort historialPort,
                                      LoadRegistroHabitoPort loadRegistroPort, Clock clock) {
        this.progresoPort = progresoPort;
        this.loadHabitoPort = loadHabitoPort;
        this.loadHorarioPort = loadHorarioPort;
        this.loadPreferenciaPort = loadPreferenciaPort;
        this.savePreferenciaPort = savePreferenciaPort;
        this.saveCambioPendientePort = saveCambioPendientePort;
        this.loadCambioPendientePort = loadCambioPendientePort;
        this.historialPort = historialPort;
        this.loadRegistroPort = loadRegistroPort;
        this.clock = clock;
    }

    @Override
    @Transactional
    public ResultadoEdicionPreferencia editar(EditarPreferenciaHorarioCommand command) {
        return editar(command, clock.now());
    }

    @Override
    @Transactional
    public ResultadoEdicionPreferencia editar(EditarPreferenciaHorarioCommand command, Instant ahora) {
        ProgresoParticipanteHabits progreso = requireProgreso(command.actorId());
        Habito habito = requireHabito(command.habitoId());
        VentanaDelDia.requireHoraDisparoDentroDelDia(command.horaDisparo());
        // PLN-09: un dato invalido es un 400 con el rango, antes de leer cuotas o escribir nada.
        AntelacionDelRecordatorio.requireDentroDelRango(command.minutosRecordatorio());
        // D-217: con el conjunto, cada antelacion vale lo mismo que el numero suelto (400 si no).
        if (command.antelacionesRecordatorio() != null) {
            AntelacionesDelRecordatorio.normalizar(command.antelacionesRecordatorio());
        }
        requirePropio(command.actorId(), habito);
        if (!habito.activo()) throw new IllegalArgumentException("El hábito no está activo");

        ZoneId zona = ZoneId.of(progreso.timezone());

        ContextoCuota contexto = resolverContextoCuota(command, habito, diaDelProgramaEn(progreso, ahora), zona, ahora);
        HorarioGuardado guardado = aplicarEdicion(command, contexto, ahora);

        return construirResultado(command, contexto, guardado);
    }

    /**
     * Resuelve si el pedido entra en la ventana libre, si hay cupo semanal, y si se difiere a
     * manana. Separado de {@link #editar} para que el caso de uso quede como una lectura de
     * arriba a abajo (§5.4.8: metodo publico corto, cada paso con nombre) en vez de una sola
     * funcion con toda la logica de cuota entremezclada.
     */
    private ContextoCuota resolverContextoCuota(EditarPreferenciaHorarioCommand command, Habito habito,
                                                 int diaPrograma, ZoneId zona, Instant ahora) {
        LocalDate hoy = ahora.atZone(zona).toLocalDate();
        // D-91: el dia en curso NO se toca, sin excepciones. Solo se aceptan fechas futuras;
        // la cuota se mide contra la semana de programa de la FECHA EFECTIVA, no la de hoy: pedir un
        // cambio el ultimo dia de una semana consume el cupo de la semana siguiente, que es cuando
        // el cambio va a existir de verdad.
        LocalDate fechaEfectiva = command.fecha() == null ? hoy.plusDays(1) : command.fecha();
        HorarioPorFecha.requirePlanificable(fechaEfectiva, hoy);
        int diaEfectivo = Math.toIntExact(diaPrograma + ChronoUnit.DAYS.between(hoy, fechaEfectiva));

        boolean semanaLibreGlobal = CuotaEdicionHorario.esSemanaDeAcomodoLibre(diaEfectivo);
        int libreHasta = Math.max(FREE_SCHEDULE_EDITS_UNTIL_DAY,
                habito.diaLimiteEdicionLibre() != null ? habito.diaLimiteEdicionLibre() : FREE_SCHEDULE_EDITS_UNTIL_DAY);
        boolean habitoLibre = diaEfectivo <= libreHasta;
        VentanaVigenteHoy vigente = command.fecha() == null ? resolverVentanaVigenteHoy(command, zona, ahora)
                : new VentanaVigenteHoy(null, null, false);

        List<HabitoId> tocados = List.of();
        if (!semanaLibreGlobal) {
            LocalDate inicioSemana = CuotaEdicionHorario.inicioSemanaPrograma(fechaEfectiva, diaEfectivo);
            tocados = habitosConCupoComprometido(command.actorId(), inicioSemana);
            requireCupoDisponible(command.habitoId(), habitoLibre, tocados);
        }
        return new ContextoCuota(semanaLibreGlobal, habitoLibre, vigente, fechaEfectiva, tocados);
    }

    /**
     * Los habitos que ya se llevaron un cupo de esa semana: los que YA cambiaron de verdad
     * ({@code historial_cambios_horario}) mas los que tienen un cambio programado que va a regir
     * dentro de la misma semana.
     *
     * <p>La segunda mitad es nueva y es lo que impide que D-91 rompa la cuota. Antes solo se
     * diferian los cambios sobre habitos cuya ventana ya habia arrancado, asi que la via diferida
     * era estrecha y podia no cobrarse en el pedido; ahora se difiere TODO, y sin contar los
     * pendientes bastaba con pedir los 18 habitos la misma noche para que el limite de
     * {@value #WEEKLY_SCHEDULE_EDIT_LIMIT} no significara nada al dia siguiente.
     */
    private List<HabitoId> habitosConCupoComprometido(UserId actorId, LocalDate inicioSemana) {
        LocalDate finSemana = inicioSemana.plusDays(6);
        Set<HabitoId> comprometidos = new LinkedHashSet<>(
                historialPort.distintosHabitosCambiadosDesde(actorId, inicioSemana));
        loadCambioPendientePort.deParticipante(actorId).stream()
                .filter(pendiente -> !pendiente.fechaEfectiva().isBefore(inicioSemana)
                        && !pendiente.fechaEfectiva().isAfter(finSemana))
                .map(CambioHorarioPendiente::habitoId)
                .forEach(comprometidos::add);
        comprometidos.addAll(loadPreferenciaPort.habitosConHorarioEntre(actorId, inicioSemana, finSemana));
        return List.copyOf(comprometidos);
    }

    private static void requireCupoDisponible(HabitoId habitoId, boolean habitoLibre, List<HabitoId> tocados) {
        if (!habitoLibre && tocados.size() >= WEEKLY_SCHEDULE_EDIT_LIMIT && !tocados.contains(habitoId)) {
            throw new IllegalStateException("Esta semana ya reacomodaste " + WEEKLY_SCHEDULE_EDIT_LIMIT
                    + " hábitos. Puedes seguir ajustando esos, y el resto la semana que viene.");
        }
    }

    /**
     * Con fecha guarda una excepcion puntual. Sin fecha conserva el cambio general diferido legado.
     *
     * <p>Devuelve las horas TAL COMO QUEDARON GUARDADAS (PLN-08 del e2e, 2026-09-27): el dominio
     * acomoda el cierre a las 23:50 cuando queda antes del arranque o pasa de esa hora (D-122), y la
     * respuesta devolvia el cierre pedido. Con 10:00 a 09:00 decia 09:00 y la base tenia 23:50.
     */
    private HorarioGuardado aplicarEdicion(EditarPreferenciaHorarioCommand command, ContextoCuota contexto,
                                           Instant ahora) {
        if (command.fecha() != null) {
            var preferencia = PreferenciaHorario.crear(command.actorId(), command.habitoId(),
                    command.horaDisparo(), command.horaLimite(), ahora);
            aplicarRecordatorio(preferencia, command, ahora);
            var horario = new HorarioPorFecha(command.fecha(), preferencia);
            savePreferenciaPort.saveParaFecha(horario);
            return new HorarioGuardado(preferencia.horaDisparo(), preferencia.horaLimite());
        }
        asegurarPreferenciaYRecordatorio(command, contexto.ventanaVigente(), ahora);
        CambioHorarioPendiente pendiente = CambioHorarioPendiente.programar(command.actorId(), command.habitoId(),
                command.horaDisparo(), command.horaLimite(), command.recordatorioActivo(),
                command.minutosEfectivos(), contexto.fechaEfectivaDiferido(), ahora);
        saveCambioPendientePort.save(pendiente);
        return new HorarioGuardado(pendiente.horaDisparo(), pendiente.horaLimite());
    }

    /** Las horas que quedaron guardadas, ya acomodadas por el dominio (D-122): las que se responden. */
    private record HorarioGuardado(LocalTime horaDisparo, LocalTime horaLimite) {
    }

    /**
     * E-54: `cambios_horario_pendientes` tiene FK compuesta a `preferencias_horario`, y la rama
     * diferida no creaba la fila padre — el primer cambio diferido de un habito nunca editado
     * violaba la FK. Se crea con lo que YA rige hoy, nunca con las HORAS pedidas: un cambio diferido
     * no puede tocar el dia en curso ("no se improvisa el dia"). Esas horas las escribe la promocion
     * nocturna ({@code PromocionCambioHorarioService}), el dia que corresponde.
     *
     * E-159: el RECORDATORIO si se aplica hoy, y por eso este metodo tambien lo escribe. D-91
     * protege la ventana del dia en curso —a que hora te toca—, no cuantos minutos antes queres que
     * te avisen: el aviso cuelga de la hora que este rigiendo, sea la vieja o la nueva. Diferirlo
     * ademas se leia mal: {@code construirVista} saca el recordatorio solo de la preferencia y
     * {@code CambioProgramado} no lo lleva, asi que entre el PATCH y la promocion la app releia
     * `reminderEnabled=true` con `reminderMinutesBefore=null`. En un telefono sin el conjunto local
     * de avisos (reinstalacion, segundo dispositivo) eso degradaba "avisame 15 minutos antes" a "a
     * la hora exacta", en silencio. La promocion vuelve a escribir estos mismos valores: idempotente.
     *
     * Las horas siguen intactas en los dos caminos — al que ya tenia preferencia se le carga el
     * objeto existente y solo se le toca el recordatorio.
     */
    private void asegurarPreferenciaYRecordatorio(EditarPreferenciaHorarioCommand command, VentanaVigenteHoy vigente,
                                                    Instant ahora) {
        PreferenciaHorario preferencia = loadPreferenciaPort
                .porParticipanteYHabito(command.actorId(), command.habitoId())
                .orElseGet(() -> PreferenciaHorario.crear(command.actorId(), command.habitoId(),
                        vigente.horaDisparo(), vigente.horaLimite(), ahora));
        aplicarRecordatorio(preferencia, command, ahora);
        savePreferenciaPort.save(preferencia);
    }

    /**
     * D-217: con el conjunto de antelaciones se guarda entero (y los minutos son su más temprana); sin
     * él —el APK de producción, el acompañante— se guarda el número suelto, y el dominio decide si el
     * conjunto que ya estaba sigue valiendo ({@code AntelacionesDelRecordatorio.trasMinutosSueltos}).
     *
     * <p>El cambio diferido ({@code cambios_horario_pendientes}) guarda solo los minutos, a propósito: el
     * recordatorio se aplica HOY (E-159) y la promoción vuelve a escribir esos mismos minutos, que son la
     * más temprana del conjunto, así que el conjunto se conserva sin una columna más.
     */
    private static void aplicarRecordatorio(PreferenciaHorario preferencia, EditarPreferenciaHorarioCommand command,
                                            Instant ahora) {
        if (command.antelacionesRecordatorio() != null) {
            preferencia.actualizarRecordatorioConAntelaciones(command.recordatorioActivo(),
                    command.antelacionesRecordatorio(), ahora);
        } else {
            preferencia.actualizarRecordatorio(command.recordatorioActivo(), command.minutosRecordatorio(), ahora);
        }
    }

    /**
     * Lo que rige HOY para este habito: horas vigentes (preferencia propia si la tiene, si no el
     * default del catalogo) y si esa ventana ya arranco — "no se improvisa el dia": con la hora
     * de disparo vigente ya pasada, el cambio se programa para manana en vez de aplicarse.
     * Sin registro de hoy no hay ventana que respetar, asi que nunca se difiere.
     */
    private VentanaVigenteHoy resolverVentanaVigenteHoy(EditarPreferenciaHorarioCommand command, ZoneId zona,
                                                         Instant ahora) {
        LocalDate hoy = ahora.atZone(zona).toLocalDate();
        Optional<PreferenciaHorario> preferencia = loadPreferenciaPort.porParticipanteYHabito(command.actorId(),
                command.habitoId());
        Optional<RegistroHabito> registroDeHoy = loadRegistroPort.porParticipanteHabitoYFecha(command.actorId(),
                command.habitoId(), hoy);
        HorarioHabito catalogo = registroDeHoy.map(r -> horarioDeCatalogoVigente(command.habitoId(), r)).orElse(null);

        LocalTime horaDisparo = primeraNoNula(preferencia.map(PreferenciaHorario::horaDisparo).orElse(null),
                catalogo != null ? catalogo.horaDisparo() : null);
        LocalTime horaLimite = primeraNoNula(preferencia.map(PreferenciaHorario::horaLimite).orElse(null),
                catalogo != null ? catalogo.horaLimite() : null);
        return new VentanaVigenteHoy(horaDisparo, VentanaDelDia.limiteQueSigueAlDisparo(horaDisparo, horaLimite),
                preferencia.isPresent());
    }

    /** D-200: si el registro de hoy se genero por debajo del inicio de su horario, rige ese horario. */
    private HorarioHabito horarioDeCatalogoVigente(HabitoId habitoId, RegistroHabito registroDeHoy) {
        HorariosDelHabito horarios = HorariosDelHabito.de(loadHorarioPort.porHabito(habitoId));
        int dia = horarios.diaEfectivoDeUnRegistro(registroDeHoy.diaPrograma(), registroDeHoy.tipoDia());
        return horarios.vigentesEn(dia, registroDeHoy.tipoDia()).stream().findFirst().orElse(null);
    }

    private static LocalTime primeraNoNula(LocalTime dePreferencia, LocalTime deCatalogo) {
        return dePreferencia != null ? dePreferencia : deCatalogo;
    }

    /**
     * Cuota informativa — simplificacion documentada: a diferencia del repo viejo, no excluye
     * de {@code cambiosUsados} a OTROS habitos que hoy tengan su propia ventana extendida
     * (`readExtendedFreeWindows`) — solo se resuelve la ventana extendida DEL habito que se
     * esta editando ({@code habitoLibre}). Un cambio DIFERIDO tampoco suma aca: recien cobra
     * cupo el dia que pasa a regir (ver {@code PromocionCambioHorarioService}).
     * Ver docs/MODULO_HABITS.md.
     *
     * <p>Las horas son las GUARDADAS, no las pedidas (PLN-08): {@code guardado}.
     */
    private static ResultadoEdicionPreferencia construirResultado(EditarPreferenciaHorarioCommand command,
                                                                    ContextoCuota contexto, HorarioGuardado guardado) {
        // D-91: el habito que se acaba de editar SIEMPRE cuenta. Antes se lo excluia cuando el
        // cambio era diferido, porque entonces "diferido" queria decir "todavia no cobra"; ahora
        // todo cambio deja un pendiente que va a regir manana, y `habitosConCupoComprometido` ya
        // cuenta esos pendientes — devolver un contador que ignore el propio pedido le mentiria
        // a la pantalla que muestra "te quedan N".
        int usados;
        if (contexto.semanaLibreGlobal() || contexto.habitoLibre()) {
            // Sin cupo que cobrar: informar "1 de 3" en la semana de acomodo seria mentirle a la
            // pantalla, que muestra ese contador tal cual.
            usados = contexto.tocados().size();
        } else {
            Set<HabitoId> conjunto = new LinkedHashSet<>(contexto.tocados());
            conjunto.add(command.habitoId());
            usados = conjunto.size();
        }
        CuotaEdicionHorario cuota = CuotaEdicionHorario.de(usados, contexto.semanaLibreGlobal());
        return new ResultadoEdicionPreferencia(command.habitoId(), guardado.horaDisparo(), guardado.horaLimite(),
                true, contexto.fechaEfectivaDiferido(), cuota.usados(), cuota.restantes(),
                cuota.limite(), cuota.periodo());
    }

    /**
     * Agrupa lo que {@link #resolverContextoCuota} resuelve para no repartir 7 parametros
     * sueltos entre {@link #aplicarEdicion} y {@link #construirResultado} (§5.4.8, techo de 4
     * parametros por metodo). {@code diaPrograma} no viaja aca: solo lo usa el propio calculo
     * de cuota, ningun consumidor de este record lo necesita.
     */
    private record ContextoCuota(boolean semanaLibreGlobal, boolean habitoLibre, VentanaVigenteHoy ventanaVigente,
                                  LocalDate fechaEfectivaDiferido, List<HabitoId> tocados) {
    }

    /**
     * {@code conPreferenciaPropia}: si ya existe fila en `preferencias_horario` (la padre de la FK).
     *
     * <p>D-91 le saco {@code yaArranco}: servia para decidir si el cambio se aplicaba hoy o se
     * difería, y esa decision ya no existe — se difiere siempre.
     */
    private record VentanaVigenteHoy(LocalTime horaDisparo, LocalTime horaLimite, boolean conPreferenciaPropia) {
    }

    /**
     * El interruptor de un dia (V38). No pasa por la cuota de `CuotaEdicionHorario` a proposito:
     * apagar no es acomodar el horario, es el hermano de la pausa de `habit-unlocks`, que nunca
     * cobro cupo. Ver el javadoc del caso de uso.
     */
    @Override
    @Transactional
    public void cambiarEstadoEnFecha(UserId actorId, HabitoId habitoId, LocalDate fecha, boolean activo) {
        cambiarEstadoEnFecha(actorId, habitoId, fecha, activo, clock.now());
    }

    @Override
    @Transactional
    public void cambiarEstadoEnFecha(UserId actorId, HabitoId habitoId, LocalDate fecha, boolean activo, Instant ahora) {
        Habito habito = requireHabito(habitoId);
        ProgresoParticipanteHabits progreso = requireProgreso(actorId);
        requirePropio(actorId, habito);
        LocalDate hoy = ahora.atZone(ZoneId.of(progreso.timezone())).toLocalDate();
        HorarioPorFecha.requireApagable(fecha, hoy);

        if (activo) {
            // Volver a lo normal es BORRAR la excepcion, no escribir una fila que diga "si". Una
            // fila `activo = true` sin hora ni siquiera pasa el CHECK de V38, y con hora congelaria
            // ese dia si despues cambia el horario general.
            savePreferenciaPort.borrarParaFecha(actorId, habitoId, fecha);
            return;
        }
        if (!habito.desactivable()) {
            // Misma regla y mismo motivo que `DesbloqueoHabito.pausar`: la invariante cruza dos
            // tablas, asi que no puede vivir en un CHECK. Si los obligatorios se pudieran apagar un
            // dia, "obligatorio" no querria decir nada.
            throw new IllegalStateException("Este hábito es obligatorio y no se puede apagar");
        }
        // Sin hora: apagar un dia NO toca el horario, que se sigue heredando de lo general. Es lo
        // que permite volver a encenderlo y que quede como estaba.
        var preferencia = PreferenciaHorario.crear(actorId, habitoId, null, null, ahora);
        savePreferenciaPort.saveParaFecha(new HorarioPorFecha(fecha, preferencia, false));
    }

    /**
     * La hora de UN dia de la semana (V39). No pasa por la cuota — ver el javadoc del caso de uso:
     * la cuota se mide contra una fecha efectiva y un patron semanal no tiene una.
     */
    @Override
    @Transactional
    public void fijar(UserId actorId, HabitoId habitoId, DayOfWeek diaSemana, LocalTime horaDisparo,
                      LocalTime horaLimite) {
        fijar(actorId, habitoId, diaSemana, horaDisparo, horaLimite, clock.now());
    }

    @Override
    @Transactional
    public void fijar(UserId actorId, HabitoId habitoId, DayOfWeek diaSemana, LocalTime horaDisparo,
                      LocalTime horaLimite, Instant ahora) {
        Habito habito = requireHabito(habitoId);
        // E-214: la cuenta suspendida la rechaza `cobrarCupo` (su primer paso es `requireProgreso`),
        // antes de escribir nada; lo que faltaba era la pertenencia del habito personal.
        requirePropio(actorId, habito);
        cobrarCupo(actorId, habitoId, habito, diaSemana, ahora);
        var preferencia = PreferenciaHorario.crear(actorId, habitoId, horaDisparo, horaLimite, ahora);
        // El agregado valida que la hora limite sea posterior a la de disparo, igual que en el
        // resto del modulo: la regla vive en el dominio, no en el controlador.
        savePreferenciaPort.saveParaDiaSemana(actorId, habitoId, new HorarioSemanal(diaSemana, preferencia));
    }

    /**
     * Apaga el hábito ese día de la semana. La regla del obligatorio es la misma que la de la
     * pausa, y por el mismo motivo: si los del programa se pudieran sacar un día, "obligatorio" no
     * querría decir nada. Vive acá y no en un CHECK porque cruza dos tablas.
     */
    @Override
    @Transactional
    public void apagar(UserId actorId, HabitoId habitoId, DayOfWeek diaSemana) {
        apagar(actorId, habitoId, diaSemana, clock.now());
    }

    @Override
    @Transactional
    public void apagar(UserId actorId, HabitoId habitoId, DayOfWeek diaSemana, Instant ahora) {
        Habito habito = requireHabito(habitoId);
        requireEditable(actorId, habito);
        if (!habito.desactivable()) {
            throw new IllegalStateException("Este hábito es obligatorio y no se puede apagar");
        }
        // Sin hora: apagar un día NO toca el horario, que se sigue heredando del general. Es lo
        // que permite volver a encenderlo y que quede como estaba.
        var preferencia = PreferenciaHorario.crear(actorId, habitoId, null, null, ahora);
        savePreferenciaPort.saveParaDiaSemana(actorId, habitoId,
                new HorarioSemanal(diaSemana, preferencia, false));
    }

    @Override
    @Transactional
    public void quitar(UserId actorId, HabitoId habitoId, DayOfWeek diaSemana) {
        requireEditable(actorId, requireHabito(habitoId));
        savePreferenciaPort.borrarParaDiaSemana(actorId, habitoId, diaSemana);
    }

    /**
     * El aviso de UN dia de la semana (spec 008, D-282). No pasa por la cuota ni deja rastro en el
     * historial de reacomodos: cambiar cuanto antes suena el aviso no reacomoda ningun horario, igual que
     * {@link #apagar}. El pedido se valida entero ANTES de tocar la base (un 400, no un guardado a medias),
     * y uno igual al aviso general se guarda como «hereda» para que un cambio del general siga llegando.
     */
    @Override
    @Transactional
    public void fijarRecordatorio(UserId actorId, HabitoId habitoId, DayOfWeek diaSemana, boolean activo,
                                  List<Integer> antelaciones) {
        fijarRecordatorio(actorId, habitoId, diaSemana, activo, antelaciones, clock.now());
    }

    @Override
    @Transactional
    public void fijarRecordatorio(UserId actorId, HabitoId habitoId, DayOfWeek diaSemana, boolean activo,
                                  List<Integer> antelaciones, Instant ahora) {
        requireEditable(actorId, requireHabito(habitoId));
        RecordatorioDelDia pedido = activo ? RecordatorioDelDia.con(antelaciones) : RecordatorioDelDia.sinAviso();
        RecordatorioDelDia general = RecordatorioDelDia
                .delGeneral(loadPreferenciaPort.porParticipanteYHabito(actorId, habitoId).orElse(null));
        savePreferenciaPort.fijarRecordatorioParaDiaSemana(actorId, habitoId, diaSemana,
                pedido.equals(general) ? null : pedido, ahora);
    }

    /**
     * Como suena la alarma del habito, general (spec 009, D-283). No pasa por la cuota ni toca la hora ni el
     * aviso. Sin preferencia previa nace una fila SIN hora (la hora sigue siendo la del catalogo, que puede
     * cambiar con el dia del programa) y solo si hay algo que guardar: lo de hoy no crea una fila vacia.
     */
    @Override
    @Transactional
    public void fijarCombinacion(UserId actorId, HabitoId habitoId, CombinacionDeAlarma combinacion) {
        fijarCombinacion(actorId, habitoId, combinacion, clock.now());
    }

    @Override
    @Transactional
    public void fijarCombinacion(UserId actorId, HabitoId habitoId, CombinacionDeAlarma combinacion, Instant ahora) {
        requireEditable(actorId, requireHabito(habitoId));
        AjusteDeAlarma ajuste = combinacion.equals(CombinacionDeAlarma.COMO_HOY) ? null : AjusteDeAlarma.de(combinacion);
        Optional<PreferenciaHorario> existente = loadPreferenciaPort.porParticipanteYHabito(actorId, habitoId);
        if (existente.isEmpty() && ajuste == null) {
            return;
        }
        PreferenciaHorario preferencia = existente
                .orElseGet(() -> PreferenciaHorario.crear(actorId, habitoId, null, null, ahora));
        preferencia.actualizarAlarma(ajuste, ahora);
        savePreferenciaPort.save(preferencia);
    }

    @Override
    @Transactional
    public void fijarRecordatorio(UserId actorId, HabitoId habitoId, boolean activo, List<Integer> antelaciones, boolean paraTodosLosDias) {
        fijarRecordatorio(actorId, habitoId, activo, antelaciones, paraTodosLosDias, clock.now());
    }

    /**
     * El aviso del hábito entero (D-373). Sin preferencia previa nace una fila SIN hora, como en {@link #fijarCombinacion}: la hora sigue siendo la del
     * catálogo. El pedido se valida entero ANTES de tocar la base (un 400, no un guardado a medias).
     */
    @Override
    @Transactional
    public void fijarRecordatorio(UserId actorId, HabitoId habitoId, boolean activo, List<Integer> antelaciones, boolean paraTodosLosDias,
                                  Instant ahora) {
        requireEditable(actorId, requireHabito(habitoId));
        RecordatorioDelDia pedido = activo ? RecordatorioDelDia.con(antelaciones) : RecordatorioDelDia.sinAviso();
        PreferenciaHorario preferencia = loadPreferenciaPort.porParticipanteYHabito(actorId, habitoId)
                .orElseGet(() -> PreferenciaHorario.crear(actorId, habitoId, null, null, ahora));
        preferencia.actualizarRecordatorioConAntelaciones(pedido.activo(), pedido.antelaciones(), ahora);
        savePreferenciaPort.save(preferencia);
        if (paraTodosLosDias) {
            savePreferenciaPort.soltarRecordatoriosDeLaSemana(actorId, habitoId, ahora);
        }
        // Un cambio de hora ya programado guarda el aviso que había al programarlo y esa noche lo volvería a escribir: se queda solo con la hora.
        loadCambioPendientePort.porParticipanteYHabito(actorId, habitoId)
                .filter(pendiente -> pendiente.recordatorioActivo() != null)
                .ifPresent(pendiente -> saveCambioPendientePort.save(pendiente.sinRecordatorio()));
    }

    /**
     * Como suena la alarma de UN dia de la semana (spec 009, D-283). Misma regla que el aviso de la 008: sin
     * cupo, el pedido ya viene validado por el dominio, y uno igual a la combinacion general se guarda como
     * «hereda» para que un cambio de la general siga llegando a ese dia mientras no tenga la suya.
     */
    @Override
    @Transactional
    public void fijarCombinacion(UserId actorId, HabitoId habitoId, DayOfWeek diaSemana,
                                 CombinacionDeAlarma combinacion) {
        fijarCombinacion(actorId, habitoId, diaSemana, combinacion, clock.now());
    }

    @Override
    @Transactional
    public void fijarCombinacion(UserId actorId, HabitoId habitoId, DayOfWeek diaSemana,
                                 CombinacionDeAlarma combinacion, Instant ahora) {
        requireEditable(actorId, requireHabito(habitoId));
        CombinacionDeAlarma general = alarmaGeneralDe(loadPreferenciaPort.porParticipanteYHabito(actorId, habitoId)
                .orElse(null));
        savePreferenciaPort.fijarAlarmaParaDiaSemana(actorId, habitoId, diaSemana,
                combinacion.equals(general) ? null : AjusteDeAlarma.de(combinacion), ahora);
    }

    /** La combinacion general ya resuelta: la elegida o, si nadie eligio nada, la de hoy. */
    private static CombinacionDeAlarma alarmaGeneralDe(PreferenciaHorario general) {
        return CombinacionDeAlarma.COMO_HOY.con(general != null ? general.alarma() : null);
    }

    /**
     * Cobra el cupo semanal por fijar la hora de un dia (V39).
     *
     * > **Agregado 2026-09-07, cerrando un agujero que yo mismo habia dejado abierto.** El caso de
     * > uso decia que esta via no consumia cupo porque "la cuota se mide contra una FECHA EFECTIVA
     * > y un patron semanal no tiene una". Eso era falso: un patron semanal SI tiene fecha
     * > efectiva, y es la proxima vez que caiga ese dia. Sin esto, para esquivar el limite de
     * > {@value #WEEKLY_SCHEDULE_EDIT_LIMIT} habitos por semana alcanzaba con pedir el cambio por
     * > dia de semana en vez de por horario general.
     *
     * Se cobra la HORA y no el interruptor: apagar un dia es hermano de la pausa de
     * `habit-unlocks`, que nunca cobro cupo, y no es "reacomodar el horario".
     *
     * La fecha efectiva es estrictamente FUTURA, igual que en el camino general: el dia en curso no
     * se reacomoda (D-91), asi que fijar "los lunes" un lunes rige desde el lunes siguiente.
     */
    /**
     * El día del programa en el instante {@code ahora}: el de hoy menos los días entre ese instante y hoy (spec 048: lo hecho ayer sin red mide
     * su semana libre y su cuota con el día de ayer, no con el de la llegada). Con red {@code ahora} es hoy y no cambia nada; no baja de 0.
     */
    private int diaDelProgramaEn(ProgresoParticipanteHabits progreso, Instant ahora) {
        ZoneId zona = ZoneId.of(progreso.timezone());
        long dias = ChronoUnit.DAYS.between(ahora.atZone(zona).toLocalDate(), clock.now().atZone(zona).toLocalDate());
        return (int) Math.max(0, progreso.diaPrograma() - Math.max(0, dias));
    }

    private void cobrarCupo(UserId actorId, HabitoId habitoId, Habito habito, DayOfWeek diaSemana, Instant ahora) {
        ProgresoParticipanteHabits progreso = requireProgreso(actorId);
        LocalDate hoy = ahora.atZone(ZoneId.of(progreso.timezone())).toLocalDate();
        LocalDate fechaEfectiva = hoy.plusDays(1);
        while (fechaEfectiva.getDayOfWeek() != diaSemana) {
            fechaEfectiva = fechaEfectiva.plusDays(1);
        }
        int diaEfectivo = Math.toIntExact(diaDelProgramaEn(progreso, ahora) + ChronoUnit.DAYS.between(hoy, fechaEfectiva));

        if (!CuotaEdicionHorario.esSemanaDeAcomodoLibre(diaEfectivo)) {
            int libreHasta = Math.max(FREE_SCHEDULE_EDITS_UNTIL_DAY,
                    habito.diaLimiteEdicionLibre() != null ? habito.diaLimiteEdicionLibre()
                            : FREE_SCHEDULE_EDITS_UNTIL_DAY);
            LocalDate inicioSemana = CuotaEdicionHorario.inicioSemanaPrograma(fechaEfectiva, diaEfectivo);
            requireCupoDisponible(habitoId, diaEfectivo <= libreHasta,
                    habitosConCupoComprometido(actorId, inicioSemana));
        }
        // Queda registrado para que la proxima consulta de cupo lo vea: sin esto el limite se
        // evaluaria siempre contra una semana vacia y no limitaria nada.
        historialPort.registrar(actorId, habitoId, fechaEfectiva, null, null, ahora);
    }

    /**
     * Los siete dias resueltos. Se compone acá y no en la pantalla: si el cliente tuviera que
     * mezclar "lo propio de ese dia" con "lo general", habria dos implementaciones de la misma
     * precedencia y tarde o temprano se separan.
     */
    @Override
    @Transactional(readOnly = true)
    public List<DiaDeLaSemana> consultar(UserId actorId, HabitoId habitoId) {
        Habito habito = requireHabito(habitoId);
        exigirDeSuFormacion(actorId, habito);
        var propios = loadPreferenciaPort.horarioSemanalDe(actorId, habitoId).stream()
                .collect(Collectors.toMap(HorarioSemanal::diaSemana, h -> h));
        var general = loadPreferenciaPort.porParticipanteYHabito(actorId, habitoId).orElse(null);
        var delCatalogo = loadHorarioPort.porHabito(habito.id()).stream().findFirst().orElse(null);

        // El CAMBIO PENDIENTE ya vigente tambien manda, igual que en
        // `PreferenciaHorarioPersistenceAdapter.porParticipanteHabitosYFecha`.
        //
        // > Encontrado probando contra el servidor el 2026-09-07: sin esto, `GET /weekdays` decia
        // > "sin hora" para el miercoles mientras `GET ?date=<un miercoles>` resolvia 05:00. Dos
        // > respuestas distintas a la misma pregunta, y la pantalla mostraba la equivocada -- un
        // > dia en blanco para un habito que ese dia si corre.
        ProgresoParticipanteHabits progreso = requireProgreso(actorId);
        LocalDate hoy = clock.now().atZone(ZoneId.of(progreso.timezone())).toLocalDate();
        var pendiente = loadCambioPendientePort.porParticipanteYHabito(actorId, habitoId)
                .filter(c -> !c.fechaEfectiva().isAfter(hoy))
                .orElse(null);

        LocalTime disparoGeneral = pendiente != null && pendiente.horaDisparo() != null ? pendiente.horaDisparo()
                : general != null && general.horaDisparo() != null ? general.horaDisparo()
                : delCatalogo != null ? delCatalogo.horaDisparo() : null;
        LocalTime limiteGeneral = pendiente != null && pendiente.horaLimite() != null ? pendiente.horaLimite()
                : general != null && general.horaLimite() != null ? general.horaLimite()
                : delCatalogo != null ? delCatalogo.horaLimite() : null;

        // Spec 008: el aviso general sale de la preferencia del habito. El cambio pendiente (D-91) no lo
        // mueve: el recordatorio se aplica HOY y la promocion reescribe los mismos valores (E-159).
        return SemanaDelHabito.resolver(propios.values(), disparoGeneral, limiteGeneral,
                RecordatorioDelDia.delGeneral(general), alarmaGeneralDe(general)).stream()
                .map(DiaDeLaSemana::de).toList();
    }

    private Habito requireHabito(HabitoId id) {
        return loadHabitoPort.byId(id).orElseThrow(() -> new NoSuchElementException("Hábito no encontrado: " + id));
    }

    /**
     * E-214: las mismas guardas que {@link #editar} para los caminos que no necesitan el progreso
     * para nada mas ({@code apagar}, {@code quitar}). Antes esos dos no revisaban ni la cuenta
     * suspendida ni de quien era el habito.
     */
    private void requireEditable(UserId actorId, Habito habito) {
        requireProgreso(actorId);
        requirePropio(actorId, habito);
    }

    /**
     * Un habito PERSONAL solo lo toca su dueno; uno del catalogo ({@code participanteId == null})
     * lo acomoda cualquiera, porque la preferencia se guarda a nombre del actor. Es defensa en
     * profundidad (E-214): las escrituras ya van con el {@code actorId}, pero no hay motivo para
     * dejar que alguien arme horarios sobre el habito privado de otra persona.
     */
    private void requirePropio(UserId actorId, Habito habito) {
        if (habito.participanteId() != null && !habito.participanteId().equals(actorId)) {
            throw new NotAuthorizedException("Solo puedes editar tus propios hábitos");
        }
        exigirDeSuFormacion(actorId, habito);
    }

    /** Spec 023, FR-028: un habito del catalogo de otra formacion responde 404, como si no existiera. */
    private void exigirDeSuFormacion(UserId actorId, Habito habito) {
        progresoPort.deParticipante(actorId).ifPresent(progreso -> habito.exigirQueSeaVisibleEn(progreso.formacion()));
    }

    private ProgresoParticipanteHabits requireProgreso(UserId participanteId) {
        ProgresoParticipanteHabits progreso = progresoPort.deParticipante(participanteId)
                .orElseThrow(() -> new NoSuchElementException("Participante no encontrado: " + participanteId));
        if (progreso.suspendido()) {
            throw new NotAuthorizedException("Cuenta suspendida");
        }
        return progreso;
    }
}
