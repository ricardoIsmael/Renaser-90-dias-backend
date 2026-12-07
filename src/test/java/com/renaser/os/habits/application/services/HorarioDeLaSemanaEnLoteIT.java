package com.renaser.os.habits.application.services;

import com.renaser.os.RelojDePrueba;
import com.renaser.os.TestcontainersConfiguration;
import com.renaser.os.habits.api.HorarioDelDiaFinder;
import com.renaser.os.habits.api.HorarioDelDiaFinder.HorariosDelDia;
import com.renaser.os.habits.application.ports.in.preferencia.ConsultarPreferenciasHorarioUseCase;
import com.renaser.os.habits.application.ports.in.preferencia.ConsultarPreferenciasHorarioUseCase.HorarioDeHabito;
import com.renaser.os.points.infrastructure.adapter.in.rest.home.MedidorDeConsultas;
import com.renaser.os.shared.domain.NotAuthorizedException;
import com.renaser.os.shared.domain.UserId;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Issue #212 (plan de escala, foco 2): el horario de una semana leído de UNA vez ({@link HorarioDelDiaFinder#deFechas}) es idéntico, día por día,
 * al de la lectura de siempre ({@link HorarioDelDiaFinder#deFecha}), y su costo en sentencias no crece con los días. Contra Postgres real, porque la
 * mitad de la precedencia vive en el adaptador (las capas general, cambio general, día de la semana y fecha exacta).
 *
 * <p>Cada caso siembra una capa distinta del horario, y se comparan dos rangos: la semana de los huecos (lunes a domingo, con días ya vividos) y la
 * de Mi Radar (hoy y los seis que siguen). Se comparan los dos niveles: los horarios del caso de uso (con sus siete días, el aviso, la alarma y las
 * fechas propias) y los resueltos del finder (con apagado, pausa y «todavía no le toca»). Si la lectura de una semana se aparta en algo de la de un
 * día, el mensaje dice qué fecha y qué caso.
 *
 * <p>Fixture coherente (regla 03): el reloj está en el miércoles 21/10/2026 a las 14:00 de Lima (19:00Z); el lunes de la semana es el 19/10. El
 * Despertar y el Dormir son los del catálogo sembrado (los mismos de {@code RadarMiRadarIT}). Importa el {@link MedidorDeConsultas} con la misma
 * configuración que {@code HomeMensajeDelSemaforoIT}: comparte su contexto de Spring.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({TestcontainersConfiguration.class, MedidorDeConsultas.class})
class HorarioDeLaSemanaEnLoteIT {

    private static final Instant MIERCOLES_14_LIMA = Instant.parse("2026-10-21T19:00:00Z");
    private static final ZoneId LIMA = ZoneId.of("America/Lima");
    private static final LocalDate HOY = LocalDate.of(2026, 10, 21);
    private static final LocalDate LUNES = LocalDate.of(2026, 10, 19);
    private static final LocalDate DOMINGO = LocalDate.of(2026, 10, 25);
    private static final LocalDate JUEVES = LocalDate.of(2026, 10, 22);
    private static final LocalDate VIERNES = LocalDate.of(2026, 10, 23);
    private static final UUID DESPERTAR = UUID.fromString("899a2151-e98c-4b61-a46c-b55134240d17");
    private static final UUID DORMIR = UUID.fromString("48d68c12-72a9-428c-a8c6-02b9b01bc2fe");

    @Autowired JdbcTemplate jdbc;
    @Autowired RelojDePrueba reloj;
    @Autowired HorarioDelDiaFinder finder;
    @Autowired ConsultarPreferenciasHorarioUseCase consultarPreferencias;

    private final List<UUID> usuarios = new ArrayList<>();
    private final List<UUID> habitosCreados = new ArrayList<>();

    @BeforeEach
    void fijarElReloj() {
        reloj.fijar(MIERCOLES_14_LIMA);
    }

    @AfterEach
    void limpiar() {
        usuarios.forEach(id -> {
            jdbc.update("DELETE FROM renaser.historial_rol_participante WHERE usuario_id = ?", id);
            try {
                jdbc.update("DELETE FROM renaser.usuarios WHERE id = ?", id);
            } catch (DataAccessException quedaReferenciado) {
                // La base de la suite es descartable.
            }
        });
        usuarios.clear();
        habitosCreados.forEach(id -> {
            try {
                jdbc.update("DELETE FROM renaser.habitos WHERE id = ?", id);
            } catch (DataAccessException quedaReferenciado) {
                jdbc.update("UPDATE renaser.habitos SET activo = false WHERE id = ?", id);
            }
        });
        habitosCreados.clear();
    }

    // ── la semana leída de una vez es igual, día por día, a la de siempre ──────────────────────────────

    @Test
    @DisplayName("solo el catálogo: cada día de la semana sale igual leído de una vez que día por día")
    void soloElCatalogo() {
        sonIguales("solo el catálogo", persona(10));
    }

    @Test
    @DisplayName("preferencia general: el Despertar y el Dormir propios salen igual en los siete días")
    void preferenciaGeneral() {
        UUID p = persona(10);
        preferencia(p, DESPERTAR, "05:30", null);
        preferencia(p, DORMIR, "22:30", null);
        sonIguales("preferencia general", p);
    }

    @Test
    @DisplayName("cambio general que rige desde el jueves: antes es «programado», desde el jueves es el vigente, igual en los dos caminos")
    void cambioGeneralAMitadDeSemana() {
        UUID p = persona(10);
        preferencia(p, DESPERTAR, "06:00", null);
        cambioGeneral(p, DESPERTAR, "04:30", JUEVES);
        sonIguales("cambio general desde el jueves", p);
    }

    @Test
    @DisplayName("día de la semana: hora propia del martes, aviso propio del viernes y sábado apagado salen igual")
    void diaDeLaSemana() {
        UUID p = persona(10);
        preferencia(p, DESPERTAR, "06:00", null);
        diaDeSemana(p, DESPERTAR, 2, "07:15", true);
        diaDeSemana(p, DESPERTAR, 6, "05:00", false);
        diaDeSemana(p, DORMIR, 5, "23:30", true);
        jdbc.update("UPDATE renaser.horario_semanal_habito SET recordatorio_activo = true, antelaciones_recordatorio = '{15,5}' "
                + "WHERE participante_id = ? AND habito_id = ? AND dia_semana = 5", p, DORMIR);
        sonIguales("día de la semana", p);
    }

    @Test
    @DisplayName("fecha puntual: una hora de una fecha, una fecha apagada y fechas propias que entran a la ventana de 20 días solo para algunos días")
    void fechaPuntual() {
        UUID p = persona(10);
        diaDeSemana(p, DESPERTAR, 5, "05:15", true);
        fechaPropia(p, DESPERTAR, VIERNES, "04:00", true);
        fechaPropia(p, DORMIR, JUEVES, "22:00", false);
        // La ventana de fechas propias es [fecha, fecha + 20]: el 12/11 entra desde el viernes 23/10 y el 06/11 para todos.
        fechaPropia(p, DESPERTAR, LocalDate.of(2026, 11, 6), "05:45", true);
        fechaPropia(p, DORMIR, LocalDate.of(2026, 11, 12), "21:30", true);
        sonIguales("fecha puntual", p);
    }

    @Test
    @DisplayName("sin Despertar ni Dormir: apagados todos los días de la semana, la semana sale igual (y sin hora en ninguno)")
    void sinDespertarNiDormir() {
        UUID p = persona(10);
        for (int dia = 1; dia <= 7; dia++) {
            diaDeSemana(p, DESPERTAR, dia, "06:00", false);
            diaDeSemana(p, DORMIR, dia, "22:00", false);
        }
        sonIguales("sin Despertar ni Dormir", p);
        assertThat(finder.deFechas(UserId.of(p), LUNES, DOMINGO).values()).allSatisfy(dia -> assertThat(dia.habitos().stream()
                .filter(h -> "WAKE_UP".equals(h.claveSistema()) || "SLEEP".equals(h.claveSistema())).toList())
                .allSatisfy(h -> assertThat(h.apagado()).isTrue()));
    }

    @Test
    @DisplayName("pausa hasta el viernes y desbloqueos por venir (uno a mitad de semana, otro fuera de ella) salen igual")
    void pausaYDesbloqueos() {
        UUID p = persona(10);
        UUID propio = habitoDelCatalogo("Lectura");
        pausa(p, DESPERTAR, VIERNES);
        desbloqueo(p, DORMIR, 12);
        desbloqueo(p, propio, 60);
        sonIguales("pausa y desbloqueos", p);
    }

    @Test
    @DisplayName("semana que cruza el inicio del programa (día 2 el miércoles: el lunes es el día 0) y Día 0 sin activar")
    void inicioDelPrograma() {
        sonIguales("día 2 el miércoles", persona(2));
        UUID diaCero = persona(10);
        jdbc.update("UPDATE renaser.participantes_programa SET dia_programa = 0 WHERE usuario_id = ?", diaCero);
        sonIguales("Día 0", diaCero);
    }

    @Test
    @DisplayName("semana que cruza el fin del programa (día 89 el miércoles)")
    void finDelPrograma() {
        sonIguales("día 89", persona(89));
    }

    @Test
    @DisplayName("cambio de formación (Diplomado) y cambio de rol a mitad de semana con un hábito solo para mentores")
    void formacionYRol() {
        UUID diplomado = persona(10);
        jdbc.update("UPDATE renaser.participantes_programa SET formacion = 'DIPLOMADO' WHERE usuario_id = ?", diplomado);
        sonIguales("Diplomado", diplomado);

        UUID p = persona(10);
        UUID deMentores = habitoDelCatalogo("Acompañar");
        jdbc.update("""
                INSERT INTO renaser.audiencias_habito (id, habito_id, roles, rige_desde, cambiado_por, cambiado_en)
                VALUES (?, ?, '{MENTOR}', ?, ?, ?)
                """, UUID.randomUUID(), deMentores, Timestamp.from(Instant.parse("2026-09-01T05:00:00Z")), p,
                Timestamp.from(Instant.parse("2026-09-01T05:00:00Z")));
        // Fue aprendiz desde siempre y pasó a mentor el miércoles: rige desde el jueves en Lima.
        jdbc.update("INSERT INTO renaser.historial_rol_participante (usuario_id, rige_desde, rol) VALUES (?, ?, 'TRAINEE')",
                p, Timestamp.from(Instant.parse("2026-01-01T05:00:00Z")));
        jdbc.update("INSERT INTO renaser.historial_rol_participante (usuario_id, rige_desde, rol) VALUES (?, ?, 'MENTOR')",
                p, Timestamp.from(MIERCOLES_14_LIMA));
        sonIguales("cambio de rol a mitad de semana", p);
    }

    @Test
    @DisplayName("hábito personal con su preferencia y todas las capas juntas")
    void todoJunto() {
        sonIguales("todo junto", personaConTodo());
    }

    @Test
    @DisplayName("suspendida o sin programa: la semana falla igual que el día")
    void suspendidaOSinPrograma() {
        UUID p = persona(10);
        jdbc.update("UPDATE renaser.usuarios SET estado = 'SUSPENDIDO' WHERE id = ?", p);
        assertThatThrownBy(() -> finder.deFecha(UserId.of(p), HOY)).isInstanceOf(NotAuthorizedException.class);
        assertThatThrownBy(() -> finder.deFechas(UserId.of(p), LUNES, DOMINGO)).isInstanceOf(NotAuthorizedException.class);

        UserId nadie = UserId.of(UUID.randomUUID());
        assertThatThrownBy(() -> finder.deFecha(nadie, HOY)).isInstanceOf(NoSuchElementException.class);
        assertThatThrownBy(() -> finder.deFechas(nadie, LUNES, DOMINGO)).isInstanceOf(NoSuchElementException.class);
    }

    // ── el costo no crece con los días ──────────────────────────────────────────────────────────────

    @Test
    @DisplayName("la semana cuesta las mismas sentencias que un solo día, y menos que pedir los siete días de a uno")
    void lasSentenciasNoCrecenConLosDias() {
        UserId p = UserId.of(personaConTodo());
        finder.deFechas(p, HOY, HOY.plusDays(6)); // calienta lo que se arma una sola vez

        long unDia = sentenciasDe(() -> finder.deFechas(p, HOY, HOY));
        long sieteDias = sentenciasDe(() -> finder.deFechas(p, HOY, HOY.plusDays(6)));
        long dieciochoDias = sentenciasDe(() -> finder.deFechas(p, LUNES, LUNES.plusDays(17)));
        long diaPorDia = sentenciasDe(() -> HOY.datesUntil(HOY.plusDays(7)).forEach(fecha -> finder.deFecha(p, fecha)));

        assertThat(sieteDias).as("sentencias de 7 días contra 1 (si crece, alguna capa se lee por día)").isEqualTo(unDia);
        assertThat(dieciochoDias).as("sentencias de 18 días contra 1").isEqualTo(unDia);
        assertThat(sieteDias).as("la semana de una vez contra los siete días de a uno (%d)", diaPorDia).isLessThan(diaPorDia / 3);
    }

    // ── comparación ─────────────────────────────────────────────────────────────────────────────────

    private void sonIguales(String caso, UUID persona) {
        UserId id = UserId.of(persona);
        for (LocalDate[] rango : List.of(new LocalDate[]{LUNES, DOMINGO}, new LocalDate[]{HOY, HOY.plusDays(6)})) {
            LocalDate desde = rango[0];
            LocalDate hasta = rango[1];
            List<LocalDate> fechas = desde.datesUntil(hasta.plusDays(1)).toList();

            Map<LocalDate, List<HorarioDeHabito>> horarios = consultarPreferencias.horariosEntre(id, desde, hasta);
            assertThat(horarios.keySet()).as("%s: las fechas del caso de uso", caso).containsExactlyElementsOf(fechas);
            Map<LocalDate, HorariosDelDia> semana = finder.deFechas(id, desde, hasta);
            assertThat(semana.keySet()).as("%s: las fechas del finder", caso).containsExactlyElementsOf(fechas);

            for (LocalDate fecha : fechas) {
                assertThat(horarios.get(fecha)).as("%s, %s: los horarios del caso de uso (hora, aviso, alarma, siete días y fechas propias)",
                        caso, fecha).containsExactlyElementsOf(consultarPreferencias.consultar(id, fecha).habitos());
                HorariosDelDia deUnDia = finder.deFecha(id, fecha);
                HorariosDelDia deLaSemana = semana.get(fecha);
                assertThat(deLaSemana.fecha()).isEqualTo(fecha);
                assertThat(deLaSemana.diaPrograma()).as("%s, %s: el día del programa", caso, fecha).isEqualTo(deUnDia.diaPrograma());
                assertThat(deLaSemana.habitos()).as("%s, %s: los horarios resueltos (hora, apagado, pausa, todavía no le toca)", caso, fecha)
                        .containsExactlyElementsOf(deUnDia.habitos());
                assertThat(deLaSemana.cuota()).as("la semana no trae cuota").isNull();
            }
        }
    }

    private long sentenciasDe(Runnable lectura) {
        String hilo = Thread.currentThread().getName();
        MedidorDeConsultas.reiniciar();
        lectura.run();
        return MedidorDeConsultas.sentencias().stream().filter(s -> s.hilo().equals(hilo)).count();
    }

    // ── fixture ─────────────────────────────────────────────────────────────────────────────────────

    /** Todas las capas a la vez, más un hábito personal: el caso más caro. */
    private UUID personaConTodo() {
        UUID p = persona(10);
        UUID propio = habitoDelCatalogo("Lectura");
        UUID personal = UUID.randomUUID();
        jdbc.update("INSERT INTO renaser.habitos (id, ambito, participante_id, titulo, categoria_clave) VALUES (?, 'PERSONAL', ?, ?, 'CUERPO')",
                personal, p, "Personal " + personal);
        habitosCreados.add(personal);
        preferencia(p, personal, "18:00", "19:00");
        preferencia(p, DESPERTAR, "06:00", null);
        preferencia(p, DORMIR, "22:30", null);
        cambioGeneral(p, DESPERTAR, "04:30", JUEVES);
        diaDeSemana(p, DESPERTAR, 2, "07:15", true);
        diaDeSemana(p, DORMIR, 6, "23:00", false);
        fechaPropia(p, DESPERTAR, VIERNES, "04:00", true);
        fechaPropia(p, DORMIR, JUEVES, "22:00", false);
        fechaPropia(p, DESPERTAR, LocalDate.of(2026, 11, 12), "05:45", true);
        pausa(p, DORMIR, VIERNES);
        desbloqueo(p, propio, 60);
        return p;
    }

    private UUID persona(int diaHoy) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO renaser.usuarios (id, email, nombre_completo, rol, estado)
                VALUES (?, ?, 'Fixture semana', CAST('APRENDIZ' AS renaser.rol_usuario), 'ACTIVO')
                """, id, id + "@semana-en-lote.test");
        // Coherente (regla 03): el día N en Lima es hoy menos N - 1 días.
        jdbc.update("""
                INSERT INTO renaser.participantes_programa (usuario_id, dia_programa, fecha_inicio, programa_activado_en, timezone)
                VALUES (?, ?, ?, ?, 'America/Lima')
                """, id, diaHoy, HOY.minusDays(Math.max(diaHoy, 1) - 1L),
                Timestamp.from(HOY.minusDays(Math.max(diaHoy, 1)).atTime(10, 0).atZone(LIMA).toInstant()));
        usuarios.add(id);
        return id;
    }

    private UUID habitoDelCatalogo(String titulo) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO renaser.habitos (id, titulo, categoria_clave) VALUES (?, ?, 'CUERPO')", id, titulo + " " + id);
        jdbc.update("""
                INSERT INTO renaser.horarios_habito (habito_id, dia_inicio, tipo_dia, hora_disparo, hora_limite)
                VALUES (?, 1, 'TODOS', '07:00', '21:00')
                """, id);
        habitosCreados.add(id);
        return id;
    }

    private void preferencia(UUID persona, UUID habito, String disparo, String limite) {
        jdbc.update("""
                INSERT INTO renaser.preferencias_horario (participante_id, habito_id, hora_disparo, hora_limite, recordatorio_activo)
                VALUES (?, ?, CAST(? AS time), CAST(? AS time), true)
                """, persona, habito, disparo, limite);
    }

    private void cambioGeneral(UUID persona, UUID habito, String disparo, LocalDate desde) {
        jdbc.update("""
                INSERT INTO renaser.cambios_horario_pendientes (participante_id, habito_id, hora_disparo, fecha_efectiva)
                VALUES (?, ?, CAST(? AS time), ?)
                """, persona, habito, disparo, desde);
    }

    private void diaDeSemana(UUID persona, UUID habito, int dia, String disparo, boolean activo) {
        jdbc.update("""
                INSERT INTO renaser.horario_semanal_habito (participante_id, habito_id, dia_semana, hora_disparo, activo)
                VALUES (?, ?, ?, CAST(? AS time), ?)
                """, persona, habito, dia, disparo, activo);
    }

    private void fechaPropia(UUID persona, UUID habito, LocalDate fecha, String disparo, boolean activo) {
        jdbc.update("""
                INSERT INTO renaser.horarios_habito_por_fecha (participante_id, habito_id, fecha, hora_disparo, activo, recordatorio_activo,
                                                               creado_en, actualizado_en)
                VALUES (?, ?, ?, CAST(? AS time), ?, false, now(), now())
                """, persona, habito, fecha, disparo, activo);
    }

    private void pausa(UUID persona, UUID habito, LocalDate hasta) {
        jdbc.update("""
                INSERT INTO renaser.desbloqueos_habito (participante_id, habito_id, dia_desbloqueo, pausado_en, pausado_hasta)
                VALUES (?, ?, 1, ?, ?)
                ON CONFLICT (participante_id, habito_id) DO UPDATE SET pausado_en = EXCLUDED.pausado_en, pausado_hasta = EXCLUDED.pausado_hasta
                """, persona, habito, Timestamp.from(MIERCOLES_14_LIMA.minusSeconds(86_400)), hasta);
    }

    private void desbloqueo(UUID persona, UUID habito, int dia) {
        jdbc.update("""
                INSERT INTO renaser.desbloqueos_habito (participante_id, habito_id, dia_desbloqueo) VALUES (?, ?, ?)
                ON CONFLICT (participante_id, habito_id) DO UPDATE SET dia_desbloqueo = EXCLUDED.dia_desbloqueo
                """, persona, habito, dia);
    }
}
