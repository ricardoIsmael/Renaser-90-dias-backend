package com.renaser.os.habits.application.services;

import com.renaser.os.evidence.api.RegistrosConEvidenciaFinder;
import com.renaser.os.habits.application.ports.in.registro.ConsultarTracksDelDiaConCatalogoUseCase;
import com.renaser.os.habits.application.ports.in.registro.ConsultarTracksDelDiaUseCase;
import com.renaser.os.habits.application.ports.in.registro.ConsultarTracksDelDiaUseCase.RegistrosDelDia;
import com.renaser.os.habits.application.ports.in.registro.GenerarTracksDelDiaUseCase;
import com.renaser.os.habits.application.ports.out.guia.LoadGuiaHabitoPort;
import com.renaser.os.habits.application.ports.out.habito.LoadHabitoPort;
import com.renaser.os.habits.application.ports.out.horario.LoadHorarioHabitoPort;
import com.renaser.os.habits.application.ports.out.preferencia.LoadPreferenciaHorarioPort;
import com.renaser.os.habits.application.ports.out.renombre.LoadRenombreHabitoPort;
import com.renaser.os.habits.domain.model.guia.GuiaHabito;
import com.renaser.os.habits.domain.model.habito.ExigenciaEvidencia;
import com.renaser.os.habits.domain.model.habito.Habito;
import com.renaser.os.habits.domain.model.habito.HabitoId;
import com.renaser.os.habits.domain.model.horario.HorarioHabito;
import com.renaser.os.habits.domain.model.horario.HorarioResuelto;
import com.renaser.os.habits.domain.model.horario.HorariosDelHabito;
import com.renaser.os.habits.domain.model.preferencia.PreferenciaHorario;
import com.renaser.os.habits.domain.model.registro.PuntosEnJuego;
import com.renaser.os.habits.domain.model.registro.RegistroHabito;
import com.renaser.os.habits.domain.model.registro.VentanaEntrega;
import com.renaser.os.habits.domain.model.renombre.RenombreHabito;
import com.renaser.os.shared.domain.Clock;
import com.renaser.os.shared.domain.UserId;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * Hueco #10 — proyeccion de lectura para {@code GET /habit-tracks/today}: por cada
 * registro del dia, el catalogo resuelto (titulo, tipo, guia, horario). Delega la
 * autorizacion (requireSelf/progreso) en {@link ConsultarTracksDelDiaUseCase}, ya
 * probada — este servicio solo agrega el batch de catalogo encima, sin repetir esa
 * logica.
 *
 * <p><b>Nunca N+1:</b> habitos/horarios/preferencias/guias se piden UNA vez cada uno,
 * por el conjunto de {@code habitoId} de los registros del dia (tipicamente 20-40),
 * no una consulta por registro. Desde D-113 son cinco consultas de lote y no cuatro: la
 * quinta le pregunta a {@code evidence} cuales de esos registros ya tienen evidencia
 * ({@code RegistrosConEvidenciaFinder}), para que el cliente no tenga que reconstruirlo
 * cruzando dos endpoints paginados. Desde D-254 se suma la racha de cada habito
 * ({@link RachasDeHabitos}): una consulta de lote mas en el caso normal.
 */
@Service
public class TracksDelDiaProyeccionService implements ConsultarTracksDelDiaConCatalogoUseCase {

    private final ConsultarTracksDelDiaUseCase consultarTracksUseCase;
    private final GenerarTracksDelDiaUseCase generarTracksUseCase;
    private final LoadHabitoPort loadHabitoPort;
    private final LoadHorarioHabitoPort loadHorarioPort;
    private final LoadPreferenciaHorarioPort loadPreferenciaPort;
    private final LoadGuiaHabitoPort loadGuiaPort;
    /** API publica de {@code evidence} (D-41): {@code habits} nunca consulta {@code evidencias} de frente. */
    private final RegistrosConEvidenciaFinder registrosConEvidenciaFinder;
    private final LoadRenombreHabitoPort loadRenombrePort;
    /** D-226: la unidad y el total acumulado de los habitos medibles del dia (km). */
    private final MedicionesDelDia medicionesDelDia;
    /** D-254: la racha de cada habito del dia, en consultas de lote por pagina de fechas. */
    private final RachasDeHabitos rachasDeHabitos;
    private final Clock clock;
    /** V-5: la proyeccion entera en una transaccion de solo lectura (una conexion, sin flush). */
    private final TransactionTemplate soloLectura;

