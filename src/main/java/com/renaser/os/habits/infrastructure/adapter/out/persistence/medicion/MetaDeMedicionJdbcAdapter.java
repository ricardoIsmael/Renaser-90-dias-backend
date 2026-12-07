package com.renaser.os.habits.infrastructure.adapter.out.persistence.medicion;

import com.renaser.os.habits.application.ports.out.medicion.MetaDeMedicionPort;
import com.renaser.os.habits.domain.model.habito.HabitoId;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * {@link MetaDeMedicionPort} con {@link JdbcClient}: una sola columna ({@code habitos.meta_medicion}, V161, spec 037) que
 * el agregado {@code Habito} no conoce a propósito (ver el puerto). Dos consultas de una fila por clave primaria.
 */
@Component
class MetaDeMedicionJdbcAdapter implements MetaDeMedicionPort {

    private final JdbcClient jdbcClient;

    MetaDeMedicionJdbcAdapter(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    @Override
    public Optional<BigDecimal> metaDe(HabitoId habitoId) {
        List<BigDecimal> filas = jdbcClient.sql("SELECT meta_medicion FROM renaser.habitos WHERE id = :id")
                .param("id", habitoId.value())
                .query((rs, fila) -> rs.getBigDecimal("meta_medicion"))
                .list();
        return filas.stream().filter(java.util.Objects::nonNull).findFirst();
    }

    /** Foco 7 (E-707): las de varios hábitos en una consulta; los que no tienen meta fijada no vuelven. */
    @Override
    public Map<HabitoId, BigDecimal> metasDe(Collection<HabitoId> habitos) {
        Map<HabitoId, BigDecimal> metas = new HashMap<>();
        if (habitos.isEmpty()) {
            return metas;
        }
        jdbcClient.sql("SELECT id, meta_medicion FROM renaser.habitos WHERE id IN (:ids) AND meta_medicion IS NOT NULL")
                .param("ids", habitos.stream().map(HabitoId::value).distinct().toList())
                .query((rs, fila) -> Map.entry(HabitoId.of(rs.getObject("id", UUID.class)), rs.getBigDecimal("meta_medicion")))
                .list()
                .forEach(e -> metas.put(e.getKey(), e.getValue()));
        return metas;
    }

    @Override
    public void fijar(HabitoId habitoId, BigDecimal meta, Instant ahora) {
        jdbcClient.sql("UPDATE renaser.habitos SET meta_medicion = :meta, actualizado_en = :ahora WHERE id = :id")
                .param("meta", meta, java.sql.Types.NUMERIC)
                .param("ahora", Timestamp.from(ahora))
                .param("id", habitoId.value())
                .update();
    }
}
