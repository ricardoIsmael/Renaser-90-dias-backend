package com.renaser.os.moderacion.infrastructure.adapter.out.persistence;

import com.renaser.os.moderacion.application.ports.out.NormasAceptadasPort;
import com.renaser.os.shared.domain.UserId;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.time.Instant;

/** {@code aceptaciones_de_normas} con {@link JdbcClient} (V201, spec 061). */
@Component
class NormasAceptadasJdbcAdapter implements NormasAceptadasPort {

    private final JdbcClient jdbc;

    NormasAceptadasJdbcAdapter(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public boolean aceptada(UserId persona, int version) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM renaser.aceptaciones_de_normas WHERE usuario_id = :persona AND version = :version)")
                .param("persona", persona.value()).param("version", (short) version).query(Boolean.class).single();
    }

    @Override
    public void aceptar(UserId persona, int version, Instant ahora) {
        jdbc.sql("INSERT INTO renaser.aceptaciones_de_normas (usuario_id, version, aceptada_en) VALUES (:persona, :version, :ahora) "
                        + "ON CONFLICT (usuario_id, version) DO NOTHING")
                .param("persona", persona.value()).param("version", (short) version).param("ahora", Timestamp.from(ahora))
                .update();
    }
}