    public TracksDelDiaProyeccionService(ConsultarTracksDelDiaUseCase consultarTracksUseCase,
                                          GenerarTracksDelDiaUseCase generarTracksUseCase,
                                          LoadHabitoPort loadHabitoPort, LoadHorarioHabitoPort loadHorarioPort,
                                          LoadPreferenciaHorarioPort loadPreferenciaPort,
                                          LoadGuiaHabitoPort loadGuiaPort,
                                          RegistrosConEvidenciaFinder registrosConEvidenciaFinder,
                                          LoadRenombreHabitoPort loadRenombrePort,
                                          MedicionesDelDia medicionesDelDia, RachasDeHabitos rachasDeHabitos,
                                          Clock clock, PlatformTransactionManager transactionManager) {
        this.consultarTracksUseCase = consultarTracksUseCase;
        this.generarTracksUseCase = generarTracksUseCase;
        this.loadHabitoPort = loadHabitoPort;
        this.loadHorarioPort = loadHorarioPort;
        this.loadPreferenciaPort = loadPreferenciaPort;
        this.loadGuiaPort = loadGuiaPort;
        this.registrosConEvidenciaFinder = registrosConEvidenciaFinder;
        this.loadRenombrePort = loadRenombrePort;
        this.medicionesDelDia = medicionesDelDia;
        this.rachasDeHabitos = rachasDeHabitos;
        this.clock = clock;
        this.soloLectura = new TransactionTemplate(transactionManager);
        this.soloLectura.setReadOnly(true);
    }

    /**
     * "Hoy" en la zona del participante, nunca la del servidor (E-105, misma familia que E-91).
     * Lo resuelve {@code ConsultarTracksDelDiaUseCase.consultarHoy} con el mismo progreso que
     * autoriza: es una decision de dominio, el dia de una persona empieza donde esa persona esta.
     */
    @Override
    public List<TrackDelDiaConCatalogo> consultarHoyDe(UserId participanteId) {
        return consultarConRedDeSeguridad(participanteId, participanteId,
                () -> consultarTracksUseCase.consultarHoy(participanteId, participanteId)).tracks();
    }

    @Override
    public List<TrackDelDiaConCatalogo> consultar(UserId actorId, UserId participanteId, LocalDate fecha) {
        return consultarConRedDeSeguridad(actorId, participanteId,
                () -> consultarTracksUseCase.consultarEnSuZona(actorId, participanteId, fecha)).tracks();
    }

    @Override
    public DiaDeHabitos consultarHoyConContextoDe(UserId participanteId) {
        ProyeccionDelDia dia = consultarConRedDeSeguridad(participanteId, participanteId,
                () -> consultarTracksUseCase.consultarHoy(participanteId, participanteId));
        return new DiaDeHabitos(dia.fecha(), dia.zona(),
                dia.fecha().plusDays(1).atStartOfDay(dia.zona()).toInstant(), clock.now(), dia.tracks());
    }

    /**
     * D-288. Un dia YA CERRADO de la semana en curso: una sola transaccion de solo lectura y NINGUNA red de seguridad
     * (no genera los registros del dia: ver {@link #consultarConRedDeSeguridad}). La fecha la valida
     * {@code consultarDiaCerrado}, con el progreso que autoriza, en la zona de la persona.
     */
    @Override
    public List<TrackDelDiaConCatalogo> consultarDiaCerradoDe(UserId participanteId, LocalDate fecha) {
        return enSoloLectura(() -> proyectar(participanteId,
                consultarTracksUseCase.consultarDiaCerrado(participanteId, participanteId, fecha), true)).tracks();
    }

