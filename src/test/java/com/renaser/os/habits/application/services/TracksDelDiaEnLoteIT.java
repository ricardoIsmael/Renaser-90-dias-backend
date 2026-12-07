package com.renaser.os.habits.application.services;

import com.renaser.os.RelojDePrueba;
import com.renaser.os.TestcontainersConfiguration;
import com.renaser.os.habits.application.ports.in.registro.GenerarTracksDelDiaUseCase;
import com.renaser.os.habits.application.ports.out.registro.SaveRegistroHabitoPort;
import com.renaser.os.habits.domain.model.habito.HabitoId;
import com.renaser.os.habits.domain.model.habito.TipoDia;
import com.renaser.os.habits.domain.model.registro.RegistroHabito;
import com.renaser.os.habits.domain.model.registro.RegistroHabitoId;
import com.renaser.os.points.infrastructure.adapter.in.rest.home.MedidorDeConsultas;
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
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Plan de escala, foco 7 (E-707): los tracks nuevos de un día se guardan en UNA sentencia
 * ({@link SaveRegistroHabitoPort#insertarLosQueFalten}) y no con un INSERT por hábito. Es lo que hacen el primer
 * {@code GET /habit-tracks/today} del día y el barrido horario ({@code GenerarTracksDelDiaScheduler}) para cada persona.
 *
 * <ul>
 *   <li><b>Equivalencia</b>: la misma lista guardada por el camino de siempre (de a uno, {@code insertarSiNoExiste}) y por el lote deja filas
 *   idénticas, columna por columna, y los dos dicen igual cuáles entraron (el que ya existía no entra en ninguno).</li>
 *   <li><b>Dos pedidos a la vez</b> (E-230): dos lotes simultáneos con los mismos hábitos dejan una fila por hábito y cada fila la reporta
 *   UN solo pedido; ninguno revienta.</li>
 *   <li><b>Invariancia</b>: armar el día cuesta las mismas sentencias con el catálogo solo que con 12 hábitos personales más, y hay un solo
 *   INSERT a {@code registros_habito}. Con el código anterior, esta prueba medía un INSERT por hábito del día.</li>
 * </ul>
 *
 * <p>Fixture coherente (regla 03): el reloj está en el miércoles 21/10/2026 a las 14:00 de Lima; la persona está en su día 10. Importa el
 * {@link MedidorDeConsultas} con la misma configuración que {@code HorarioDeLaSemanaEnLoteIT}: comparte su contexto de Spring.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({TestcontainersConfiguration.class, MedidorDeConsultas.class})
class TracksDelDiaEnLoteIT {

    private static final Instant MIERCOLES_14_LIMA = Instant.parse("2026-10-21T19:00:00Z");
    private static final ZoneId LIMA = ZoneId.of("America/Lima");
    private static final LocalDate HOY = LocalDate.of(2026, 10, 21);
    private static final int DIA = 10;
    /** Todas las columnas que escribe el alta de un track, menos el id y la persona (que cambian entre los dos caminos). */
    private static final String COLUMNAS = """
            habito_id, fecha_ejecucion, dia_programa, tipo_dia::text AS tipo_dia, es_opcional, estado::text AS estado,
            puntos_otorgados, respuesta_texto, calificacion_productividad, entrada_diario_id, completado_en, creado_en,
            actualizado_en, valor_medido, origen_medicion, pasos_medidos, fuente_medicion, dispositivo_medicion,
            medicion_leida_en, medicion_por_revisar
            """;

    @Autowired JdbcTemplate jdbc;
    @Autowired RelojDePrueba reloj;
    @Autowired TransactionTemplate transacciones;
    @Autowired SaveRegistroHabitoPort savePort;
    @Autowired GenerarTracksDelDiaUseCase generar;

    private final List<UUID> usuarios = new ArrayList<>();
    private final List<UUID> habitosCreados = new ArrayList<>();

    @BeforeEach
    void fijarElReloj() {
        reloj.fijar(MIERCOLES_14_LIMA);
    }

    @AfterEach
    void limpiar() {
        usuarios.forEach(id -> {
            jdbc.update("DELETE FROM renaser.registros_habito WHERE participante_id = ?", id);
            try {
                jdbc.update("DELETE FROM renaser.usuarios WHERE id = ?", id);
            } catch (DataAccessException quedaReferenciado) {
                // Algún oyente asíncrono pudo dejar una fila que la referencia: la base de la suite es descartable.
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

    @Test
    @DisplayName("equivalencia: el lote deja las mismas filas que el INSERT de a uno y dice igual cuáles entraron")
    void elLoteGuardaLoMismoQueDeAUno() {
        List<HabitoId> habitos = habitosDelCatalogo(6);
        UserId deAUno = UserId.of(persona());
        UserId enLote = UserId.of(persona());
        // Uno ya existe en los dos: lo creó otro pedido antes (E-230). No se pisa ni vuelve como guardado.
        RegistroHabito yaEstaba = track(deAUno, habitos.getFirst(), false);
        RegistroHabito yaEstabaEnLote = track(enLote, habitos.getFirst(), false);
        transacciones.executeWithoutResult(s -> {
            savePort.insertarSiNoExiste(yaEstaba);
            savePort.insertarSiNoExiste(yaEstabaEnLote);
        });

        List<RegistroHabito> paraDeAUno = new ArrayList<>();
        List<RegistroHabito> paraEnLote = new ArrayList<>();
        for (int i = 0; i < habitos.size(); i++) {
            boolean opcional = i % 2 == 1;
            paraDeAUno.add(track(deAUno, habitos.get(i), opcional));
            paraEnLote.add(track(enLote, habitos.get(i), opcional));
        }
        SaveRegistroHabitoPort elDeSiempre = deAUno(savePort);
        Set<RegistroHabitoId> guardadosDeAUno = transacciones.execute(s -> elDeSiempre.insertarLosQueFalten(paraDeAUno));
        Set<RegistroHabitoId> guardadosEnLote = transacciones.execute(s -> savePort.insertarLosQueFalten(paraEnLote));

        assertThat(habitosDe(guardadosEnLote, paraEnLote)).as("los mismos hábitos entran por los dos caminos")
                .isEqualTo(habitosDe(guardadosDeAUno, paraDeAUno))
                .hasSize(habitos.size() - 1)
                .doesNotContain(habitos.getFirst());
        assertThat(filasDe(enLote)).as("filas del lote contra las del INSERT de a uno, columna por columna").isEqualTo(filasDe(deAUno));
        assertThat(jdbc.queryForObject("SELECT id FROM renaser.registros_habito WHERE participante_id = ? AND habito_id = ?", UUID.class,
                enLote.value(), habitos.getFirst().value())).as("el que ya existía sigue siendo el mismo").isEqualTo(yaEstabaEnLote.id().value());
    }

    @Test
    @DisplayName("E-230: dos lotes simultáneos con los mismos hábitos dejan una fila por hábito, cada una reportada por un solo pedido")
    void dosLotesALaVez() throws Exception {
        List<HabitoId> habitos = habitosDelCatalogo(5);
        UserId quien = UserId.of(persona());
        CyclicBarrier largada = new CyclicBarrier(2);
        ExecutorService hilos = Executors.newFixedThreadPool(2);
        try {
            List<Future<Set<RegistroHabitoId>>> pedidos = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                List<RegistroHabito> lote = habitos.stream().map(h -> track(quien, h, false)).toList();
                pedidos.add(hilos.submit(() -> {
                    largada.await(10, TimeUnit.SECONDS);
                    return transacciones.execute(s -> savePort.insertarLosQueFalten(lote));
                }));
            }
            int reportados = 0;
            for (Future<Set<RegistroHabitoId>> pedido : pedidos) {
                reportados += pedido.get(30, TimeUnit.SECONDS).size();
            }
            assertThat(reportados).as("cada fila la reporta un solo pedido").isEqualTo(habitos.size());
            assertThat(filasDe(quien)).hasSize(habitos.size());
        } finally {
            hilos.shutdownNow();
        }
    }

    @Test
    @DisplayName("invariancia: armar el día cuesta lo mismo con 12 hábitos personales más, con un solo INSERT de tracks")
    void armarElDiaNoCreceConLosHabitos() {
        UUID soloCatalogo = persona();
        UUID conPersonales = persona();
        List<UUID> personales = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            personales.add(personal(conPersonales));
        }

        Medida pocos = armarElDia(soloCatalogo);
        Medida muchos = armarElDia(conPersonales);

        assertThat(pocos.generados()).as("el catálogo genera algo hoy (si no, la prueba no mide nada)").isNotEmpty();
        assertThat(muchos.generados()).as("los 12 personales se suman al catálogo")
                .hasSize(pocos.generados().size() + personales.size());
        assertThat(muchos.generados().stream().map(r -> r.habitoId().value()).toList()).containsAll(personales);
        assertThat(pocos.inserts()).as("un solo INSERT para todos los tracks del día (antes, uno por hábito)").isEqualTo(1);
        assertThat(muchos.inserts()).as("un solo INSERT también con 12 hábitos más").isEqualTo(1);
        assertThat(muchos.sentencias()).as("sentencias para armar el día con 12 hábitos personales más que el catálogo solo")
                .isEqualTo(pocos.sentencias());
        assertThat(idsEnLaBase(UserId.of(conPersonales))).as("lo que devuelve es lo que quedó en la base")
                .isEqualTo(new HashSet<>(muchos.generados().stream().map(r -> r.id().value()).toList()));
        assertThat(generar.generarDiaCompletoEnSuZona(UserId.of(conPersonales))).as("una segunda vez no genera nada").isEmpty();
    }

    private record Medida(List<RegistroHabito> generados, long sentencias, long inserts) {
    }

    /** Las sentencias del hilo de la prueba al armar el día completo de hoy (lo que hace el barrido y la red de seguridad de {@code /today}). */
    private Medida armarElDia(UUID persona) {
        String hilo = Thread.currentThread().getName();
        MedidorDeConsultas.reiniciar();
        List<RegistroHabito> generados = generar.generarDiaCompletoEnSuZona(UserId.of(persona));
        List<MedidorDeConsultas.Sentencia> propias = MedidorDeConsultas.sentencias().stream()
                .filter(s -> s.hilo().equals(hilo)).toList();
        long inserts = propias.stream()
                .filter(s -> s.sql().toLowerCase(Locale.ROOT).contains("insert into renaser.registros_habito")).count();
        return new Medida(generados, propias.size(), inserts);
    }

    /** El camino de siempre: el cuerpo por defecto del puerto, que guarda de a uno con {@code insertarSiNoExiste} del adaptador real. */
    private static SaveRegistroHabitoPort deAUno(SaveRegistroHabitoPort real) {
        return new SaveRegistroHabitoPort() {
            @Override
            public RegistroHabito save(RegistroHabito registro) {
                return real.save(registro);
            }

            @Override
            public boolean insertarSiNoExiste(RegistroHabito registro) {
                return real.insertarSiNoExiste(registro);
            }
        };
    }

    private static Set<HabitoId> habitosDe(Set<RegistroHabitoId> guardados, List<RegistroHabito> lote) {
        Set<HabitoId> habitos = new HashSet<>();
        lote.stream().filter(r -> guardados.contains(r.id())).forEach(r -> habitos.add(r.habitoId()));
        return habitos;
    }

    private List<Map<String, Object>> filasDe(UserId quien) {
        return jdbc.queryForList("SELECT " + COLUMNAS + " FROM renaser.registros_habito WHERE participante_id = ? ORDER BY habito_id",
                quien.value());
    }

    private Set<UUID> idsEnLaBase(UserId quien) {
        return new HashSet<>(jdbc.queryForList("SELECT id FROM renaser.registros_habito WHERE participante_id = ? AND fecha_ejecucion = ?",
                UUID.class, quien.value(), HOY));
    }

    private static RegistroHabito track(UserId quien, HabitoId habito, boolean opcional) {
        return RegistroHabito.generar(RegistroHabitoId.of(UUID.randomUUID()), quien, habito, HOY, DIA, TipoDia.TODOS, opcional,
                Instant.parse("2026-10-21T19:00:00.123456Z"));
    }

    private List<HabitoId> habitosDelCatalogo(int cuantos) {
        return jdbc.queryForList("SELECT id FROM renaser.habitos WHERE participante_id IS NULL ORDER BY id LIMIT ?", UUID.class, cuantos)
                .stream().map(HabitoId::of).toList();
    }

    private UUID persona() {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO renaser.usuarios (id, email, nombre_completo, rol, estado)
                VALUES (?, ?, 'Fixture tracks en lote', CAST('APRENDIZ' AS renaser.rol_usuario), 'ACTIVO')
                """, id, id + "@tracks-en-lote.test");
        // Coherente (regla 03): el día N en Lima es hoy menos N - 1 días.
        jdbc.update("""
                INSERT INTO renaser.participantes_programa (usuario_id, dia_programa, fecha_inicio, programa_activado_en, timezone)
                VALUES (?, ?, ?, ?, 'America/Lima')
                """, id, DIA, HOY.minusDays(DIA - 1L), Timestamp.from(HOY.minusDays(DIA).atTime(10, 0).atZone(LIMA).toInstant()));
        usuarios.add(id);
        return id;
    }

    /** Un hábito personal con horario todos los días: entra al armado del día como cualquiera del catálogo. */
    private UUID personal(UUID persona) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO renaser.habitos (id, ambito, participante_id, titulo, categoria_clave) VALUES (?, 'PERSONAL', ?, ?, 'CUERPO')",
                id, persona, "Personal " + id);
        jdbc.update("""
                INSERT INTO renaser.horarios_habito (habito_id, dia_inicio, tipo_dia, hora_disparo, hora_limite)
                VALUES (?, 1, 'TODOS', '07:00', '21:00')
                """, id);
        habitosCreados.add(id);
        return id;
    }
}
