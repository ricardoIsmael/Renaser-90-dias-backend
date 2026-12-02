package com.renaser.os.moderacion.infrastructure.adapter.out.persistence;

import com.renaser.os.moderacion.application.ports.out.BloqueosPort;
import com.renaser.os.moderacion.domain.model.TipoDeBloqueo;
import com.renaser.os.shared.domain.UserId;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** {@code bloqueos_de_personas} con {@link JdbcClient} (V201, spec 061). La llave primaria hace idempotente bloquear dos veces. */
@Component
class BloqueosJdbcAdapter implements BloqueosPort {

    private final JdbcClient jdbc;

    BloqueosJdbcAdapter(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void guardar(UserId quien, UserId aQuien, TipoDeBloqueo tipo, Instant ahora) {
        jdbc.sql("INSERT INTO renaser.bloqueos_de_personas (bloqueador_id, bloqueado_id, tipo, creado_en) VALUES (:quien, :aQuien, :tipo, :ahora) "
                        + "ON CONFLICT (bloqueador_id, bloqueado_id, tipo) DO NOTHING")
                .param("quien", quien.value()).param("aQuien", aQuien.value()).param("tipo", tipo.name()).param("ahora", Timestamp.from(ahora))
                .update();
    }

    @Override
    public void quitar(UserId quien, UserId aQuien, TipoDeBloqueo tipo) {
        jdbc.sql("DELETE FROM renaser.bloqueos_de_personas WHERE bloqueador_id = :quien AND bloqueado_id = :aQuien AND tipo = :tipo")
                .param("quien", quien.value()).param("aQuien", aQuien.value()).param("tipo", tipo.name())
                .update();
    }

    @Override
    public List<Bloqueo> deQuien(UserId quien) {
        return jdbc.sql("SELECT bloqueado_id, tipo, creado_en FROM renaser.bloqueos_de_personas WHERE bloqueador_id = :quien ORDER BY creado_en DESC, bloqueado_id")
                .param("quien", quien.value())
                .query((rs, fila) -> new Bloqueo(UserId.of(rs.getObject("bloqueado_id", UUID.class)), TipoDeBloqueo.valueOf(rs.getString("tipo")),
                        rs.getTimestamp("creado_en").toInstant()))
                .list();
    }

    @Override
    public List<UserId> quienesBloquearonA(UserId persona) {
        return jdbc.sql("SELECT bloqueador_id FROM renaser.bloqueos_de_personas WHERE bloqueado_id = :persona AND tipo = 'BLOQUEO'")
                .param("persona", persona.value()).query(UUID.class).list().stream().map(UserId::of).toList();
    }
}