    /**
     * V-5 (D-180). El camino normal —el dia ya tiene registros— es UNA transaccion de solo lectura
     * con el progreso leido una sola vez: sin escrituras, sin flush ni copias de Hibernate para el
     * dirty checking, y con una sola conexion del pool para las ocho consultas en vez de pedir y
     * devolver una por consulta.
     *
     * <p>Red de seguridad: el barrido nocturno es la via normal, pero alguien que activa su
     * programa hoy mismo -o a quien la corrida de anoche no alcanzo- no tendria NINGUN habito
     * hasta manana. Si el dia viene vacio se generan solo los que todavia puede completar a esta
     * hora (ver {@code GenerarTracksDelDiaUseCase.generarDisponiblesAhora}), en SU transaccion de
     * escritura, y recien despues se vuelve a leer. Nunca se anida la escritura dentro de la
     * lectura: seria pedir una segunda conexion teniendo ya una, y con el pool lleno eso se traba.
     * Solo para el propio actor: un mentor mirando los habitos de su aprendiz no debe provocarle
     * escrituras.
     */
    private ProyeccionDelDia consultarConRedDeSeguridad(UserId actorId, UserId participanteId,
                                                                    Supplier<RegistrosDelDia> lectura) {
        ProyeccionDelDia primera = enSoloLectura(() -> proyectar(participanteId, lectura.get(), false));
        if (!primera.tracks().isEmpty() || !actorId.equals(participanteId)) {
            return primera;
        }
        generarTracksUseCase.generarDisponiblesAhora(participanteId);
        return enSoloLectura(() -> proyectar(participanteId,
                consultarTracksUseCase.consultarEnSuZona(actorId, participanteId, primera.fecha()), false));
    }

    private ProyeccionDelDia enSoloLectura(Supplier<ProyeccionDelDia> lectura) {
        return soloLectura.execute(estado -> lectura.get());
    }

