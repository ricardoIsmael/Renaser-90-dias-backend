package com.renaser.os.chat.infrastructure.adapter.out.persistence.conversacion;

import com.renaser.os.TestcontainersConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Plan de escala, R2 (issue #203): el conteo de no leídos de la lista de chats ({@code contarNoLeidos}) y el de varias personas en una conversación
 * ({@code noLeidosPorParticipante}) pasaron de {@code (ultimo_leido_en IS NULL OR m.creado_en > ultimo_leido_en)} a
 * {@code m.creado_en > COALESCE(ultimo_leido_en, '-infinity')}. Contra Postgres de verdad: el resultado es EXACTAMENTE el de la consulta vieja (que
 * se corre acá tal cual era) con quien nunca leyó, quien leyó a la mitad, quien leyó todo, una conversación vacía y un mensaje en el mismo instante
 * de la lectura (no cuenta); y el plan ya filtra {@code creado_en} dentro de {@code mensajes_conversacion_idx}.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class NoLeidosConCoalesceIT {

    /** Las consultas anteriores a R2, literales: son la referencia del resultado. */
    private static final String CONTAR_VIEJA = """
            SELECT pc.conversacion_id AS conversacion, COUNT(m.id) AS conteo
            FROM renaser.participantes_conversacion pc
            JOIN renaser.mensajes m ON m.conversacion_id = pc.conversacion_id
                AND (pc.ultimo_leido_en IS NULL OR m.creado_en > pc.ultimo_leido_en)
            WHERE pc.usuario_id = ? AND pc.conversacion_id IN (%s)
            GROUP BY pc.conversacion_id
            """;
    private static final String POR_PARTICIPANTE_VIEJA = """
            SELECT pc.usuario_id AS usuario, COUNT(m.id) AS conteo
            FROM renaser.participantes_conversacion pc
            JOIN renaser.mensajes m ON m.conversacion_id = pc.conversacion_id
                AND (pc.ultimo_leido_en IS NULL OR m.creado_en > pc.ultimo_leido_en)
            WHERE pc.conversacion_id = ? AND pc.usuario_id IN (%s)
            GROUP BY pc.usuario_id
            """;
    /** La de la lista de chats, como la corre el repositorio, para mirar su plan. */
    private static final String CONTAR_NUEVA = """
            SELECT pc.conversacion_id AS conversacionId, COUNT(m.id) AS conteo
            FROM renaser.participantes_conversacion pc
            JOIN renaser.mensajes m ON m.conversacion_id = pc.conversacion_id
                AND m.creado_en > COALESCE(pc.ultimo_leido_en, '-infinity')
            WHERE pc.usuario_id = '%s' AND pc.conversacion_id IN ('%s')
            GROUP BY pc.conversacion_id
            """;

    private static final Instant BASE = Instant.parse("2026-11-20T12:00:00Z");

    @Autowired
    private SpringDataParticipanteConversacionRepository repositorio;
    @Autowired
    private JdbcTemplate jdbc;

    private final List<UUID> conversaciones = new ArrayList<>();
    private final List<UUID> usuarios = new ArrayList<>();
    private UUID autor;

    @BeforeEach
    void sembrar() {
        autor = usuario();
    }

    @AfterEach
    void limpiar() {
        conversaciones.forEach(id -> jdbc.update("DELETE FROM renaser.conversaciones WHERE id = ?", id));
        usuarios.forEach(id -> jdbc.update("DELETE FROM renaser.usuarios WHERE id = ?", id));
    }

    @Test
    @DisplayName("R2: los no leídos de la lista de chats y los de cada persona son los mismos que con el OR, en todos los casos")
    void mismoResultadoQueLaConsultaVieja() {
        UUID grande = conversacionCon(3_000);
        UUID chica = conversacionCon(12);
        UUID vacia = conversacionCon(0);
        UUID leida = conversacionCon(5);
        UUID inexistente = UUID.randomUUID();

        UUID lector = usuario();
        unir(grande, lector, null);                               // nunca leyó: todo cuenta
        unir(chica, lector, BASE.plusSeconds(6));                 // leyó justo cuando llegó el mensaje 6: cuentan del 7 al 11
        unir(vacia, lector, null);
        unir(leida, lector, BASE.plus(1, ChronoUnit.DAYS));       // leyó todo
        List<UUID> pedidas = List.of(grande, chica, vacia, leida, inexistente);

        Map<UUID, Long> nuevos = repositorio.contarNoLeidos(lector, pedidas).stream()
                .collect(Collectors.toMap(ConteoNoLeidoProjection::getConversacionId, ConteoNoLeidoProjection::getConteo));

        assertThat(nuevos).isEqualTo(contarVieja(lector, pedidas));
        assertThat(nuevos).containsEntry(grande, 3_000L).containsEntry(chica, 5L).doesNotContainKeys(vacia, leida);

        UUID otra = usuario();
        UUID tercera = usuario();
        unir(chica, otra, null);
        unir(chica, tercera, BASE.plusSeconds(2));
        List<UUID> personas = List.of(lector, otra, tercera, UUID.randomUUID());

        Map<UUID, Long> porPersona = repositorio.noLeidosPorParticipante(chica, personas).stream()
                .collect(Collectors.toMap(SpringDataParticipanteConversacionRepository.ConteoPorUsuarioProjection::getUsuarioId,
                        SpringDataParticipanteConversacionRepository.ConteoPorUsuarioProjection::getConteo));

        assertThat(porPersona).isEqualTo(porParticipanteVieja(chica, personas));
        assertThat(porPersona).containsEntry(lector, 5L).containsEntry(otra, 12L).containsEntry(tercera, 9L);
    }

    @Test
    @DisplayName("R2: el plan filtra creado_en dentro de mensajes_conversacion_idx en vez de leer todos los mensajes y descartarlos")
    void elPlanUsaCreadoEnDelIndice() {
        UUID grande = conversacionCon(5_000);
        for (int i = 0; i < 4; i++) {
            conversacionCon(2_000);
        }
        UUID lector = usuario();
        unir(grande, lector, BASE.plusSeconds(4_990));
        jdbc.execute("ANALYZE renaser.mensajes");
        jdbc.execute("ANALYZE renaser.participantes_conversacion");

        String plan = jdbc.queryForList("EXPLAIN " + CONTAR_NUEVA.formatted(lector, grande), String.class).stream()
                .collect(Collectors.joining("\n"));

        assertThat(plan).contains("mensajes_conversacion_idx");
        assertThat(plan.lines().filter(linea -> linea.contains("Index Cond") && linea.contains("creado_en > COALESCE")))
                .as("creado_en > COALESCE(...) es condición del índice, no un filtro después de leer:%n%s", plan).isNotEmpty();
        assertThat(plan).doesNotContain("Seq Scan on mensajes");
    }

    private Map<UUID, Long> contarVieja(UUID usuario, List<UUID> conversacionesPedidas) {
        Map<UUID, Long> resultado = new HashMap<>();
        jdbc.query(CONTAR_VIEJA.formatted(lista(conversacionesPedidas)), fila -> {
            resultado.put(fila.getObject("conversacion", UUID.class), fila.getLong("conteo"));
        }, usuario);
        return resultado;
    }

    private Map<UUID, Long> porParticipanteVieja(UUID conversacion, List<UUID> personas) {
        Map<UUID, Long> resultado = new HashMap<>();
        jdbc.query(POR_PARTICIPANTE_VIEJA.formatted(lista(personas)), fila -> {
            resultado.put(fila.getObject("usuario", UUID.class), fila.getLong("conteo"));
        }, conversacion);
        return resultado;
    }

    private static String lista(List<UUID> ids) {
        return ids.stream().map(id -> "'" + id + "'").collect(Collectors.joining(", "));
    }

    private UUID usuario() {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO renaser.usuarios (id, email, nombre_completo, rol, estado)
                VALUES (?, ?, 'No leídos R2', CAST('APRENDIZ' AS renaser.rol_usuario), CAST('ACTIVO' AS renaser.estado_usuario))
                """, id, "noleidos-r2-" + id + "@renaser.test");
        usuarios.add(id);
        return id;
    }

    private void unir(UUID conversacion, UUID usuario, Instant leidoEn) {
        jdbc.update("INSERT INTO renaser.participantes_conversacion (conversacion_id, usuario_id, ultimo_leido_en) VALUES (?, ?, ?)",
                conversacion, usuario, leidoEn == null ? null : Timestamp.from(leidoEn));
    }

    /** Una conversación DIRECTA con {@code cuantos} mensajes; el mensaje i llega en BASE + i segundos. */
    private UUID conversacionCon(int cuantos) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO renaser.conversaciones (id, tipo, clave_directa) VALUES (?, CAST('DIRECTA' AS renaser.tipo_conversacion), ?)",
                id, "r2|" + id);
        conversaciones.add(id);
        if (cuantos > 0) {
            jdbc.update("""
                    INSERT INTO renaser.mensajes (conversacion_id, emisor_id, texto, creado_en)
                    SELECT ?, ?, 'mensaje ' || i, CAST(? AS timestamptz) + i * interval '1 second'
                    FROM generate_series(0, ? - 1) AS i
                    """, id, autor, Timestamp.from(BASE), cuantos);
        }
        return id;
    }
}
