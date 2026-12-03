package com.renaser.os.habits.infrastructure.adapter.out.persistence.registro;

import com.renaser.os.TestcontainersConfiguration;
import com.renaser.os.habits.application.ports.out.registro.ConsultarPendientesVencidosPort.PendientesDeParticipante;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Plan de escala, R1 (issue #203, V202): el índice parcial {@code registros_sin_terminar_idx (participante_id, fecha_ejecucion) WHERE estado IN
 * ('PENDIENTE','EN_CURSO')}. Contra Postgres de verdad, con una historia de miles de registros COMPLETADOS y unos pocos sin terminar:
 *
 * <ul>
 *   <li>la migración lo deja creado, válido y parcial (CONCURRENTLY fuera de una transacción: si Flyway la hubiera corrido dentro de una, el contexto
 *       ni siquiera levantaría);</li>
 *   <li>los pendientes vencidos ({@link PendientesVencidosJdbcAdapter}) y el barrido de avisos (H-05) devuelven exactamente lo que dicen los datos;</li>
 *   <li>el plan de las dos consultas usa el índice nuevo, y el de pendientes vencidos ya no recorre {@code registros_dia_idx} filtrando el estado
 *       (lo que medía 2,5 s con 10.000 personas).</li>
 * </ul>
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class RegistrosSinTerminarIndiceIT {

    private static final LocalDate HOY = LocalDate.of(2027, 6, 15);
    private static final int PERSONAS = 150;
    private static final int DIAS_DE_HISTORIA = 60;
    /** La consulta H-05 de {@code SpringDataRegistroHabitoRepository.participantesConRegistrosSinTerminarEntre}, con las fechas escritas. */
    private static final String BARRIDO_DE_AVISOS = """
            SELECT DISTINCT participante_id
            FROM renaser.registros_habito
            WHERE estado IN (CAST('PENDIENTE' AS renaser.estado_registro), CAST('EN_CURSO' AS renaser.estado_registro))
              AND fecha_ejecucion BETWEEN DATE '%s' AND DATE '%s'
            """;

    @Autowired
    private PendientesVencidosJdbcAdapter pendientesVencidos;
    @Autowired
    private SpringDataRegistroHabitoRepository registros;
    @Autowired
    private JdbcTemplate jdbc;

    private final List<UUID> personas = new ArrayList<>();
    private UUID habito;

    @BeforeEach
    void sembrar() {
        habito = UUID.randomUUID();
        jdbc.update("INSERT INTO renaser.habitos (id, titulo, categoria_clave) VALUES (?, ?, (SELECT clave FROM renaser.categorias_habito LIMIT 1))",
                habito, "Hábito R1 " + habito);
        for (int i = 0; i < PERSONAS; i++) {
            UUID id = UUID.randomUUID();
            jdbc.update("INSERT INTO renaser.usuarios (id, email, nombre_completo, rol, estado) VALUES (?, ?, 'R1', "
                    + "CAST('APRENDIZ' AS renaser.rol_usuario), 'ACTIVO')", id, "r1-" + id + "@renaser.test");
            jdbc.update("INSERT INTO renaser.participantes_programa (usuario_id, dia_programa, timezone) VALUES (?, 61, 'America/Lima')", id);
            personas.add(id);
        }
        // La historia: todos los días pasados COMPLETADOS (lo que el índice parcial NO guarda y registros_dia_idx sí).
        jdbc.update("""
                INSERT INTO renaser.registros_habito (participante_id, habito_id, fecha_ejecucion, dia_programa, tipo_dia, estado)
                SELECT p, ?, CAST(? AS date) - d, ? - d, CAST('DISCIPLINA' AS renaser.tipo_dia), CAST('COMPLETADO' AS renaser.estado_registro)
                FROM unnest(CAST(? AS uuid[])) AS p, generate_series(1, ?) AS d
                """, habito, HOY, DIAS_DE_HISTORIA + 1, personas.stream().map(UUID::toString).toArray(String[]::new), DIAS_DE_HISTORIA);
        // Hoy: un tercio pendiente, un tercio en curso, un tercio ya completado.
        for (int i = 0; i < PERSONAS; i++) {
            String estado = switch (i % 3) {
                case 0 -> "PENDIENTE";
                case 1 -> "EN_CURSO";
                default -> "COMPLETADO";
            };
            registro(personas.get(i), HOY, DIAS_DE_HISTORIA + 1, estado);
        }
    }

    @AfterEach
    void limpiar() {
        personas.forEach(id -> jdbc.update("DELETE FROM renaser.registros_habito WHERE participante_id = ?", id));
        personas.forEach(id -> jdbc.update("DELETE FROM renaser.participantes_programa WHERE usuario_id = ?", id));
        personas.forEach(id -> jdbc.update("DELETE FROM renaser.usuarios WHERE id = ?", id));
        jdbc.update("DELETE FROM renaser.habitos WHERE id = ?", habito);
    }

    @Test
    @DisplayName("R1: V202 deja registros_sin_terminar_idx válido, parcial sobre PENDIENTE y EN_CURSO, y no toca registros_estado_idx")
    void elIndiceExisteYEsValido() {
        Map<String, Object> indice = jdbc.queryForMap("""
                SELECT i.indisvalid AS valido, pg_get_indexdef(i.indexrelid) AS definicion
                FROM pg_index i JOIN pg_class c ON c.oid = i.indexrelid JOIN pg_namespace n ON n.oid = c.relnamespace
                WHERE n.nspname = 'renaser' AND c.relname = 'registros_sin_terminar_idx'
                """);

        assertThat(indice.get("valido")).isEqualTo(true);
        assertThat((String) indice.get("definicion")).contains("(participante_id, fecha_ejecucion)").contains("PENDIENTE").contains("EN_CURSO");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM pg_indexes WHERE schemaname = 'renaser' AND indexname = 'registros_estado_idx'",
                Integer.class)).as("registros_estado_idx se queda hasta medir su idx_scan en producción").isEqualTo(1);
    }

    @Test
    @DisplayName("R1: pendientes vencidos y el barrido de avisos devuelven lo que dicen los datos, y su plan usa el índice nuevo")
    void mismoResultadoYUsaElIndice() {
        Map<UUID, LocalDate> vencidos = new HashMap<>();
        for (int i = 0; i < 6; i++) {
            UUID persona = personas.get(i * 7);
            LocalDate fecha = HOY.minusDays(3 + i);
            jdbc.update("UPDATE renaser.registros_habito SET estado = CAST('PENDIENTE' AS renaser.estado_registro) "
                    + "WHERE participante_id = ? AND fecha_ejecucion IN (?, ?)", persona, fecha, fecha.plusDays(1));
            vencidos.put(persona, fecha);
        }
        // Un EN_CURSO del pasado no es «pendiente vencido» (la expiración solo mira PENDIENTE).
        jdbc.update("UPDATE renaser.registros_habito SET estado = CAST('EN_CURSO' AS renaser.estado_registro) "
                + "WHERE participante_id = ? AND fecha_ejecucion = ?", personas.get(100), HOY.minusDays(20));
        jdbc.execute("ANALYZE renaser.registros_habito");

        Map<UUID, LocalDate> pagina = pendientesVencidos.pagina(HOY, null, 10_000).stream()
                .filter(p -> personas.contains(p.participanteId().value()))
                .collect(Collectors.toMap(p -> p.participanteId().value(), PendientesDeParticipante::masVieja));
        assertThat(pagina).isEqualTo(vencidos);

        Set<UUID> conAlgoSinTerminar = new HashSet<>(registros.participantesConRegistrosSinTerminarEntre(HOY.minusDays(1), HOY.plusDays(1)));
        conAlgoSinTerminar.retainAll(personas);
        Set<UUID> esperados = new HashSet<>();
        for (int i = 0; i < PERSONAS; i++) {
            if (i % 3 != 2) {
                esperados.add(personas.get(i));
            }
        }
        assertThat(conAlgoSinTerminar).isEqualTo(esperados);

        String planVencidos = plan(PendientesVencidosJdbcAdapter.SQL.replace(":tope", "DATE '" + HOY + "'")
                .replace(":despuesDe", "'00000000-0000-0000-0000-000000000000'").replace(":limite", "500"));
        assertThat(planVencidos).as("pendientes vencidos:%n%s", planVencidos).contains("registros_sin_terminar_idx")
                .doesNotContain("registros_dia_idx").doesNotContain("Seq Scan on registros_habito");

        String planBarrido = plan(BARRIDO_DE_AVISOS.formatted(HOY.minusDays(1), HOY.plusDays(1)));
        assertThat(planBarrido).as("barrido de avisos:%n%s", planBarrido).contains("registros_sin_terminar_idx")
                .doesNotContain("Seq Scan on registros_habito");
    }

    private String plan(String consulta) {
        return String.join("\n", jdbc.queryForList("EXPLAIN " + consulta, String.class));
    }

    private void registro(UUID persona, LocalDate fecha, int dia, String estado) {
        jdbc.update("""
                INSERT INTO renaser.registros_habito (participante_id, habito_id, fecha_ejecucion, dia_programa, tipo_dia, estado)
                VALUES (?, ?, ?, ?, CAST('DISCIPLINA' AS renaser.tipo_dia), CAST(? AS renaser.estado_registro))
                """, persona, habito, fecha, dia, estado);
    }
}