    private ProyeccionDelDia proyectar(UserId participanteId, RegistrosDelDia dia, boolean diaCerrado) {
        List<RegistroHabito> registros = dia.registros();
        if (registros.isEmpty()) {
            return new ProyeccionDelDia(dia.fecha(), dia.zona(), List.of());
        }
        LocalDate fecha = dia.fecha();
        Set<HabitoId> habitoIds = registros.stream().map(RegistroHabito::habitoId).collect(Collectors.toSet());

        Map<HabitoId, Habito> habitosPorId = loadHabitoPort.porIds(habitoIds).stream()
                .collect(Collectors.toMap(Habito::id, h -> h));
        Map<HabitoId, List<HorarioHabito>> horariosPorHabito = agruparPorHabito(loadHorarioPort.porHabitos(habitoIds),
                HorarioHabito::habitoId);
        Map<HabitoId, List<GuiaHabito>> guiasPorHabito = agruparPorHabito(loadGuiaPort.porHabitos(habitoIds),
                GuiaHabito::habitoId);
        Map<HabitoId, PreferenciaHorario> preferenciasPorHabito = loadPreferenciaPort
                .porParticipanteHabitosYFecha(participanteId, habitoIds, fecha).stream()
                .collect(Collectors.toMap(PreferenciaHorario::habitoId, p -> p));

        // Una sola consulta por TODO el dia, igual que las cuatro de arriba — nunca una por registro.
        Set<UUID> conEvidencia = registrosConEvidenciaFinder.deEntre(
                registros.stream().map(r -> r.id().value()).toList());

        // Los renombres del participante, en UNA consulta como todo lo demas de este metodo
        // (D-133). Sin esto, la agenda del dia --y con ella la app y el asistente-- nombraba los
        // habitos por el titulo del catalogo aunque la persona los hubiera reemplazado.
        Map<HabitoId, RenombreHabito> renombresPorHabito = loadRenombrePort.deParticipante(participanteId).stream()
                .collect(Collectors.toMap(RenombreHabito::habitoId, r -> r));
        // La zona del PARTICIPANTE, no la del servidor (regla 02, bug E-91): con el padron en
        // America/Lima, calcular la ventana de entrega en UTC corre el plazo cinco horas y con el
        // los puntos en juego. Llega del mismo progreso que autorizo la lectura (V-5).
        MomentoDelParticipante momento = new MomentoDelParticipante(dia.zona(), clock.now(), dia.programaTerminado());
        // D-226: solo consulta si el dia tiene un habito medible (hoy, los km).
        var mediciones = medicionesDelDia.de(participanteId, registros, habitosPorId, fecha);
        // D-254: la racha de todos los habitos del dia, de lote y por paginas — nunca una consulta por habito.
        // D-288: un dia cerrado no la lleva (su pantalla muestra lo hecho, no la racha) y se ahorra el lote.
        Map<HabitoId, Integer> rachas = diaCerrado ? Map.of() : rachasDeHabitos.de(participanteId, dia);
        return new ProyeccionDelDia(fecha, dia.zona(), registros.stream()
                .map(registro -> construirVista(registro, new CatalogoDeHabito(
                        habitosPorId.get(registro.habitoId()),
                        horariosPorHabito.getOrDefault(registro.habitoId(), List.of()),
                        guiasPorHabito.getOrDefault(registro.habitoId(), List.of()),
                        preferenciasPorHabito.get(registro.habitoId()),
                        renombresPorHabito.get(registro.habitoId())), momento,
                        conEvidencia.contains(registro.id().value())).conMedicion(mediciones.get(registro))
                        .conRacha(rachas.get(registro.habitoId())))
                .map(vista -> diaCerrado ? vista.sinPuntosEnJuego() : vista)
                .toList());
    }

    /** La fecha que se leyo y su proyeccion: la fecha hace falta para releer despues de generar. */
    private record ProyeccionDelDia(LocalDate fecha, ZoneId zona, List<TrackDelDiaConCatalogo> tracks) {
    }

    private static TrackDelDiaConCatalogo construirVista(RegistroHabito registro, CatalogoDeHabito catalogo,
                                                          MomentoDelParticipante momento, boolean tieneEvidencia) {
        Habito habito = catalogo.habito();
        // El nombre que la persona ve, no el del catalogo (D-133): si reemplazo el jugo verde por
        // "Batido de papaya", eso es lo que tiene que decir la app, el recordatorio y el asistente.
        // Que el agente hablara del "Jugo verde" mientras la pantalla decia otra cosa era, ademas
        // de confuso, peligroso: el agente puede COMPLETAR habitos, y la persona no tenia como
        // saber si le toco el correcto.
        String titulo = tituloVisible(habito, catalogo.renombre());
        var tipo = habito != null ? habito.tipo() : null;
        // D-200: un registro generado por debajo del inicio de su horario (el habito ya habia corrido
        // y se retrocedio el dia) se lee como en ese primer dia: con su hora y con su guia.
        HorariosDelHabito horarios = HorariosDelHabito.de(catalogo.horarios());
        int diaDelHabito = horarios.diaEfectivoDeUnRegistro(registro.diaPrograma(), registro.tipoDia());
        GuiaResumen guia = resolverGuia(catalogo.guias(), diaDelHabito);
        HorarioHabito horarioVigente = horarios.vigentesEn(diaDelHabito, registro.tipoDia()).stream()
                .findFirst().orElse(null);
        HorarioResuelto horario = HorarioResuelto.de(horarioVigente, catalogo.preferencia());
        // Sin habito en el catalogo no se puede afirmar que exija evidencia: `false` dice "no me
        // consta", que es lo unico cierto. Mismo criterio que `titulo` y `tipo` de aca arriba.
        boolean exigeEvidencia = habito != null && habito.exigenciaEvidencia() == ExigenciaEvidencia.OBLIGATORIA;
        return new TrackDelDiaConCatalogo(registro, titulo, tipo, guia, horario.horaDisparo(), horario.horaLimite(),
                puntosEnJuegoDe(registro, catalogo, horario, momento), tieneEvidencia, exigeEvidencia,
                habito != null ? habito.claveSistema() : null, tituloDelPrograma(habito, catalogo.renombre()));
    }

