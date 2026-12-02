package com.renaser.os.users.domain.model.participante;

import com.renaser.os.shared.domain.FixedClock;
import com.renaser.os.shared.domain.Formacion;
import com.renaser.os.shared.domain.UserId;
import com.renaser.os.users.api.FasePrograma;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ParticipacionProgramaTest {

    private static final FixedClock CLOCK = FixedClock.at(Instant.parse("2026-08-24T10:00:00Z"));

    // spec 036 FR-007
    @Test
    void activarSeguimientoPersonalArrancaEnDiaUnoFaseInicialYZonaPorDefecto() {
        UserId participanteId = UserId.of(UUID.randomUUID());

        ParticipacionPrograma p = ParticipacionPrograma.activarSeguimientoPersonal(participanteId, CLOCK);

        assertThat(p.diaPrograma()).isEqualTo(1);
        assertThat(p.fase()).isEqualTo(FasePrograma.PHASE_1_REBIRTH);
        assertThat(p.timezone()).isEqualTo(ZoneId.of("America/Lima"));
        assertThat(p.fechaInicio()).isEqualTo(CLOCK.today());
        assertThat(p.mentorId()).isNull();
        assertThat(p.celulaId()).isNull();
        assertThat(p.estaActivado()).isTrue();
        assertThat(p.programaCompletado()).isFalse();
    }

    @Test
    void activarSeguimientoPersonalRechazaParticipanteIdNulo() {
        assertThatThrownBy(() -> ParticipacionPrograma.activarSeguimientoPersonal(null, CLOCK))
                .isInstanceOf(NullPointerException.class);
    }

    // --- inscribirTraineeAprobado: la fecha PROVISIONAL del alta (E-336) ---------

    /**
     * El caso del e2e del 26/09 (E-336): aprobada a las 23:21 de Lima, que son las 04:21 UTC del 27.
     * La fecha que queda es MAÑANA EN LIMA (26 + 1 = 27), no la del servidor mas uno (28), que es lo
     * que hacia el alta antes de fb8eafd8 con {@code clock.today()}. Que coincida con la fecha UTC de
     * ese instante es casualidad de la hora: el test de abajo lo separa. Regla 03: el reloj en la
     * madrugada UTC, donde Lima todavia es la vispera.
     */
    @Test
    void alAprobarDeNocheEnLimaLaFechaProvisionalEsMananaEnLimaYNoEnElServidor() {
        FixedClock madrugadaUtc = FixedClock.at(Instant.parse("2026-09-27T04:21:00Z"));

        ParticipacionPrograma p = ParticipacionPrograma.inscribirTraineeAprobado(UserId.of(UUID.randomUUID()),
                madrugadaUtc);

        assertThat(p.fechaInicio()).isEqualTo(LocalDate.of(2026, 9, 27));
        assertThat(p.estaActivado()).as("es provisional: activarPrograma la pisa con el Dia 1 elegido").isFalse();
        assertThat(p.diaPrograma()).isZero();
    }

    /** De dia la fecha UTC y la de Lima coinciden: sigue siendo mañana (27), no la fecha UTC (26). */
    @Test
    void alAprobarDeDiaLaFechaProvisionalEsMananaYNoLaFechaUtc() {
        FixedClock mediodiaEnLima = FixedClock.at(Instant.parse("2026-09-26T17:00:00Z"));

        ParticipacionPrograma p = ParticipacionPrograma.inscribirTraineeAprobado(UserId.of(UUID.randomUUID()),
                mediodiaEnLima);

        assertThat(p.fechaInicio()).isEqualTo(LocalDate.of(2026, 9, 27));
    }

    @Test
    void fechaGraduacionEsperadaEsFechaInicioMasNoventaDias() {
        ParticipacionPrograma p = ParticipacionPrograma.activarSeguimientoPersonal(UserId.of(UUID.randomUUID()), CLOCK);

        assertThat(p.fechaGraduacionEsperada()).isEqualTo(CLOCK.today().plusDays(90));
    }

    // --- diaProgramaDerivado: la cuenta que define el reloj (V20) ---------

    @Test
    void diaProgramaDerivadoCuentaElDiaDeInicioComoDiaUno() {
        ParticipacionPrograma p = ParticipacionPrograma.activarSeguimientoPersonal(UserId.of(UUID.randomUUID()), CLOCK);

        assertThat(p.diaProgramaDerivado(CLOCK.today())).isEqualTo(1);
        assertThat(p.diaProgramaDerivado(CLOCK.today().plusDays(1))).isEqualTo(2);
        assertThat(p.diaProgramaDerivado(CLOCK.today().plusDays(89))).isEqualTo(90);
    }

    @Test
    void diaProgramaDerivadoNuncaSuperaNoventa() {
        ParticipacionPrograma p = ParticipacionPrograma.activarSeguimientoPersonal(UserId.of(UUID.randomUUID()), CLOCK);

        assertThat(p.diaProgramaDerivado(CLOCK.today().plusDays(500))).isEqualTo(90);
    }

    @Test
    void diaProgramaDerivadoEsCeroMientrasElRelojNoArranco() {
        ParticipacionPrograma pausado = traineePausado();
        assertThat(pausado.diaProgramaDerivado(CLOCK.today())).isZero();

        ParticipacionPrograma activadoParaDespues = traineePausado();
        activadoParaDespues.activarPrograma(null, CLOCK);
        assertThat(activadoParaDespues.diaProgramaDerivado(CLOCK.today())).isZero();
    }

    @Test
    void diaProgramaDerivadoDescuentaLosDiasDeAjuste() {
        ParticipacionPrograma p = ParticipacionPrograma.activarSeguimientoPersonal(UserId.of(UUID.randomUUID()), CLOCK);
        // dia 40 de calendario, se lo devuelve al 34: 6 dias que no cuentan (viajo una semana)
        p.fijarDia(34, FixedClock.at(CLOCK.now().plusSeconds(39L * 86400)));

        assertThat(p.diasAjuste()).isEqualTo(6);
        assertThat(p.diaProgramaDerivado(CLOCK.today().plusDays(39))).isEqualTo(34);
        assertThat(p.diaProgramaDerivado(CLOCK.today().plusDays(40))).isEqualTo(35);
    }

    // ─── fijarDia (panel admin de aprendices, gap #7) ──────────────────────

    @Test
    void fijarDiaEstableceElDiaExactoYActualizaTimestamp() {
        ParticipacionPrograma p = ParticipacionPrograma.activarSeguimientoPersonal(UserId.of(UUID.randomUUID()), CLOCK);
        FixedClock later = FixedClock.at(CLOCK.now().plusSeconds(60));

        p.fijarDia(45, later);

        assertThat(p.diaPrograma()).isEqualTo(45);
        assertThat(p.actualizadoEn()).isEqualTo(later.now());
    }

    /** D-194: el 0 ya no se fija a mano (antes: {@code fijarDiaAceptaElPisoCero}). */
    @Test
    void fijarDiaRechazaElCero() {
        ParticipacionPrograma p = ParticipacionPrograma.activarSeguimientoPersonal(UserId.of(UUID.randomUUID()), CLOCK);

        assertThatThrownBy(() -> p.fijarDia(0, CLOCK)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("entre 1 y 89");
        assertThat(p.diaPrograma()).isEqualTo(1);
        assertThat(p.diasAjuste()).isZero();
    }

    /** D-194: el 90 gradua y no se fija a mano (antes: {@code fijarDiaAceptaElTopeNoventa}). */
    @Test
    void fijarDiaRechazaElNoventa() {
        ParticipacionPrograma p = ParticipacionPrograma.activarSeguimientoPersonal(UserId.of(UUID.randomUUID()), CLOCK);

        assertThatThrownBy(() -> p.fijarDia(90, CLOCK)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("entre 1 y 89");
        assertThat(p.diaPrograma()).isEqualTo(1);
    }

    @Test
    void fijarDiaAceptaLosExtremosUnoYOchentaYNueve() {
        ParticipacionPrograma p = ParticipacionPrograma.activarSeguimientoPersonal(UserId.of(UUID.randomUUID()), CLOCK);

        p.fijarDia(89, CLOCK);
        assertThat(p.diaPrograma()).isEqualTo(89);
        p.fijarDia(1, CLOCK);
        assertThat(p.diaPrograma()).isEqualTo(1);
        assertThat(p.diasAjuste()).isZero();
    }

    @Test
    void fijarDiaRechazaValorNegativo() {
        ParticipacionPrograma p = ParticipacionPrograma.activarSeguimientoPersonal(UserId.of(UUID.randomUUID()), CLOCK);

        assertThatThrownBy(() -> p.fijarDia(-1, CLOCK)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void fijarDiaRechazaValorMayorANoventa() {
        ParticipacionPrograma p = ParticipacionPrograma.activarSeguimientoPersonal(UserId.of(UUID.randomUUID()), CLOCK);

        assertThatThrownBy(() -> p.fijarDia(91, CLOCK)).isInstanceOf(IllegalArgumentException.class);
    }

    // ─── asignarCelula / quitarCelula (panel admin, gap #25) ───────────────

    @Test
    void asignarCelulaCambiaLaCelulaYElTimestamp() {
        ParticipacionPrograma p = ParticipacionPrograma.activarSeguimientoPersonal(UserId.of(UUID.randomUUID()), CLOCK);
        UUID celulaId = UUID.randomUUID();
        FixedClock later = FixedClock.at(CLOCK.now().plusSeconds(60));

        p.asignarCelula(celulaId, later);

        assertThat(p.celulaId()).isEqualTo(celulaId);
        assertThat(p.actualizadoEn()).isEqualTo(later.now());
    }

    @Test
    void asignarCelulaRechazaCelulaIdNula() {
        ParticipacionPrograma p = ParticipacionPrograma.activarSeguimientoPersonal(UserId.of(UUID.randomUUID()), CLOCK);

        assertThatThrownBy(() -> p.asignarCelula(null, CLOCK)).isInstanceOf(NullPointerException.class);
    }

    @Test
    void quitarCelulaLimpiaElCampoYActualizaTimestamp() {
        ParticipacionPrograma p = ParticipacionPrograma.activarSeguimientoPersonal(UserId.of(UUID.randomUUID()), CLOCK);
        p.asignarCelula(UUID.randomUUID(), CLOCK);
        FixedClock later = FixedClock.at(CLOCK.now().plusSeconds(60));

        p.quitarCelula(later);

        assertThat(p.celulaId()).isNull();
        assertThat(p.actualizadoEn()).isEqualTo(later.now());
    }

    @Test
    void quitarCelulaEsIdempotenteCuandoYaNoTieneCelula() {
        ParticipacionPrograma p = ParticipacionPrograma.activarSeguimientoPersonal(UserId.of(UUID.randomUUID()), CLOCK);

        p.quitarCelula(CLOCK);

        assertThat(p.celulaId()).isNull();
    }

    // ─── renombrarRetoPersonal (hueco #1, U-05) ────────────────────────────

    @Test
    void nuevaParticipacionArrancaSinRetoPersonalNiTipoDeMeta() {
        ParticipacionPrograma p = ParticipacionPrograma.activarSeguimientoPersonal(UserId.of(UUID.randomUUID()), CLOCK);

        assertThat(p.nombreRetoPersonal()).isNull();
        assertThat(p.tipoMeta()).isNull();
        assertThat(p.programaCompletadoEn()).isNull();
    }

    @Test
    void renombrarRetoPersonalCambiaElNombreYElTimestamp() {
        ParticipacionPrograma p = ParticipacionPrograma.activarSeguimientoPersonal(UserId.of(UUID.randomUUID()), CLOCK);
        FixedClock later = FixedClock.at(CLOCK.now().plusSeconds(60));

        p.renombrarRetoPersonal("Correr una maraton", later);

        assertThat(p.nombreRetoPersonal()).isEqualTo("Correr una maraton");
        assertThat(p.actualizadoEn()).isEqualTo(later.now());
    }

    @Test
    void rehydrateConLosTresCamposNuevosLosExponePorElGetter() {
        ParticipacionPrograma p = ParticipacionPrograma.rehydrate(UserId.of(UUID.randomUUID()), null, null, 90,
                FasePrograma.PHASE_4_ASCENSION, LocalDate.of(2026, 1, 1), CLOCK.now(), ZoneId.of("America/Lima"),
                true, 5, CLOCK.now(), CLOCK.now(), TipoMeta.PHYSICAL, "Correr una maraton", CLOCK.now());

        assertThat(p.tipoMeta()).isEqualTo(TipoMeta.PHYSICAL);
        assertThat(p.nombreRetoPersonal()).isEqualTo("Correr una maraton");
        assertThat(p.programaCompletadoEn()).isEqualTo(CLOCK.now());
        assertThat(p.programaCompletado()).isTrue();
        assertThat(p.diaPostPrograma()).isEqualTo(5);
    }

    // ─── activarPrograma / opcionesDeActivacion (D-66) ─────────────────────

    private ParticipacionPrograma traineePausado() {
        return ParticipacionPrograma.inscribirTraineeAprobado(UserId.of(UUID.randomUUID()), CLOCK);
    }

    /** HOY nunca: el reloj avanza a medianoche y activar de tarde dejaria un Dia 1 de pocas horas. */
    @Test
    void activarProgramaRechazaEmpezarHoy() {
        ParticipacionPrograma p = traineePausado();

        assertThatThrownBy(() -> p.activarPrograma(CLOCK.today(), CLOCK))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(p.estaActivado()).isFalse();
    }

    // spec 036 FR-001
    @Test
    void activarProgramaConLaFechaDeManianaActivaConEsaFecha() {
        ParticipacionPrograma p = traineePausado();

        p.activarPrograma(CLOCK.today().plusDays(1), CLOCK);

        assertThat(p.estaActivado()).isTrue();
        assertThat(p.fechaInicio()).isEqualTo(CLOCK.today().plusDays(1));
        assertThat(p.diaPrograma()).isZero(); // arranca en 0: el cron lo sube cuando llegue el dia
        assertThat(p.diaProgramaAvanzadoEl()).isNull();
        assertThat(p.programaActivadoEn()).isEqualTo(CLOCK.now());
    }

    /** Spec 036: la persona ya no elige, asi que sin fecha el programa empieza mañana. */
    // spec 036 FR-003
    @Test
    void activarProgramaSinFechaEmpiezaManiana() {
        ParticipacionPrograma p = traineePausado();

        p.activarPrograma(null, CLOCK);

        assertThat(p.estaActivado()).isTrue();
        assertThat(p.fechaInicio()).isEqualTo(CLOCK.today().plusDays(1));
        assertThat(p.diaPrograma()).isZero();
        assertThat(p.programaActivadoEn()).isEqualTo(CLOCK.now());
    }

    /**
     * Spec 036 (D-309): antes se podia empezar en +2 o +3. Ya no: cualquier fecha que no sea mañana se rechaza (400) y la
     * fila queda sin activar. Es lo que protege al APK anterior de activar con una fecha que la persona no vio.
     */
    // spec 036 FR-001, FR-003
    @Test
    void activarProgramaRechazaCualquierFechaQueNoSeaManiana() {
        for (int dias : new int[] {-1, 0, 2, 3, 4}) {
            ParticipacionPrograma p = traineePausado();
            LocalDate fecha = CLOCK.today().plusDays(dias);

            assertThatThrownBy(() -> p.activarPrograma(fecha, CLOCK))
                    .as("+%d dias", dias)
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("empieza siempre mañana")
                    .hasMessageContaining(CLOCK.today().plusDays(1).toString());
            assertThat(p.estaActivado()).isFalse();
        }
    }

    /**
     * D-260 (pedido del dueño del 2026-10-07: «ese mismo día comienza, no debe descontar nada»), con el
     * reloj en la madrugada UTC (regla 02): 03:00 UTC del 7 son las 22:00 del 6 en Lima. «Mañana» se cuenta
     * desde el 6 de Lima, es decir el 7, y es el Día 1 ese mismo día, sin ajuste: la
     * víspera sigue en 0 y el día entero (00:00 a 23:59 de Lima) es el 1. Vale igual para el
     * personal, que llega a esta fila sin pasar por el onboarding.
     */
    @Test
    void elDiaDeManianaEnLaMadrugadaUtcEsElDiaUnoEnLimaSinDescontarNada() {
        FixedClock madrugadaUtc = FixedClock.at(Instant.parse("2026-10-07T03:00:00Z"));
        ParticipacionPrograma p = ParticipacionPrograma.inscribirTraineeAprobado(UserId.of(UUID.randomUUID()),
                madrugadaUtc);
        LocalDate maniana = LocalDate.parse("2026-10-07");

        assertThat(p.opcionesDeActivacion(madrugadaUtc)).containsExactly(maniana);
        p.activarPrograma(maniana, madrugadaUtc);

        assertThat(p.fechaInicio()).isEqualTo(maniana);
        assertThat(p.diasAjuste()).isZero();
        assertThat(p.diaProgramaDerivado(LocalDate.parse("2026-10-06"))).isZero();
        assertThat(p.diaVigente(FixedClock.at(Instant.parse("2026-10-07T05:00:00Z")))).isEqualTo(1);
        assertThat(p.diaVigente(FixedClock.at(Instant.parse("2026-10-08T04:59:00Z")))).isEqualTo(1);
        assertThat(p.diaVigente(FixedClock.at(Instant.parse("2026-10-08T05:00:00Z")))).isEqualTo(2);
    }

    /**
     * Regla 02 §3, el borde de la medianoche de Lima: 23:59 en Lima son las 04:59 UTC del día siguiente. Para la
     * persona «hoy» todavía es el 2 y «mañana» el 3, aunque el calendario UTC ya diga 3. A las 00:01 de Lima (05:01 UTC)
     * «mañana» ya es el 4.
     */
    @Test
    void manianaSeCuentaDesdeLaMedianocheDeLimaYNoDesdeLaDeUtc() {
        FixedClock lasOnceYMediaEnLima = FixedClock.at(Instant.parse("2026-11-03T04:59:00Z"));
        FixedClock pasadaLaMedianocheEnLima = FixedClock.at(Instant.parse("2026-11-03T05:01:00Z"));

        assertThat(traineePausado().opcionesDeActivacion(lasOnceYMediaEnLima))
                .containsExactly(LocalDate.parse("2026-11-03"));
        assertThat(traineePausado().opcionesDeActivacion(pasadaLaMedianocheEnLima))
                .containsExactly(LocalDate.parse("2026-11-04"));

        ParticipacionPrograma p = traineePausado();
        p.activarPrograma(null, lasOnceYMediaEnLima);
        assertThat(p.fechaInicio()).isEqualTo(LocalDate.parse("2026-11-03"));
    }

    /** Un viernes, un fin de mes y un fin de año: «mañana» es aritmética de calendario. */
    @Test
    void manianaCruzaElFinDeSemanaElFinDeMesYElFinDeAnio() {
        record Caso(String hoyEnLima, String maniana) { }
        for (Caso caso : new Caso[] {
                new Caso("2026-11-06", "2026-11-07"), // viernes -> sábado
                new Caso("2026-10-31", "2026-11-01"), // fin de mes
                new Caso("2026-02-28", "2026-03-01"), // fin de febrero
                new Caso("2026-12-31", "2027-01-01")}) { // fin de año
            FixedClock alMediodiaEnLima = FixedClock.at(LocalDate.parse(caso.hoyEnLima()).atTime(12, 0)
                    .atZone(ZoneId.of("America/Lima")).toInstant());
            ParticipacionPrograma p = traineePausado();

            p.activarPrograma(null, alMediodiaEnLima);

            assertThat(p.fechaInicio()).as(caso.hoyEnLima()).isEqualTo(LocalDate.parse(caso.maniana()));
        }
    }

    /** «Mañana» sale de la zona de la fila, no de Lima ni del servidor. */
    @Test
    void manianaSeCalculaEnLaZonaDeLaPersona() {
        // 2026-11-02 18:00 UTC: en Tokio (UTC+9) ya es el 3 a las 03:00, así que su mañana es el 4; en Lima todavía es el 2.
        FixedClock reloj = FixedClock.at(Instant.parse("2026-11-02T18:00:00Z"));
        ParticipacionPrograma enTokio = ParticipacionPrograma.rehydrate(UserId.of(UUID.randomUUID()), null, null, 0,
                FasePrograma.initial(), LocalDate.parse("2026-11-03"), null, ZoneId.of("Asia/Tokyo"), false, 0,
                reloj.now(), reloj.now());

        assertThat(enTokio.opcionesDeActivacion(reloj)).containsExactly(LocalDate.parse("2026-11-04"));
        assertThat(traineePausado().opcionesDeActivacion(reloj)).containsExactly(LocalDate.parse("2026-11-03"));
        enTokio.activarPrograma(null, reloj);
        assertThat(enTokio.fechaInicio()).isEqualTo(LocalDate.parse("2026-11-04"));
    }

    /**
     * D-261 (decisión del dueño del 2026-10-07): el personal sin fila arranca con el reloj pausado —no en el día 1 de
     * hoy como {@code activarSeguimientoPersonal}— y empieza con la misma regla que el aprendiz: mañana. Madrugada UTC
     * (regla 02): 03:00 UTC del 7 son las 22:00 del 6 en Lima, así que «mañana» es el 7 de Lima, no el 8 del servidor.
     */
    @Test
    void elPersonalSinFilaArrancaPausadoYEmpiezaManianaComoElAprendiz() {
        FixedClock madrugadaUtc = FixedClock.at(Instant.parse("2026-10-07T03:00:00Z"));
        ParticipacionPrograma p = ParticipacionPrograma.inscribirPersonalSinActivar(UserId.of(UUID.randomUUID()),
                madrugadaUtc);

        assertThat(p.estaActivado()).isFalse();
        assertThat(p.diaPrograma()).isZero();
        assertThat(p.timezone()).isEqualTo(ZoneId.of("America/Lima"));
        assertThat(p.fase()).isEqualTo(FasePrograma.initial());
        assertThat(p.mentorId()).isNull();
        assertThat(p.celulaId()).isNull();
        assertThat(p.opcionesDeActivacion(madrugadaUtc)).containsExactly(LocalDate.parse("2026-10-07"));

        p.activarPrograma(null, madrugadaUtc);

        assertThat(p.estaActivado()).isTrue();
        assertThat(p.fechaInicio()).isEqualTo(LocalDate.parse("2026-10-07"));
        assertThat(p.diasAjuste()).isZero();
        assertThat(p.diaVigente(FixedClock.at(Instant.parse("2026-10-07T04:59:00Z")))).isZero();
        assertThat(p.diaVigente(FixedClock.at(Instant.parse("2026-10-07T05:00:00Z")))).isEqualTo(1);
    }

    @Test
    void activarProgramaRechazaUnaFechaPasada() {
        ParticipacionPrograma p = traineePausado();

        assertThatThrownBy(() -> p.activarPrograma(CLOCK.today().minusDays(1), CLOCK))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // spec 036 FR-004
    @Test
    void activarProgramaRechazaReactivarConUnaFechaDistinta() {
        ParticipacionPrograma p = traineePausado();
        p.activarPrograma(CLOCK.today().plusDays(1), CLOCK);

        assertThatThrownBy(() -> p.activarPrograma(CLOCK.today().plusDays(2), CLOCK))
                .isInstanceOf(IllegalStateException.class);
    }

    /** Distincion tecnica, no de negocio (E-?): un reintento de red con la MISMA fecha
     * ya activada es un no-op, nunca un error — así lo pidio el dueño del proyecto
     * explicitamente para este endpoint. */
    // spec 036 FR-004
    @Test
    void activarProgramaConLaMismaFechaYaActivadaEsUnNoOpSilencioso() {
        ParticipacionPrograma p = traineePausado();
        p.activarPrograma(CLOCK.today().plusDays(1), CLOCK);
        Instant activadoEnOriginal = p.programaActivadoEn();

        assertThatCode(() -> p.activarPrograma(CLOCK.today().plusDays(1), CLOCK)).doesNotThrowAnyException();

        assertThat(p.fechaInicio()).isEqualTo(CLOCK.today().plusDays(1));
        assertThat(p.programaActivadoEn()).isEqualTo(activadoEnOriginal); // no se toco nada
    }

    /** Un reintento sin fecha tras activar de noche, ya pasada la medianoche, tampoco mueve nada. */
    // spec 036 FR-004
    @Test
    void activarProgramaSinFechaYaActivadoEsUnNoOpAunquePaseLaMedianoche() {
        FixedClock lasOnceYMediaEnLima = FixedClock.at(Instant.parse("2026-11-03T04:59:00Z"));
        FixedClock pasadaLaMedianoche = FixedClock.at(Instant.parse("2026-11-03T05:01:00Z"));
        ParticipacionPrograma p = traineePausado();
        p.activarPrograma(null, lasOnceYMediaEnLima);
        Instant activadoEnOriginal = p.programaActivadoEn();

        p.activarPrograma(null, pasadaLaMedianoche);
        p.activarPrograma(LocalDate.parse("2026-11-03"), pasadaLaMedianoche); // la que se vio antes de la medianoche

        assertThat(p.fechaInicio()).isEqualTo(LocalDate.parse("2026-11-03"));
        assertThat(p.programaActivadoEn()).isEqualTo(activadoEnOriginal);
    }

    // spec 036 FR-002, SC-002
    @Test
    void opcionesDeActivacionDevuelveSoloManiana() {
        ParticipacionPrograma p = traineePausado();

        assertThat(p.opcionesDeActivacion(CLOCK)).containsExactly(CLOCK.today().plusDays(1));
        assertThat(p.inicioAlActivar(CLOCK)).isEqualTo(CLOCK.today().plusDays(1));
    }

    // --- sincronizarDiaDelPrograma (barrido del reloj, V20) --------------

    @Test
    void sincronizarNoTocaUnParticipantePausado() {
        ParticipacionPrograma p = traineePausado();

        boolean cambio = p.sincronizarDiaDelPrograma(CLOCK.today(), CLOCK);

        assertThat(cambio).isFalse();
        assertThat(p.diaPrograma()).isZero();
    }

    @Test
    void sincronizarNoTocaNadaSiLaFechaDeInicioNoLlego() {
        ParticipacionPrograma p = traineePausado();
        p.activarPrograma(null, CLOCK);

        boolean cambio = p.sincronizarDiaDelPrograma(CLOCK.today(), CLOCK);

        assertThat(cambio).isFalse();
        assertThat(p.diaPrograma()).isZero();
    }

    @Test
    void sincronizarPoneDiaUnoElDiaQueLlegaLaFechaDeInicio() {
        ParticipacionPrograma p = traineePausado();
        p.activarPrograma(null, CLOCK);

        boolean cambio = p.sincronizarDiaDelPrograma(CLOCK.today().plusDays(1), CLOCK);

        assertThat(cambio).isTrue();
        assertThat(p.diaPrograma()).isEqualTo(1);
        assertThat(p.diaProgramaAvanzadoEl()).isEqualTo(CLOCK.today().plusDays(1));
    }

    @Test
    void sincronizarDosVecesElMismoDiaNoCambiaNadaLaSegundaVez() {
        ParticipacionPrograma p = traineePausado();
        p.activarPrograma(CLOCK.today().plusDays(1), CLOCK);
        p.sincronizarDiaDelPrograma(CLOCK.today().plusDays(1), CLOCK);
        assertThat(p.diaPrograma()).isEqualTo(1);

        boolean segundaCorridaMismoDia = p.sincronizarDiaDelPrograma(CLOCK.today().plusDays(1), CLOCK);

        assertThat(segundaCorridaMismoDia).isFalse();
        assertThat(p.diaPrograma()).isEqualTo(1);

        boolean corridaDelDiaSiguiente = p.sincronizarDiaDelPrograma(CLOCK.today().plusDays(2), CLOCK);

        assertThat(corridaDelDiaSiguiente).isTrue();
        assertThat(p.diaPrograma()).isEqualTo(2);
    }

    /**
     * La razon de ser del modelo derivado (V20, BITACORA E-91): con el modelo incremental
     * viejo, tres dias sin que el barrido corriera se perdian para siempre -- al volver
     * sumaba 1 y el aprendiz quedaba tres dias atrasado el resto del programa.
     */
    @Test
    void sincronizarSePoneAlDiaDeUnaAunqueNadieHayaCorridoEnTresDias() {
        ParticipacionPrograma p = traineePausado();
        p.activarPrograma(CLOCK.today().plusDays(1), CLOCK);
        p.sincronizarDiaDelPrograma(CLOCK.today().plusDays(1), CLOCK);
        assertThat(p.diaPrograma()).isEqualTo(1);

        boolean cambio = p.sincronizarDiaDelPrograma(CLOCK.today().plusDays(4), CLOCK);

        assertThat(cambio).isTrue();
        assertThat(p.diaPrograma()).isEqualTo(4);
    }

    /** El fixture arranca YA graduado desde el 2026-09-15: asi este test sigue verificando una
     * sola cosa —que el dia no pasa de 90— y no se mezcla con la graduacion, que tiene sus
     * propios tests abajo. Con `programaCompletado` en falso, la primera corrida devolveria
     * `true` (marcaria la graduacion), que es justo lo que verifica
     * {@link #unaFilaQueYaEstabaEnElDiaNoventaSeGraduaEnLaCorridaSiguiente}. */
    @Test
    void sincronizarRespetaElTopeDeNoventa() {
        ParticipacionPrograma p = ParticipacionPrograma.rehydrate(UserId.of(UUID.randomUUID()), null, null, 90,
                FasePrograma.PHASE_4_ASCENSION, LocalDate.of(2026, 1, 1), CLOCK.now(), ZoneId.of("America/Lima"),
                true, 0, CLOCK.now(), CLOCK.now(), null, null, CLOCK.now(), CLOCK.today());

        boolean cambio = p.sincronizarDiaDelPrograma(CLOCK.today(), CLOCK);

        assertThat(cambio).isFalse();
        assertThat(p.diaPrograma()).isEqualTo(90);
    }

    @Test
    void sincronizarRecalculaLaFaseAlCruzarUnUmbral() {
        ParticipacionPrograma p = ParticipacionPrograma.rehydrate(UserId.of(UUID.randomUUID()), null, null, 7,
                FasePrograma.PHASE_1_REBIRTH, CLOCK.today().minusDays(7), CLOCK.now(), ZoneId.of("America/Lima"),
                false, 0, CLOCK.now(), CLOCK.now(), null, null, null, CLOCK.today().minusDays(1));

        p.sincronizarDiaDelPrograma(CLOCK.today(), CLOCK);

        assertThat(p.diaPrograma()).isEqualTo(8);
        assertThat(p.fase()).isEqualTo(FasePrograma.PHASE_2_DEVELOPMENT);
    }

    @Test
    void sincronizarRechazaHoyEnZonaNulo() {
        ParticipacionPrograma p = traineePausado();

        assertThatThrownBy(() -> p.sincronizarDiaDelPrograma(null, CLOCK)).isInstanceOf(NullPointerException.class);
    }

    // --- graduacion al dia 90 (reglas confirmadas por el dueño el 2026-09-14) ---

    /**
     * Sin condiciones: llegar al dia 90 alcanza. No se miran habitos, ni puntos, ni firmas —
     * ver docs/historial/FEATURE_POST_PROGRAM.md. Y `dia_post_programa` queda en 0.
     */
    @Test
    void sincronizarGraduaAlLlegarAlDiaNoventa() {
        ParticipacionPrograma p = traineePausado();
        p.activarPrograma(CLOCK.today().plusDays(1), CLOCK);

        boolean cambio = p.sincronizarDiaDelPrograma(p.fechaInicio().plusDays(89), CLOCK);

        assertThat(cambio).isTrue();
        assertThat(p.diaPrograma()).isEqualTo(90);
        assertThat(p.programaCompletado()).isTrue();
        assertThat(p.programaCompletadoEn()).isEqualTo(CLOCK.now());
        assertThat(p.diaPostPrograma()).isZero();
    }

    /** El dia 89 no gradua a nadie, por bien que venga el aprendiz. */
    @Test
    void sincronizarNoGraduaAntesDelDiaNoventa() {
        ParticipacionPrograma p = traineePausado();
        p.activarPrograma(CLOCK.today().plusDays(1), CLOCK);

        p.sincronizarDiaDelPrograma(p.fechaInicio().plusDays(88), CLOCK);

        assertThat(p.diaPrograma()).isEqualTo(89);
        assertThat(p.programaCompletado()).isFalse();
        assertThat(p.programaCompletadoEn()).isNull();
    }

    /**
     * La graduacion es DERIVADA, no un evento que haya que cazar el dia exacto (regla 02 §2).
     * Cinco dias sin que el barrido corriera —el backend caido— no le cuestan la graduacion a
     * nadie: la primera corrida que ocurra la marca igual. Atada al instante "hoy se cumplen
     * 90", este participante no se graduaba nunca.
     */
    @Test
    void graduaAunqueNadieHayaCorridoElBarridoElDiaNoventa() {
        ParticipacionPrograma p = traineePausado();
        p.activarPrograma(CLOCK.today().plusDays(1), CLOCK);

        p.sincronizarDiaDelPrograma(p.fechaInicio().plusDays(94), CLOCK);

        assertThat(p.diaPrograma()).isEqualTo(90);
        assertThat(p.programaCompletado()).isTrue();
    }

    /** El barrido corre cada hora: la fecha de graduacion no se puede mover en cada corrida. */
    @Test
    void laGraduacionSeEscribeUnaSolaVezAunqueElBarridoSigaCorriendo() {
        ParticipacionPrograma p = traineePausado();
        p.activarPrograma(CLOCK.today().plusDays(1), CLOCK);
        LocalDate diaNoventa = p.fechaInicio().plusDays(89);
        p.sincronizarDiaDelPrograma(diaNoventa, CLOCK);
        Instant graduadoEn = p.programaCompletadoEn();
        FixedClock unaHoraDespues = FixedClock.at(CLOCK.now().plusSeconds(3600));

        boolean segundaCorridaElMismoDia = p.sincronizarDiaDelPrograma(diaNoventa, unaHoraDespues);

        assertThat(segundaCorridaElMismoDia).isFalse();
        assertThat(p.programaCompletadoEn()).isEqualTo(graduadoEn);

        p.sincronizarDiaDelPrograma(diaNoventa.plusDays(1), FixedClock.at(CLOCK.now().plusSeconds(86400)));

        assertThat(p.programaCompletadoEn()).isEqualTo(graduadoEn);
        assertThat(p.diaPrograma()).isEqualTo(90);
    }

    /**
     * Las filas que hay hoy en la base: dia 90 materializado y la bandera en falso, porque
     * nadie la escribia. La primera corrida del barrido tiene que graduarlas y devolver
     * {@code true} —si devolviera false, el barrido no guardaria la fila y se quedarian sin
     * graduar para siempre— aunque el dia no cambie y ya se hayan sincronizado hoy.
     */
    @Test
    void unaFilaQueYaEstabaEnElDiaNoventaSeGraduaEnLaCorridaSiguiente() {
        ParticipacionPrograma p = ParticipacionPrograma.rehydrate(UserId.of(UUID.randomUUID()), null, null, 90,
                FasePrograma.PHASE_4_ASCENSION, CLOCK.today().minusDays(89), CLOCK.now(), ZoneId.of("America/Lima"),
                false, 0, CLOCK.now(), CLOCK.now(), null, null, null, CLOCK.today());

        boolean cambio = p.sincronizarDiaDelPrograma(CLOCK.today(), CLOCK);

        assertThat(cambio).isTrue();
        assertThat(p.programaCompletado()).isTrue();
        assertThat(p.diaPrograma()).isEqualTo(90);
    }

    /**
     * Retroceder a un graduado NO le borra la graduacion: `programa_completado_en` es la fecha
     * en que algo paso, no un calculo. La regla confirmada dice cuando se gradua y no contempla
     * revertirlo — des-graduar seria inventar una regla de negocio.
     */
    @Test
    void retrocederAUnGraduadoNoLeBorraLaGraduacion() {
        ParticipacionPrograma p = traineePausado();
        p.activarPrograma(CLOCK.today().plusDays(1), CLOCK);
        LocalDate diaNoventa = p.fechaInicio().plusDays(89);
        p.sincronizarDiaDelPrograma(diaNoventa, CLOCK);
        assertThat(p.programaCompletado()).isTrue();

        p.fijarDia(84, relojEn(diaNoventa, p));
        p.sincronizarDiaDelPrograma(diaNoventa, relojEn(diaNoventa, p));

        assertThat(p.diaPrograma()).isEqualTo(84);
        assertThat(p.programaCompletado()).isTrue();
    }

    // --- fijarDia: retroceder y que el reloj SIGA desde ahi (V20) ---------

    /**
     * El caso que motivo V20: "viaje dos semanas, devolveme al dia 34 para no perder el
     * puntaje". Retroceder tiene que PERSISTIR -- con el modelo viejo, que escribia
     * `diaPrograma` a mano, la corrida siguiente lo devolvia de un salto al dia real.
     */
    @Test
    void fijarDiaRetrocedeYElRelojSigueDesdeAhiAlDiaSiguiente() {
        ParticipacionPrograma p = traineePausado();
        p.activarPrograma(CLOCK.today().plusDays(1), CLOCK);
        LocalDate diaCuarenta = p.fechaInicio().plusDays(39);
        p.sincronizarDiaDelPrograma(diaCuarenta, CLOCK);
        assertThat(p.diaPrograma()).isEqualTo(40);

        p.fijarDia(34, relojEn(diaCuarenta, p));
        assertThat(p.diaPrograma()).isEqualTo(34);

        p.sincronizarDiaDelPrograma(diaCuarenta.plusDays(1), CLOCK);

        assertThat(p.diaPrograma()).isEqualTo(35);
    }

    /** Retroceder corre la graduacion: los 90 dias siguen siendo 90 dias vividos. */
    @Test
    void fijarDiaHaciaAtrasCorreLaFechaDeGraduacion() {
        ParticipacionPrograma p = traineePausado();
        p.activarPrograma(CLOCK.today().plusDays(1), CLOCK);
        LocalDate inicio = p.fechaInicio();
        assertThat(p.fechaGraduacionEsperada()).isEqualTo(inicio.plusDays(90));

        p.fijarDia(34, relojEn(inicio.plusDays(39), p));

        assertThat(p.diasAjuste()).isEqualTo(6);
        assertThat(p.fechaGraduacionEsperada()).isEqualTo(inicio.plusDays(96));
    }

    // --- Ajuste antes del Dia 1 (D-195; antes, caracterizacion de que se perdia) ---

    /**
     * D-195. Antes: con el Dia 1 en el futuro, {@code fijarDia} escribia el dia y NO el ajuste, el
     * endpoint respondia 204 y la bitacora quedaba escrita, pero al llegar la fecha de inicio el
     * barrido derivaba 1 y el ajuste desaparecia. Ahora se rechaza y no se toca nada.
     */
    @Test
    void fijarDiaAntesDelDiaUnoSeRechazaSinTocarNada() {
        ParticipacionPrograma p = traineePausado();
        p.activarPrograma(CLOCK.today().plusDays(1), CLOCK);

        assertThatThrownBy(() -> p.fijarDia(5, CLOCK)).isInstanceOf(IllegalStateException.class)
                .hasMessage("Esta persona todavía no empezó su Día 1: el día se puede ajustar desde que empieza");
        assertThat(p.diaPrograma()).isZero();
        assertThat(p.diasAjuste()).isZero();
    }

    @Test
    void fijarDiaSinProgramaActivadoSeRechaza() {
        ParticipacionPrograma p = traineePausado();

        assertThatThrownBy(() -> p.fijarDia(5, CLOCK)).isInstanceOf(IllegalStateException.class);
        assertThat(p.diaPrograma()).isZero();
    }

    /**
     * Regla 03: el reloj en madrugada UTC. A las 04:30 UTC del dia de inicio, en Lima todavia es
     * la vispera (23:30): la persona NO empezo. Con la fecha del servidor se hubiera aceptado.
     */
    @Test
    void fijarDiaEnLaMadrugadaUtcDelDiaDeInicioTodaviaEsLaVisperaEnLima() {
        ParticipacionPrograma p = traineePausado();
        p.activarPrograma(CLOCK.today().plusDays(1), CLOCK);
        LocalDate inicio = p.fechaInicio();
        FixedClock madrugadaUtc = FixedClock.at(inicio.atTime(4, 30).atZone(ZoneId.of("UTC")).toInstant());

        assertThatThrownBy(() -> p.fijarDia(5, madrugadaUtc)).isInstanceOf(IllegalStateException.class);

        FixedClock yaEsSuDiaUno = FixedClock.at(inicio.atTime(5, 30).atZone(ZoneId.of("UTC")).toInstant());
        p.fijarDia(1, yaEsSuDiaUno);
        assertThat(p.diaPrograma()).isEqualTo(1);
        assertThat(p.diasAjuste()).isZero();
    }

    /** E-319: el dia vigente es el derivado aunque la columna siga en el de ayer. */
    @Test
    void diaVigenteEsElDerivadoAunqueElBarridoNoHayaCorrido() {
        ParticipacionPrograma p = traineePausado();
        p.activarPrograma(CLOCK.today().plusDays(1), CLOCK);
        LocalDate diaDiez = p.fechaInicio().plusDays(9);
        p.sincronizarDiaDelPrograma(diaDiez, relojEn(diaDiez, p));

        // 00:30 del dia siguiente en Lima = 05:30 UTC: el barrido de ese dia no corrio todavia.
        FixedClock pasadaLaMedianoche = FixedClock.at(
                diaDiez.plusDays(1).atTime(0, 30).atZone(p.timezone()).toInstant());

        assertThat(p.diaPrograma()).isEqualTo(10);
        assertThat(p.diaVigente(pasadaLaMedianoche)).isEqualTo(11);
    }

    /** Antes del Dia 1 no hay cuenta que derivar: manda lo guardado (igual que la lectura). */
    @Test
    void diaVigenteAntesDelDiaUnoEsElGuardado() {
        ParticipacionPrograma p = traineePausado();
        p.activarPrograma(CLOCK.today().plusDays(1), CLOCK);

        assertThat(p.diaVigente(CLOCK)).isZero();
    }

    /** Reloj posicionado al mediodia de `dia` en la zona del participante. */
    private static FixedClock relojEn(LocalDate dia, ParticipacionPrograma p) {
        return FixedClock.at(dia.atTime(12, 0).atZone(p.timezone()).toInstant());
    }

    // ─── fijarDia recalcula la fase (D-66: corrige el bug real de dos fases en el mismo dia) ─

    @Test
    void fijarDiaRecalculaLaFaseAunqueVengaDeUnaFaseVieja() {
        ParticipacionPrograma p = ParticipacionPrograma.rehydrate(UserId.of(UUID.randomUUID()), null, null, 7,
                FasePrograma.PHASE_1_REBIRTH, LocalDate.of(2026, 1, 1), CLOCK.now(), ZoneId.of("America/Lima"),
                false, 0, CLOCK.now(), CLOCK.now());

        p.fijarDia(35, CLOCK);

        assertThat(p.fase()).isEqualTo(FasePrograma.PHASE_3_ALCHEMIST_WARRIOR);
    }

    // ─── «Mi aceptación» (spec 039): el inicio y el fin que se le muestran ─────

    /**
     * Sin activar, el acuerdo muestra lo que vendrá: mañana en su zona (la regla de la spec 036) y, como fin, mañana más la duración de SU programa menos un día.
     * 90 días (Escuela y Certificación), 3 meses del Diplomado (también 90) y 1 año (365); nunca un 90 escrito a mano.
     */
    @Test
    void sinActivarElAcuerdoMuestraMananaYElFinSegunLaDuracionDeSuPrograma() {
        FixedClock alMediodiaEnLima = FixedClock.at(Instant.parse("2026-11-02T17:00:00Z"));
        record Caso(Formacion formacion, int dias, String fin) { }
        for (Caso caso : new Caso[] {
                new Caso(Formacion.ESCUELA, 90, "2027-01-31"),
                new Caso(Formacion.CERTIFICACION, 90, "2027-01-31"),
                new Caso(Formacion.DIPLOMADO, 90, "2027-01-31"),
                new Caso(Formacion.DIPLOMADO, 365, "2027-11-02")}) {
            ParticipacionPrograma p = ParticipacionPrograma.inscribirTraineeAprobado(UserId.of(UUID.randomUUID()), alMediodiaEnLima, caso.formacion(), caso.dias());

            assertThat(p.inicioQueSeMuestra(alMediodiaEnLima)).as("inicio %s %s", caso.formacion(), caso.dias()).isEqualTo(LocalDate.parse("2026-11-03"));
            assertThat(p.finQueSeMuestra(alMediodiaEnLima)).as("fin %s %s", caso.formacion(), caso.dias()).isEqualTo(LocalDate.parse(caso.fin()));
        }
    }

    /** El inicio que se muestra es EL MISMO que ofrece y activa la spec 036, también en el borde de la medianoche de Lima (regla 02 §3). */
    @Test
    void elInicioDelAcuerdoEsElMismoDeTuProgramaEmpiezaMananaTambienEnLaMadrugadaUtc() {
        FixedClock lasOnceYMediaEnLima = FixedClock.at(Instant.parse("2026-11-03T04:59:00Z"));
        FixedClock pasadaLaMedianoche = FixedClock.at(Instant.parse("2026-11-03T05:01:00Z"));
        ParticipacionPrograma p = traineePausado();

        assertThat(p.inicioQueSeMuestra(lasOnceYMediaEnLima)).isEqualTo(p.inicioAlActivar(lasOnceYMediaEnLima)).isEqualTo(LocalDate.parse("2026-11-03"));
        assertThat(p.inicioQueSeMuestra(pasadaLaMedianoche)).isEqualTo(p.opcionesDeActivacion(pasadaLaMedianoche).get(0)).isEqualTo(LocalDate.parse("2026-11-04"));
        assertThat(p.finQueSeMuestra(pasadaLaMedianoche)).isEqualTo(LocalDate.parse("2026-11-04").plusDays(89));
    }

    /** Quien ya activó (vuelve a aceptar un texto nuevo) ve su inicio real y el último día de su programa, con la misma cuenta que usa el servidor. */
    @Test
    void conElProgramaActivadoElAcuerdoMuestraLasFechasReales() {
        FixedClock reloj = FixedClock.at(Instant.parse("2026-11-02T17:00:00Z"));
        ParticipacionPrograma sinAjuste = activadoDesde("2026-10-26", 0, Formacion.ESCUELA, 90);
        ParticipacionPrograma conAjuste = activadoDesde("2026-10-26", 7, Formacion.ESCUELA, 90);
        ParticipacionPrograma deUnAnio = activadoDesde("2026-10-26", 0, Formacion.DIPLOMADO, 365);

        assertThat(sinAjuste.inicioQueSeMuestra(reloj)).isEqualTo(LocalDate.parse("2026-10-26"));
        assertThat(sinAjuste.finQueSeMuestra(reloj)).isEqualTo(LocalDate.parse("2026-10-26").plusDays(89)).isEqualTo(sinAjuste.ultimaFechaDelPrograma());
        assertThat(conAjuste.finQueSeMuestra(reloj)).as("el ajuste corre el último día").isEqualTo(LocalDate.parse("2026-10-26").plusDays(96));
        assertThat(deUnAnio.finQueSeMuestra(reloj)).isEqualTo(LocalDate.parse("2026-10-26").plusDays(364));
    }

    private ParticipacionPrograma activadoDesde(String fechaInicio, int diasAjuste, Formacion formacion, int duracionDias) {
        return ParticipacionPrograma.rehydrate(UserId.of(UUID.randomUUID()), null, null, 5, FasePrograma.PHASE_1_REBIRTH, LocalDate.parse(fechaInicio),
                Instant.parse("2026-10-25T17:00:00Z"), ZoneId.of("America/Lima"), false, 0, CLOCK.now(), CLOCK.now(), null, null, null, null, diasAjuste, formacion,
                duracionDias);
    }
}
