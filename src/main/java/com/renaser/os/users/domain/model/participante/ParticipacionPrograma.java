package com.renaser.os.users.domain.model.participante;

import com.renaser.os.shared.domain.Clock;
import com.renaser.os.shared.domain.DuracionDelPrograma;
import com.renaser.os.shared.domain.Formacion;
import com.renaser.os.shared.domain.UserId;
import com.renaser.os.users.api.FasePrograma;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.experimental.Accessors;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Agregado de la inscripcion al programa de 90 dias. Tabla `participantes_programa`
 * (baseline V1, ~linea 255) — ABIERTA a los 5 roles, obligatoria solo para TRAINEE
 * (la fila se crea al aprobar su cuenta, fuera del alcance de este agregado todavia:
 * ver docs/MODULO_USERS.md) y OPCIONAL para el resto ("seguimiento personal").
 *
 * <p>{@code fechaGraduacionEsperada} NO es un campo: en Postgres es columna generada
 * ({@code GENERATED ALWAYS AS (fecha_inicio + 90) STORED}) — este agregado nunca la
 * escribe, y el dominio la calcula al vuelo con {@link #fechaGraduacionEsperada()} en
 * vez de duplicar el valor. <b>Desde V20 la columna generada quedo obsoleta</b>: no
 * contempla {@link #diasAjuste}, y el metodo del dominio si.
 *
 * <p><b>El reloj del programa es DERIVADO, no incremental</b> (V20, BITACORA E-91).
 * {@link #diaPrograma} no se incrementa: es la materializacion de una cuenta con fechas
 * — {@link #diaProgramaDerivado(LocalDate)}. Eso lo vuelve idempotente y capaz de
 * recuperarse solo: si nadie sincronizo por tres dias, la primera corrida deja el dia
 * correcto en vez de quedar tres dias atrasado para siempre. El campo se sigue
 * materializando porque siete modulos lo leen por {@code ParticipacionProgramaFinder}
 * sin conocer la zona horaria del participante.
 */
@Getter
@Accessors(fluent = true)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
@EqualsAndHashCode(of = "participanteId")
public final class ParticipacionPrograma {

    /** La duración de siempre: la de las filas anteriores a las formaciones y la de las altas que no la dicen (Escuela). */
    private static final int DURACION_PROGRAMA_DIAS = DuracionDelPrograma.POR_DEFECTO;
    /** Mismo default que la columna `participantes_programa.timezone` del baseline. */
    private static final ZoneId ZONA_POR_DEFECTO = ZoneId.of("America/Lima");

    /**
     * "Hoy" para alguien que arranca el programa, en SU zona — no en la del servidor.
     *
     * <p>Antes estas dos factorias usaban {@code clock.today()}, que es la fecha del proceso. Con
     * el backend en UTC y el padron en Lima (UTC-5), a un aprendiz aprobado despues de las 19:00
     * hora local le quedaba una {@code fechaInicio} un dia adelantada — y desde que
     * {@code diaPrograma} se DERIVA de esa fecha (D-98), ese corrimiento ya no se disimula: se
     * arrastra los 90 dias. Misma familia que E-91 y E-105, entrando por el alta.
     *
     * <p>La zona se usa antes de que exista la fila, asi que es forzosamente
     * {@link #ZONA_POR_DEFECTO}: es la misma que la fila va a llevar dos lineas mas abajo. Si algun
     * dia el alta permite elegir zona, este metodo es el unico lugar que hay que tocar.
     */
    private static LocalDate hoyDelParticipante(Clock clock) {
        return clock.now().atZone(ZONA_POR_DEFECTO).toLocalDate();
    }
    /** Primer extremo de {@link #fijarDia} (D-194): ni 0 ni el último día se fijan a mano. El último de cada persona es su duración − 1 (89 en 90 días, 364 en 365). */
    public static final int PRIMER_DIA_AJUSTABLE = 1;
    /** Mensaje del 409 de {@link #fijarDia} antes del Dia 1 (D-195); lo lee tal cual el panel. */
    public static final String TODAVIA_NO_EMPEZO =
            "Esta persona todavía no empezó su Día 1: el día se puede ajustar desde que empieza";

    private final UserId participanteId;
    private UserId mentorId;
    private UUID celulaId;
    private int diaPrograma;
    private FasePrograma fase;
    private LocalDate fechaInicio;
    private Instant programaActivadoEn;
    private ZoneId timezone;
    /** `programa_completado` — la graduacion, ver {@link #graduarSiLlegoAlUltimoDia}. */
    private boolean programaCompletado;
    /** `dia_post_programa` — dias vividos DESPUES del dia 90. Queda en 0 al graduarse
     * (regla confirmada 2026-09-14) y hoy nadie lo avanza: cuando exista el
     * post-programa, ese contador tambien tiene que DERIVARSE de las fechas
     * (regla 02 §2), no incrementarse desde un cron. */
    private int diaPostPrograma;
    private final Instant creadoEn;
    private Instant actualizadoEn;
    /** `tipo_meta` — nullable, ver javadoc de {@link TipoMeta}. Sin setter propio todavia:
     * ningun caso de uso de este agregado lo escribe hoy (hueco #3, onboarding). */
    private TipoMeta tipoMeta;
    /** `nombre_reto_personal` — self-editable via {@link #renombrarRetoPersonal}. */
    private String nombreRetoPersonal;
    /** `programa_completado_en` — ver docs/historial/FEATURE_POST_PROGRAM.md. Lo escribe
     * {@link #graduarSiLlegoAlUltimoDia}, desde el barrido del reloj, una sola vez.
     * (Hasta el 2026-09-15 este javadoc decia "ningun caso de uso marca la graduacion
     * hoy": era cierto — los tres campos existian sin un solo escritor.) */
    private Instant programaCompletadoEn;
    /** `dia_programa_avanzado_el` — idempotencia del cron nocturno (QA-33, D-66): el
     * dia LOCAL (zona del participante) en que se avanzo por ultima vez `diaPrograma`.
     * {@code null} = todavia no lo toco el cron (recien inscripto, o recien activado
     * el mismo dia por {@link #activarPrograma}, que lo fija a mano). Campo agregado
     * al declararse AL FINAL a proposito: evita reordenar el constructor generado por
     * Lombok y romper las llamadas posicionales existentes de {@link #rehydrate}. */
    private LocalDate diaProgramaAvanzadoEl;
    /** `dias_ajuste_programa` (V20) — dias de calendario que NO cuentan para el programa.
     * Positivo = el participante RETROCEDE (viajo, se enfermo: se lo devuelve a un dia
     * anterior sin castigarle el puntaje ya ganado); negativo = se lo ADELANTA. Es el
     * unico knob del reloj: {@link #fijarDia} no escribe el dia, escribe este ajuste. */
    private int diasAjuste;
    /** La formación en la que hace su programa (V125, spec 022). Un aprendiz pertenece a una sola. */
    private Formacion formacion;
    /** SU duración en días (90 o 365): tope del día y día de la graduación. Cambiar el catálogo no la mueve. */
    private int duracionDias;

    /**
     * Alta de "seguimiento personal" (Habitos/Rocas opcional para staff — MENTOR,
     * MENTOR_LEAD, ADMIN, ALCHEMIST). Arranca YA activada (dia 1, sin el paso pendiente que
     * si tiene el alta de un TRAINEE real via AccountRequest): replica 1:1
     * `datosDeActivacion()`/`createTraineeProfileForMentor` del backend viejo
     * (src/features/mentor/repository.ts) — dia 1, fecha de hoy, fase inicial, zona
     * 'America/Lima' por defecto.
     */
    public static ParticipacionPrograma activarSeguimientoPersonal(UserId participanteId, Clock clock) {
        return activarSeguimientoPersonal(participanteId, clock, Formacion.POR_DEFECTO, DURACION_PROGRAMA_DIAS);
    }

    /** El seguimiento personal en la formación en la que trabaja la persona (spec 022, Q9-A). */
    public static ParticipacionPrograma activarSeguimientoPersonal(UserId participanteId, Clock clock, Formacion formacion,
                                                                  int duracionDias) {
        Objects.requireNonNull(participanteId, "participanteId es obligatorio");
        Instant now = clock.now();
        return new ParticipacionPrograma(participanteId, null, null, 1, FasePrograma.initial(),
                hoyDelParticipante(clock),
                now, ZONA_POR_DEFECTO, false, 0, now, now, null, null, null, null, 0,
                Objects.requireNonNull(formacion, "formacion es obligatoria"), DuracionDelPrograma.validar(duracionDias));
    }

    /**
     * Alta de un TRAINEE real al aprobarse su cuenta (invariante de la tabla en el
     * baseline: "la fila se crea al aprobar su cuenta, en la misma transaccion"). A
     * diferencia de {@link #activarSeguimientoPersonal}, el reloj del programa arranca
     * PAUSADO: {@code programaActivadoEn = null} — el flujo de primer login + Ficha +
     * Terminos lo activa despues. Porte literal de
     * `onboarding/service.ts::createTraineePendingActivation` (repo viejo): dia 0, fecha
     * de inicio = manana (no hoy), fase inicial, sin mentor ni celula todavia.
     */
    public static ParticipacionPrograma inscribirTraineeAprobado(UserId participanteId, Clock clock) {
        return pendienteDeElegirDiaUno(participanteId, clock, Formacion.POR_DEFECTO, DURACION_PROGRAMA_DIAS);
    }

    /** Igual que {@link #inscribirTraineeAprobado(UserId, Clock)} pero en la formación y con la duración que Administración eligió al aceptarlo (spec 025). */
    public static ParticipacionPrograma inscribirTraineeAprobado(UserId participanteId, Clock clock,
                                                                 Formacion formacion, int duracionDias) {
        return pendienteDeElegirDiaUno(participanteId, clock, formacion, duracionDias);
    }

    /**
     * D-261 (2026-10-07): el personal (MENTOR, MENTOR_LEAD, ADMIN, ALCHEMIST) que todavia no tiene
     * fila activa su programa «como los demas» (decision del dueño). Arranca igual que el aprendiz
     * aprobado —reloj pausado, zona 'America/Lima', fase inicial, sin mentor ni celula, sin
     * ajuste— y la activa {@link #activarPrograma} con la misma regla (spec 036: empieza mañana, no se elige).
     *
     * <p>Factoria propia y no {@link #inscribirTraineeAprobado} a secas porque el nombre dice
     * quien entra: el personal no pasa por la aprobacion de cuenta. La fila se arma en memoria
     * para ofrecer las fechas y solo se guarda al elegir. {@link #activarSeguimientoPersonal}
     * (inicio HOY, D-07) sigue existiendo para {@code POST /mentor/activate-tracking}, que
     * llaman los APK 1.5.0 y anteriores.
     */
    public static ParticipacionPrograma inscribirPersonalSinActivar(UserId participanteId, Clock clock) {
        return pendienteDeElegirDiaUno(participanteId, clock, Formacion.POR_DEFECTO, DURACION_PROGRAMA_DIAS);
    }

    /** El personal elige su Día 1 en la formación en la que trabaja (Q9-A) y con la duración que esa formación ofrece. */
    public static ParticipacionPrograma inscribirPersonalSinActivar(UserId participanteId, Clock clock,
                                                                    Formacion formacion, int duracionDias) {
        return pendienteDeElegirDiaUno(participanteId, clock, formacion, duracionDias);
    }

    private static ParticipacionPrograma pendienteDeElegirDiaUno(UserId participanteId, Clock clock,
                                                                 Formacion formacion, int duracionDias) {
        Objects.requireNonNull(participanteId, "participanteId es obligatorio");
        Objects.requireNonNull(formacion, "formacion es obligatoria");
        Instant now = clock.now();
        return new ParticipacionPrograma(participanteId, null, null, 0, FasePrograma.initial(),
                hoyDelParticipante(clock).plusDays(1), null, ZONA_POR_DEFECTO, false, 0, now, now, null,
                null, null, null, 0, formacion, DuracionDelPrograma.validar(duracionDias));
    }

    /** El día en que vive la cuenta de prueba de «ver como» con rol aprendiz (D-273): a mitad del programa. */
    public static final int DIA_DE_LA_CUENTA_DE_PRUEBA = 45;
    /** Fuera de este tramo, la cuenta de prueba se vuelve a poner en {@link #DIA_DE_LA_CUENTA_DE_PRUEBA}. */
    private static final int PRIMER_DIA_A_MITAD = 30;
    private static final int ULTIMO_DIA_A_MITAD = 60;

    /**
     * El programa de la cuenta de prueba de «ver como» con rol aprendiz (spec 002, fase 2, US5; D-273): activo y
     * viviendo hoy el {@link #DIA_DE_LA_CUENTA_DE_PRUEBA} (fase y fechas coherentes, sin ajuste), así la vista se parece a
     * la de un aprendiz a mitad del programa. El día se DERIVA de la fecha de inicio, como el de cualquiera: no se fija a
     * mano con {@link #fijarDia}, que dejaría un ajuste negativo y el día 1 del semáforo en la fecha de hoy.
     *
     * <p>Conserva el grupo y el mentor que ya tuviera la fila ({@code anterior}): el grupo de prueba los sincroniza aparte.
     */
    public static ParticipacionPrograma aMitadDelProgramaParaCuentaDePrueba(UserId participanteId,
                                                                           ParticipacionPrograma anterior,
                                                                           Clock clock) {
        Objects.requireNonNull(participanteId, "participanteId es obligatorio");
        Instant now = clock.now();
        LocalDate hoy = hoyDelParticipante(clock);
        int dia = DIA_DE_LA_CUENTA_DE_PRUEBA;
        return new ParticipacionPrograma(participanteId, anterior == null ? null : anterior.mentorId,
                anterior == null ? null : anterior.celulaId, dia, FasePrograma.paraDiaPrograma(dia),
                hoy.minusDays(dia - 1L), now, ZONA_POR_DEFECTO, false, 0,
                anterior == null ? now : anterior.creadoEn, now, null, null, null, hoy, 0,
                anterior == null ? Formacion.POR_DEFECTO : anterior.formacion,
                anterior == null ? DURACION_PROGRAMA_DIAS : anterior.duracionDias);
    }

    /**
     * Si la cuenta de prueba sigue «a mitad del programa» (entre el día 30 y el 60, activa y sin graduarse). El reloj la
     * sigue avanzando como a cualquiera; cuando sale de ese tramo, «ver como» la vuelve a poner en el día 45.
     */
    public boolean sigueAMitadDelPrograma(Clock clock) {
        if (!estaActivado() || programaCompletado || diasAjuste != 0) {
            return false;
        }
        int dia = diaVigente(clock);
        return dia >= PRIMER_DIA_A_MITAD && dia <= ULTIMO_DIA_A_MITAD;
    }

    /** Firma historica (12 campos, sin tipoMeta/nombreRetoPersonal/programaCompletadoEn): se
     * conserva para no obligar a los llamadores existentes a agregar 3 campos que la
     * mayoria no necesita rehidratar. */
    public static ParticipacionPrograma rehydrate(UserId participanteId, UserId mentorId, UUID celulaId,
                                                   int diaPrograma, FasePrograma fase, LocalDate fechaInicio,
                                                   Instant programaActivadoEn, ZoneId timezone,
                                                   boolean programaCompletado, int diaPostPrograma, Instant creadoEn,
                                                   Instant actualizadoEn) {
        return rehydrate(participanteId, mentorId, celulaId, diaPrograma, fase, fechaInicio, programaActivadoEn,
                timezone, programaCompletado, diaPostPrograma, creadoEn, actualizadoEn, null, null, null);
    }

    /** Firma intermedia (15 campos, sin `diaProgramaAvanzadoEl`): se conserva por el
     * mismo motivo que la de 12 campos — no obligar a los llamadores existentes
     * (varios tests) a agregar un campo que no rehidratan. */
    public static ParticipacionPrograma rehydrate(UserId participanteId, UserId mentorId, UUID celulaId,
                                                   int diaPrograma, FasePrograma fase, LocalDate fechaInicio,
                                                   Instant programaActivadoEn, ZoneId timezone,
                                                   boolean programaCompletado, int diaPostPrograma, Instant creadoEn,
                                                   Instant actualizadoEn, TipoMeta tipoMeta,
                                                   String nombreRetoPersonal, Instant programaCompletadoEn) {
        return rehydrate(participanteId, mentorId, celulaId, diaPrograma, fase, fechaInicio, programaActivadoEn,
                timezone, programaCompletado, diaPostPrograma, creadoEn, actualizadoEn, tipoMeta,
                nombreRetoPersonal, programaCompletadoEn, null);
    }

    /** Firma de 16 campos (sin `diasAjuste`): se conserva por el mismo motivo que las
     * anteriores — no obligar a los llamadores existentes a agregar un campo que no
     * rehidratan. Un participante sin ajuste registrado es un participante con ajuste 0. */
    public static ParticipacionPrograma rehydrate(UserId participanteId, UserId mentorId, UUID celulaId,
                                                   int diaPrograma, FasePrograma fase, LocalDate fechaInicio,
                                                   Instant programaActivadoEn, ZoneId timezone,
                                                   boolean programaCompletado, int diaPostPrograma, Instant creadoEn,
                                                   Instant actualizadoEn, TipoMeta tipoMeta,
                                                   String nombreRetoPersonal, Instant programaCompletadoEn,
                                                   LocalDate diaProgramaAvanzadoEl) {
        return rehydrate(participanteId, mentorId, celulaId, diaPrograma, fase, fechaInicio, programaActivadoEn,
                timezone, programaCompletado, diaPostPrograma, creadoEn, actualizadoEn, tipoMeta,
                nombreRetoPersonal, programaCompletadoEn, diaProgramaAvanzadoEl, 0);
    }

    /** Firma de 17 campos (sin formación ni duración): una fila anterior a las formaciones es de la Escuela y dura 90 días. */
    public static ParticipacionPrograma rehydrate(UserId participanteId, UserId mentorId, UUID celulaId,
                                                   int diaPrograma, FasePrograma fase, LocalDate fechaInicio,
                                                   Instant programaActivadoEn, ZoneId timezone,
                                                   boolean programaCompletado, int diaPostPrograma, Instant creadoEn,
                                                   Instant actualizadoEn, TipoMeta tipoMeta,
                                                   String nombreRetoPersonal, Instant programaCompletadoEn,
                                                   LocalDate diaProgramaAvanzadoEl, int diasAjuste) {
        return rehydrate(participanteId, mentorId, celulaId, diaPrograma, fase, fechaInicio, programaActivadoEn,
                timezone, programaCompletado, diaPostPrograma, creadoEn, actualizadoEn, tipoMeta,
                nombreRetoPersonal, programaCompletadoEn, diaProgramaAvanzadoEl, diasAjuste,
                Formacion.POR_DEFECTO, DURACION_PROGRAMA_DIAS);
    }

    /** Solo para el adaptador de persistencia: reconstruye una fila ya existente. */
    public static ParticipacionPrograma rehydrate(UserId participanteId, UserId mentorId, UUID celulaId,
                                                   int diaPrograma, FasePrograma fase, LocalDate fechaInicio,
                                                   Instant programaActivadoEn, ZoneId timezone,
                                                   boolean programaCompletado, int diaPostPrograma, Instant creadoEn,
                                                   Instant actualizadoEn, TipoMeta tipoMeta,
                                                   String nombreRetoPersonal, Instant programaCompletadoEn,
                                                   LocalDate diaProgramaAvanzadoEl, int diasAjuste,
                                                   Formacion formacion, int duracionDias) {
        return new ParticipacionPrograma(participanteId, mentorId, celulaId, diaPrograma, fase, fechaInicio,
                programaActivadoEn, timezone, programaCompletado, diaPostPrograma, creadoEn, actualizadoEn,
                tipoMeta, nombreRetoPersonal, programaCompletadoEn, diaProgramaAvanzadoEl, diasAjuste,
                formacion, duracionDias);
    }

    /**
     * `fecha_inicio + 90 + dias_ajuste_programa`. Corre hacia adelante cuando a un
     * participante se le devolvieron dias (V20): si viajo una semana y se lo retrocedio,
     * sus 90 dias de programa terminan una semana mas tarde — que es justamente el punto
     * de retrocederlo. NO coincide con la columna generada `fecha_graduacion_esperada`
     * del baseline, que ignora el ajuste; manda este metodo.
     */
    public LocalDate fechaGraduacionEsperada() {
        return fechaInicio.plusDays(duracionDias + (long) diasAjuste);
    }

    /**
     * Primera fecha local con día de programa ≥ 1 (D-168: el semáforo del aprendiz mide del día 1
     * al 90). Si se lo retrocedió, el ajuste corre el día 1 hacia adelante; si se lo adelantó, el
     * primer día contado cae en la propia fecha de inicio (los días salteados nunca existieron).
     *
     * @return {@code null} si el programa no está activado
     */
    public LocalDate primeraFechaDelPrograma() {
        if (!estaActivado() || fechaInicio == null) {
            return null;
        }
        return fechaInicio.plusDays(Math.max(0, diasAjuste));
    }

    /**
     * Fecha local del día 90: la graduación esperada menos un día. Sale de
     * {@link #fechaGraduacionEsperada()} para que la cuenta con el ajuste siga en un solo lugar.
     *
     * @return {@code null} si el programa no está activado
     */
    public LocalDate ultimaFechaDelPrograma() {
        if (!estaActivado() || fechaInicio == null) {
            return null;
        }
        return fechaGraduacionEsperada().minusDays(1);
    }

    /**
     * <b>La cuenta que define el reloj del programa</b> (V20). Dia 1 es
     * {@link #fechaInicio}; de ahi en adelante son dias de calendario EN LA ZONA DEL
     * PARTICIPANTE, menos los que no cuentan ({@link #diasAjuste}), acotado a [0, 90].
     *
     * <p>Devuelve 0 mientras el reloj no arranco: nadie eligio su Dia 1
     * ({@link #estaActivado()} falso) o la fecha elegida todavia no llego.
     *
     * <p>Es una funcion pura de (fechaInicio, hoy, diasAjuste) — no mira el estado
     * actual de {@link #diaPrograma}. Esa es toda la diferencia con el modelo viejo, que
     * incrementaba: una cuenta no se puede "atrasar" por una corrida que no ocurrio.
     */
    public int diaProgramaDerivado(LocalDate hoyEnZonaParticipante) {
        return diaProgramaDerivado(fechaInicio, hoyEnZonaParticipante, diasAjuste, estaActivado(), duracionDias);
    }

    /**
     * La MISMA cuenta que {@link #diaProgramaDerivado(LocalDate)} pero sobre datos sueltos,
     * para el camino de LECTURA (A-1, 2026-09-08): los consumidores leen
     * `participantes_programa` por proyeccion (`users.api.ParticipacionPrograma`) y no
     * cargan este agregado, asi que sin esto no tenian forma de derivar y se quedaban con la
     * columna materializada.
     *
     * <p><b>Por que existe y no se copio la formula en el adaptador:</b> el dia es una regla
     * de negocio, y este repo ya pago el precio de tenerla en dos lugares — la columna
     * generada `fecha_graduacion_esperada` (V22) se desincronizo en cuanto aparecio
     * {@link #diasAjuste}. Una sola cuenta, dos llamadores.
     */
    public static int diaProgramaDerivado(LocalDate fechaInicio, LocalDate hoyEnZonaParticipante,
                                          int diasAjuste, boolean activado) {
        return diaProgramaDerivado(fechaInicio, hoyEnZonaParticipante, diasAjuste, activado, DURACION_PROGRAMA_DIAS);
    }

    /**
     * La misma cuenta, acotada a la duración PROPIA de la persona ({@code duracionDias}: 90 o 365, spec 022) en vez de a un 90 escrito de antemano.
     */
    public static int diaProgramaDerivado(LocalDate fechaInicio, LocalDate hoyEnZonaParticipante,
                                          int diasAjuste, boolean activado, int duracionDias) {
        Objects.requireNonNull(hoyEnZonaParticipante, "hoyEnZonaParticipante es obligatorio");
        if (!activado || fechaInicio == null || fechaInicio.isAfter(hoyEnZonaParticipante)) {
            return 0;
        }
        long transcurridos = ChronoUnit.DAYS.between(fechaInicio, hoyEnZonaParticipante) + 1;
        return (int) Math.clamp(transcurridos - diasAjuste, 0, duracionDias);
    }

    /**
     * El dia que el participante esta viviendo AHORA, aunque el barrido todavia no lo haya
     * materializado: el derivado de las fechas si su reloj ya arranco, y si no, el guardado
     * (mismo criterio que la proyeccion de lectura, {@code ConsultarResumenParticipacion...}).
     *
     * <p>Existe por E-319: la bitacora de {@link #fijarDia} anotaba como "dia anterior" la
     * columna {@link #diaPrograma}, que entre la medianoche local y el barrido de las :05 (o
     * durante una caida del backend) sigue en el dia de AYER — el panel mostraba 26, el admin
     * lo movia, y la bitacora decia que lo habia movido desde el 25.
     */
    public int diaVigente(Clock clock) {
        LocalDate hoy = hoyEnMiZona(clock);
        if (!estaActivado() || fechaInicio.isAfter(hoy)) {
            return diaPrograma;
        }
        return diaProgramaDerivado(hoy);
    }

    /**
     * Ajuste operativo de un ADMIN/ALCHEMIST (panel admin de aprendices, gap #7 de
     * docs/historial/PLAN_INTEGRACION_FRONTEND.md): "este aprendiz viajo dos semanas, devolvelo al
     * dia 34".
     *
     * <p><b>Que cambio en V20:</b> ya no escribe {@link #diaPrograma} a mano — eso era
     * incoherente con el modelo derivado (la proxima sincronizacion lo hubiera pisado, y
     * ademas dejaba {@link #fechaInicio} contando una historia distinta a la del dia).
     * Escribe {@link #diasAjuste}, el corrimiento que hace que HOY caiga en
     * {@code nuevoDia}, y despues materializa el dia. Efectos que salen gratis de
     * hacerlo asi: el ajuste PERSISTE (manana el reloj sigue desde el dia 35, no vuelve
     * de un salto al dia real), la graduacion se corre sola, y el ajuste queda registrado
     * y auditable en vez de perderse dentro de un contador.
     *
     * <p><b>Rango 1..89 (D-194, decision del dueño 2026-09-26).</b> Antes aceptaba 0..90. El 90
     * graduaba en el barrido siguiente y ya no se deshacia (graduar no se hace por esta via), y el
     * 0 dejaba a alguien en curso un dia entero en "dia 0". Los dos se rechazan.
     *
     * <p><b>Antes del Dia 1 se rechaza (D-195).</b> Sin reloj arrancado (no activado, o
     * {@link #fechaInicio} todavia en el futuro EN SU ZONA) no hay cuenta de la que derivar un
     * ajuste: antes se escribia el dia sin el ajuste, el endpoint respondia 204, la bitacora
     * registraba el cambio y al llegar el Dia 1 el barrido lo devolvia a 1 sin aviso.
     *
     * <p>Retroceder NO borra nada: los habitos, evidencias y puntajes ya ganados quedan
     * como estan (viven en otras tablas, con su propia fecha). Se retoma el conteo, no se
     * reescribe la historia.
     *
     * @throws IllegalArgumentException si {@code nuevoDia} no esta en 1..89 (400)
     * @throws IllegalStateException si la persona todavia no empezo su Dia 1 (409)
     */
    public void fijarDia(int nuevoDia, Clock clock) {
        int ultimoAjustable = duracionDias - 1;
        if (nuevoDia < PRIMER_DIA_AJUSTABLE || nuevoDia > ultimoAjustable) {
            throw new IllegalArgumentException("El día del programa se puede fijar entre " + PRIMER_DIA_AJUSTABLE
                    + " y " + ultimoAjustable + " (el " + duracionDias + " gradua y no se fija a mano), recibido: " + nuevoDia);
        }
        LocalDate hoy = hoyEnMiZona(clock);
        if (!estaActivado() || fechaInicio.isAfter(hoy)) {
            throw new IllegalStateException(TODAVIA_NO_EMPEZO);
        }
        long transcurridos = ChronoUnit.DAYS.between(fechaInicio, hoy) + 1;
        this.diasAjuste = (int) (transcurridos - nuevoDia);
        this.diaPrograma = nuevoDia;
        // D-67: la fase SIEMPRE se deriva del dia, nunca se deja "colgada" del valor
        // anterior — este ajuste manual es justo la via que dejaba una fase vieja
        // conviviendo con un dia nuevo (el bug real de docs/MODULO_PHASECONTRACTS.md §0.2).
        this.fase = FasePrograma.paraDiaPrograma(nuevoDia, duracionDias);
        this.actualizadoEn = clock.now();
    }

    /**
     * Cambia cuánto dura el programa de alguien (spec 025, 025-2 A). <b>Conserva su día</b>: lo derivado de las fechas no se toca y solo se mueve el
     * último; la fase se recalcula porque sus cortes se estiran con la duración. No se puede si ya terminó (la graduación ya ocurrió) ni bajar la
     * duración hasta o por debajo del día en que va (se graduaría en el acto o el CHECK de la base lo rechazaría).
     *
     * @throws IllegalStateException (409) si ya tiene esa duración, ya terminó, o su día actual no cabe en la nueva
     */
    public void cambiarDuracion(int nueva, Clock clock) {
        DuracionDelPrograma.validar(nueva);
        if (nueva == duracionDias) {
            throw new IllegalStateException("Esta persona ya tiene un programa de " + DuracionDelPrograma.etiqueta(nueva) + ".");
        }
        if (programaCompletado) {
            throw new IllegalStateException("Esta persona ya terminó su programa: su duración no se puede cambiar.");
        }
        int dia = diaVigente(clock);
        if (nueva <= dia) {
            throw new IllegalStateException("Esta persona va en el día " + dia + ": un programa de " + DuracionDelPrograma.etiqueta(nueva)
                    + " termina antes. Elige una duración mayor al día en que va.");
        }
        this.duracionDias = nueva;
        this.fase = FasePrograma.paraDiaPrograma(dia, nueva);
        this.actualizadoEn = clock.now();
    }

    /**
     * Activa el programa: el Dia 1 es SIEMPRE MAÑANA en la zona de la persona ({@link #timezone}, nunca UTC ni la del
     * servidor). La persona ya no elige la fecha (spec 036, D-309, cambio de gerencia del 2026-11-02: «ahora iniciara al
     * dia siguiente: el usuario no podra elegir»). Antes —D-66, D-84— elegia entre mañana, +2 y +3, y nunca hoy.
     *
     * <p>Nunca hoy, por la misma razon de siempre: el reloj del programa avanza a medianoche, asi que firmar Terminos de
     * tarde y empezar "hoy" dejaria un Dia 1 de pocas horas, sin tiempo de completar los habitos de esa jornada. Como la
     * fecha nunca es hoy, {@code diaPrograma} jamas se adelanta en el acto: queda en 0 hasta que
     * {@link #sincronizarDiaDelPrograma} (barrido del reloj) detecte que llego el dia.
     *
     * <p>{@code fechaPedida} es opcional. Ausente significa "mañana". Si viene, tiene que SER mañana: es la fecha que la
     * persona vio en pantalla, y si ya no lo es (dejo la pantalla abierta pasada la medianoche, o un APK anterior guardo
     * sus fechas) se rechaza con {@link IllegalArgumentException} (400) en vez de activar con un dia distinto al que vio
     * o de ignorarla en silencio: la app vuelve a leer la fecha y se la muestra de nuevo.
     *
     * <p>Idempotencia (distincion tecnica, no de negocio): reintentar sin fecha, o con la MISMA fecha que ya esta
     * activada, es un no-op silencioso (200) — un timeout de red no puede convertirse en un error. Reactivar con una
     * fecha DISTINTA es {@link IllegalStateException} (409): eso si reescribiria la historia del programa. Quien activo
     * antes de este cambio con +2 o +3 conserva su fecha.
     */
    public void activarPrograma(LocalDate fechaPedida, Clock clock) {
        if (estaActivado()) {
            if (fechaPedida == null || fechaPedida.equals(fechaInicio)) {
                return; // mismo pedido de nuevo (ej. reintento de red): no-op
            }
            throw new IllegalStateException(
                    "El programa ya fue activado el " + programaActivadoEn + ", no se puede reactivar");
        }
        LocalDate manana = inicioAlActivar(clock);
        if (fechaPedida != null && !fechaPedida.equals(manana)) {
            throw new IllegalArgumentException("El programa empieza siempre mañana (" + manana + ", tu zona: "
                    + timezone + "), recibida: " + fechaPedida);
        }
        this.fechaInicio = manana;
        this.programaActivadoEn = clock.now();
        this.actualizadoEn = clock.now();
    }

    /**
     * El Dia 1 de quien activa ahora: mañana en SU zona. Es la unica regla; {@link #activarPrograma} la aplica y
     * {@link #opcionesDeActivacion} la ofrece a la app.
     */
    public LocalDate inicioAlActivar(Clock clock) {
        return hoyEnMiZona(clock).plusDays(1);
    }

    /**
     * Las fechas que {@link #activarPrograma} acepta ahora mismo: UNA, mañana en la zona del participante (spec 036; antes
     * eran tres). Sigue siendo una lista para que {@code GET /onboarding/activate-program} conserve su forma
     * ({@code validStartDates}): el APK anterior, que dibuja la lista, ve una sola opcion y sigue funcionando, y la app
     * nueva usa la primera. "Quien manda es el servidor" (`inicioPrograma.ts` del cliente movil).
     */
    public List<LocalDate> opcionesDeActivacion(Clock clock) {
        return List.of(inicioAlActivar(clock));
    }

    /**
     * El inicio de su programa tal como se le muestra en «Mi aceptación» (spec 039): la fecha que ya tiene si activó, o la que tendrá al activar (mañana en SU zona,
     * la misma que ofrece {@link #opcionesDeActivacion}). Así las fechas del acuerdo y las de «Tu programa empieza mañana» salen de una sola cuenta.
     */
    public LocalDate inicioQueSeMuestra(Clock clock) {
        return estaActivado() ? fechaInicio : inicioAlActivar(clock);
    }

    /**
     * El último día de su programa tal como se le muestra en «Mi aceptación» (spec 039): con el programa activado, {@link #ultimaFechaDelPrograma()} (con el ajuste
     * de días si lo hubo); sin activar, el inicio de mañana más la duración de SU programa menos un día. Nunca un 90 escrito a mano: 90 días, 3 meses (90) o 1 año (365).
     */
    public LocalDate finQueSeMuestra(Clock clock) {
        return estaActivado() ? ultimaFechaDelPrograma() : inicioAlActivar(clock).plusDays(duracionDias - 1L);
    }

    /**
     * Materializa {@link #diaProgramaDerivado(LocalDate)} en el agregado — lo que corre
     * el barrido del reloj (V20; antes {@code avanzarDiaDelPrograma}, incremental).
     * {@code hoyEnZonaParticipante} lo calcula el llamador
     * ({@code clock.now().atZone(timezone).toLocalDate()}) porque es el mismo dato que
     * {@link #diaProgramaAvanzadoEl} — pasarlo en vez de recalcularlo aca adentro evita
     * que dominio y aplicacion puedan discrepar en la zona usada.
     *
     * <p>Devuelve {@code true} SOLO si algo cambio, para que el barrido guarde unicamente
     * las filas que lo necesitan: el reloj corre cada hora (ver
     * {@code AvanzarDiaProgramaScheduler}, que debe alcanzar la medianoche local de
     * cualquier zona) y sin este filtro serian 24 UPDATE diarios por participante.
     *
     * <p>No toca nada mientras el reloj no arranco: nadie eligio su Dia 1
     * ({@link #estaActivado()} falso) o la fecha elegida todavia no llego. Ese caso se
     * distingue a proposito de "derivado = 0": un participante pre-activacion conserva
     * el dia guardado. (Decia "el dia que un admin le haya fijado a mano": desde D-195
     * {@link #fijarDia} rechaza ese caso, asi que lo guardado es el 0 del alta.)
     */
    public boolean sincronizarDiaDelPrograma(LocalDate hoyEnZonaParticipante, Clock clock) {
        Objects.requireNonNull(hoyEnZonaParticipante, "hoyEnZonaParticipante es obligatorio");
        if (!estaActivado() || fechaInicio.isAfter(hoyEnZonaParticipante)) {
            return false;
        }
        int derivado = diaProgramaDerivado(hoyEnZonaParticipante);
        boolean graduo = graduarSiLlegoAlUltimoDia(derivado, clock);
        if (derivado == diaPrograma && hoyEnZonaParticipante.equals(diaProgramaAvanzadoEl)) {
            return graduo;
        }
        this.diaPrograma = derivado;
        this.diaProgramaAvanzadoEl = hoyEnZonaParticipante;
        this.fase = FasePrograma.paraDiaPrograma(derivado, duracionDias);
        this.actualizadoEn = clock.now();
        return true;
    }

    /**
     * <b>La graduacion</b> — reglas confirmadas por el dueño del proyecto el 2026-09-14
     * (docs/historial/FEATURE_POST_PROGRAM.md): se gradua <b>al llegar al dia 90, sin condiciones</b>
     * (no se miran habitos cumplidos, ni puntos, ni firmas de fase), {@link #diaPostPrograma}
     * queda en <b>0</b>, y los habitos <b>se le siguen generando</b> — nada del barrido de
     * `habits` mira esta bandera, y el padron del reloj se pagina por `programa_activado_en`,
     * no por `programa_completado`.
     *
     * <p><b>Derivada, no incrementada</b> (regla 02 §2). La condicion es el dia DERIVADO de las
     * fechas, no un evento que haya que cazar el dia exacto: si el barrido no corrio el dia 90,
     * el derivado del dia 95 sigue siendo 90 —viene acotado— y la primera corrida que ocurra
     * gradua igual. Una graduacion no se pierde por una noche con el backend caido. Y como solo
     * escribe mientras {@code programaCompletado} sea falso, correr el barrido cada hora durante
     * 90 dias deja exactamente una escritura.
     *
     * <p><b>No se des-gradua.</b> Un retroceso posterior ({@link #fijarDia}, que puede dejar el
     * dia derivado por debajo de 90) NO borra la graduacion: {@code programaCompletadoEn} es la
     * fecha en que algo paso, no un calculo. La regla confirmada dice cuando se gradua y no
     * contempla revertirlo; inventar la vuelta atras seria inventar una regla de negocio.
     *
     * @return {@code true} solo si esta llamada marco la graduacion. El barrido lo necesita para
     *         guardar la fila aunque el dia ya estuviera en 90 desde antes — que es justamente el
     *         caso de las filas de hoy, con dia 90 y la bandera en falso porque nadie la escribia.
     */
    private boolean graduarSiLlegoAlUltimoDia(int diaDerivado, Clock clock) {
        if (programaCompletado || diaDerivado < duracionDias) {
            return false;
        }
        this.programaCompletado = true;
        this.programaCompletadoEn = clock.now();
        this.diaPostPrograma = 0;
        this.actualizadoEn = clock.now();
        return true;
    }

    private LocalDate hoyEnMiZona(Clock clock) {
        return clock.now().atZone(timezone).toLocalDate();
    }

    public void asignarMentor(UserId nuevoMentorId, Clock clock) {
        this.mentorId = Objects.requireNonNull(nuevoMentorId, "mentorId es obligatorio");
        this.actualizadoEn = clock.now();
    }

    /**
     * Contraparte de {@link #asignarMentor} que SI admite {@code null}, para el traslado y la
     * rotacion: un grupo puede quedar sin mentor y cubierto por soporte, y en ese caso el
     * puntero tiene que quedar vacio. Dejar el mentor anterior seria peor que no tener
     * ninguno — es el valor que decide quien puede leer la evidencia de este participante.
     */
    public void sincronizarMentor(UserId nuevoMentorId, Clock clock) {
        this.mentorId = nuevoMentorId;
        this.actualizadoEn = clock.now();
    }

    /**
     * Panel admin de celulas (gap #25, docs/historial/PLAN_INTEGRACION_FRONTEND.md §5). `users` es
     * dueño de la columna `participantes_programa.celula_id`, pero NO de la existencia de
     * la celula misma (eso vive en `community.domain.model.celula.Celula`, otro modulo) —
     * por eso este metodo no valida el UUID contra nada, solo escribe el valor que el
     * llamador (que ya validó la celula en su propio modulo) le pasa. Mismo criterio de
     * dos metodos separados (asignar/quitar) que {@code Celula.asignarMentor}/{@code
     * quitarMentor} en `community`.
     */
    public void asignarCelula(UUID nuevaCelulaId, Clock clock) {
        this.celulaId = Objects.requireNonNull(nuevaCelulaId, "celulaId es obligatorio");
        this.actualizadoEn = clock.now();
    }

    /** Contraparte de {@link #asignarCelula} — saca al participante de su celula actual. */
    public void quitarCelula(Clock clock) {
        this.celulaId = null;
        this.actualizadoEn = clock.now();
    }

    public boolean estaActivado() {
        return programaActivadoEn != null;
    }

    /**
     * Pasa a la persona a otra formación con la duración que esa formación le ofrece (spec 022, Q1-A): la participación EMPIEZA DE CERO.
     * Queda como la de un aprendiz recién aprobado —día 0, reloj pausado hasta que elija su nuevo Día 1, fase inicial, sin grupo ni mentor,
     * sin ajuste de días y sin graduación— y su {@code fechaInicio} vuelve a ser provisional (mañana en su zona, igual que en el alta).
     *
     * <p>No borra nada fuera de este agregado: los registros de hábito, evidencias y publicaciones siguen donde estaban, y la foto de lo que
     * fue la guarda quien traslada ({@code participaciones_anteriores}) ANTES de llamar a este método. Las reglas de cuándo se puede trasladar
     * son de {@link com.renaser.os.users.domain.model.formacion.ReglasDeTraslado}, no de este método.
     */
    public void trasladarA(Formacion destino, int duracion, Clock clock) {
        this.formacion = Objects.requireNonNull(destino, "destino es obligatorio");
        this.duracionDias = DuracionDelPrograma.validar(duracion);
        this.diaPrograma = 0;
        this.fase = FasePrograma.initial();
        this.mentorId = null;
        this.celulaId = null;
        this.programaActivadoEn = null;
        this.programaCompletado = false;
        this.programaCompletadoEn = null;
        this.diaPostPrograma = 0;
        this.diasAjuste = 0;
        this.diaProgramaAvanzadoEl = null;
        this.fechaInicio = hoyEnMiZona(clock).plusDays(1);
        this.actualizadoEn = clock.now();
    }

    /**
     * U-05 (CLAUDE.MD §5.3.3, `UpdateTraineeProfileUseCase`): el unico campo de este
     * agregado que el propio participante edita directamente. {@code null} no borra el
     * valor — el comando de aplicacion ya filtra "no cambiar" antes de llegar aca (mismo
     * criterio que {@code User.rename}, nunca se llama con null desde el caso de uso).
     */
    public void renombrarRetoPersonal(String nuevoNombre, Clock clock) {
        this.nombreRetoPersonal = nuevoNombre;
        this.actualizadoEn = clock.now();
    }

    @Override
    public String toString() {
        return "ParticipacionPrograma[" + participanteId + ", dia=" + diaPrograma + ", ajuste=" + diasAjuste
                + ", " + fase + "]";
    }
}