    /**
     * {@code null} en los estados terminales: un habito ya completado, vencido o fallido no
     * tiene nada en juego, y devolver "10 puntos" ahi seria mentirle a la pantalla.
     */
    private static PuntosEnJuego puntosEnJuegoDe(RegistroHabito registro, CatalogoDeHabito catalogo,
                                                   HorarioResuelto horario, MomentoDelParticipante momento) {
        if (registro.estado().esTerminal()) {
            return null;
        }
        // Spec 065: terminado el programa no hay hora de cierre: todo su día vale completo y sin plazo.
        boolean sinCierre = momento.programaTerminado() && registro.esOpcional();
        VentanaEntrega ventana = horario.sinHorario() || sinCierre ? null
                : VentanaEntrega.calcular(registro.fechaEjecucion(), horario.horaDisparo(), horario.horaLimite(),
                        momento.zona(), catalogo.habito() != null ? catalogo.habito().horasExtraEvidencia() : null);
        return PuntosEnJuego.de(ventana, momento.ahora());
    }

    /** La guia vigente es la de mayor {@code diaInicio} que todavia aplica — la mas especifica/reciente. */
    private static GuiaResumen resolverGuia(List<GuiaHabito> guias, int diaPrograma) {
        return guias.stream().filter(g -> g.aplicaEnDia(diaPrograma))
                .max(Comparator.comparingInt(GuiaHabito::diaInicio))
                .map(g -> new GuiaResumen(g.mantraTitulo(), g.mantraIntro(), g.queHacer(), g.comoHacerlo()))
                .orElse(null);
    }

    private static <T> Map<HabitoId, List<T>> agruparPorHabito(List<T> items,
                                                                 java.util.function.Function<T, HabitoId> claveDe) {
        Map<HabitoId, List<T>> agrupado = new HashMap<>();
        for (T item : items) {
            agrupado.computeIfAbsent(claveDe.apply(item), k -> new java.util.ArrayList<>()).add(item);
        }
        return agrupado;
    }

    /** Todo lo del catalogo que le toca a UN registro, ya resuelto del batch. Existe para que
     * {@code construirVista} no tenga que recibir cinco parametros sueltos. */
    private record CatalogoDeHabito(Habito habito, List<HorarioHabito> horarios, List<GuiaHabito> guias,
                                     PreferenciaHorario preferencia, RenombreHabito renombre) {
    }

    /** El titulo propio si la persona lo puso; si no, el del catalogo. {@code null} solo si el
     * habito ya no existe, que es el mismo caso que ya contemplaba el codigo anterior. */
    private static String tituloVisible(Habito habito, RenombreHabito renombre) {
        if (renombre != null) {
            return renombre.tituloPersonal();
        }
        return habito != null ? habito.titulo() : null;
    }

    /**
     * El titulo del catalogo solo si la persona lo renombro a algo distinto (E-290): el acompanante
     * lo necesita para unir "jugo verde" con "Batido de papaya". Del renombre no sale el motivo.
     */
    private static String tituloDelPrograma(Habito habito, RenombreHabito renombre) {
        if (renombre == null || habito == null || renombre.tituloPersonal().equalsIgnoreCase(habito.titulo())) {
            return null;
        }
        return habito.titulo();
    }

    /** Contra que instante y en que zona se mide la ventana de entrega de este participante. */
    private record MomentoDelParticipante(ZoneId zona, Instant ahora, boolean programaTerminado) {
    }
}
