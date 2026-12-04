package com.renaser.os.habits.infrastructure.adapter.out.persistence.registro;

import com.renaser.os.habits.application.ports.out.registro.ContarRegistrosDiariosHabitsPort;
import com.renaser.os.habits.domain.model.registro.ConteoDiarioHabitos;
import com.renaser.os.shared.domain.UserId;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * D-43 — UNA sola consulta ({@link SpringDataRegistroHabitoRepository#contarPorParticipanteYDiaEnRango})
 * para todos los participantes pedidos, sin importar cuantos sean. Una
 * implementacion que llamara al repositorio una vez por participante seria
 * exactamente el N+1 que la decision busca evitar.
 *
 * <p>E-702: la variante con una ventana propia por participante ({@link #contarPorParticipanteYDiaDesdeSuInicio}) tambien
 * es UNA consulta: une los registros con la lista (participante, inicio) y filtra cada fila por la ventana de su dueño.
 * Mismas sumas y mismo {@code GROUP BY} que la consulta de rango, y el mismo indice {@code registros_dia_idx}.
 */
@Component
class ContarRegistrosDiariosHabitsPersistenceAdapter implements ContarRegistrosDiariosHabitsPort {

    /**
     * Los ids y las fechas viajan como texto separado por comas y se abren con {@code string_to_array}, como en
     * {@code BorradorDelDiagnosticoJdbcAdapter#publicadasAlgunaVez}: un parámetro por lista, sin depender de cómo el
     * driver ate un arreglo. {@code unnest} de dos arreglos los empareja posición a posición.
     */
    private static final String SQL_DESDE_SU_INICIO = """
            SELECT r.participante_id AS participante_id,
                   r.fecha_ejecucion AS fecha,
                   count(r.id) AS total_registros,
                   sum(CASE WHEN r.estado = 'COMPLETADO' THEN 1 ELSE 0 END) AS completados,
                   sum(CASE WHEN r.es_opcional AND r.estado <> 'COMPLETADO' THEN 1 ELSE 0 END) AS opcionales_no_completados
            FROM unnest(string_to_array(:ids, ',')::uuid[], string_to_array(:inicios, ',')::date[])
                     AS v(participante_id, inicio)
            JOIN renaser.registros_habito r
              ON r.participante_id = v.participante_id
             AND r.fecha_ejecucion BETWEEN v.inicio AND v.inicio + :ultimo
            GROUP BY r.participante_id, r.fecha_ejecucion
            ORDER BY r.participante_id, r.fecha_ejecucion
            """;

    private final SpringDataRegistroHabitoRepository repository;
    private final JdbcClient jdbcClient;

    ContarRegistrosDiariosHabitsPersistenceAdapter(SpringDataRegistroHabitoRepository repository, JdbcClient jdbcClient) {
        this.repository = repository;
        this.jdbcClient = jdbcClient;
    }

    @Override
    public Map<UserId, List<ConteoDiarioHabitos>> contarPorParticipanteYDia(Collection<UserId> participantes,
                                                                              LocalDate desde, LocalDate hasta) {
        if (participantes.isEmpty()) {
            return Map.of();
        }

        List<UUID> ids = participantes.stream().map(UserId::value).distinct().toList();
        List<ConteoDiarioHabitosProjection> filas = repository.contarPorParticipanteYDiaEnRango(ids, desde, hasta,
                EstadoRegistroJpa.COMPLETADO);

        return filas.stream()
                .collect(Collectors.groupingBy(
                        fila -> UserId.of(fila.getParticipanteId()),
                        Collectors.mapping(this::toDomain, Collectors.toList())));
    }

    @Override
    public Map<UserId, List<ConteoDiarioHabitos>> contarPorParticipanteYDiaDesdeSuInicio(Map<UserId, LocalDate> inicioDe,
                                                                                       int dias) {
        if (dias < 1) {
            throw new IllegalArgumentException("días debe ser al menos 1: " + dias);
        }
        if (inicioDe.isEmpty()) {
            return Map.of();
        }
        List<String> ids = new ArrayList<>(inicioDe.size());
        List<String> inicios = new ArrayList<>(inicioDe.size());
        inicioDe.forEach((id, inicio) -> {
            ids.add(id.value().toString());
            inicios.add(inicio.toString());
        });
        Map<UserId, List<ConteoDiarioHabitos>> resultado = new HashMap<>();
        jdbcClient.sql(SQL_DESDE_SU_INICIO)
                .param("ids", String.join(",", ids))
                .param("inicios", String.join(",", inicios))
                .param("ultimo", dias - 1)
                .query((rs, fila) -> {
                    resultado.computeIfAbsent(UserId.of(rs.getObject("participante_id", UUID.class)),
                            k -> new ArrayList<>()).add(new ConteoDiarioHabitos(
                            rs.getObject("fecha", LocalDate.class), rs.getInt("total_registros"),
                            rs.getInt("completados"), rs.getInt("opcionales_no_completados")));
                    return null;
                })
                .list();
        return resultado;
    }

    private ConteoDiarioHabitos toDomain(ConteoDiarioHabitosProjection fila) {
        return new ConteoDiarioHabitos(fila.getFecha(), (int) fila.getTotalRegistros(), (int) fila.getCompletados(),
                (int) fila.getOpcionalesNoCompletados());
    }
}
