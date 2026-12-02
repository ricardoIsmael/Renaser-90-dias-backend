package com.renaser.os.moderacion.infrastructure.adapter.out.persistence;

import com.renaser.os.TestcontainersConfiguration;
import com.renaser.os.moderacion.application.ports.out.DenunciasPort;
import com.renaser.os.moderacion.application.ports.out.DenunciasPort.NuevaDenuncia;
import com.renaser.os.moderacion.application.ports.out.DenunciasPort.ResultadoDelRegistro;
import com.renaser.os.moderacion.domain.model.MotivoDeDenuncia;
import com.renaser.os.moderacion.domain.model.TipoDeObjetoDenunciado;
import com.renaser.os.shared.domain.UserId;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Dos denuncias a la vez, de verdad (spec 061, FR-004 y FR-005): <b>sin transacción de prueba</b>, con hilos y conexiones distintas, para que las carreras las
 * decidan los índices únicos de la base y no una sola transacción compartida. Limpia lo que siembra: borrar las cuentas arrastra los casos (ON DELETE CASCADE).
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class DenunciasConcurrentesIT {

    private static final Instant AHORA = Instant.parse("2026-11-30T01:25:00Z");
    private static final int HILOS = 6;

    @Autowired
    private DenunciasPort denuncias;
    @Autowired
    private JdbcClient jdbc;

    private final List<UserId> sembradas = new ArrayList<>();
    private UserId autor;
    private final UUID objetivo = UUID.randomUUID();

    @BeforeEach
    void preparar() {
        autor = persona();
    }

    @AfterEach
    void limpiar() {
        sembradas.forEach(id -> jdbc.sql("DELETE FROM renaser.usuarios WHERE id = :id").param("id", id.value()).update());
    }

    private UserId persona() {
        UUID id = UUID.randomUUID();
        jdbc.sql("INSERT INTO renaser.usuarios (id, email, nombre_completo, rol, estado) VALUES (:id, :email, 'Fixture concurrencia', 'APRENDIZ', 'ACTIVO')")
                .param("id", id).param("email", id + "@renaser.test").update();
        UserId usuario = UserId.of(id);
        sembradas.add(usuario);
        return usuario;
    }

    private NuevaDenuncia denuncia(UserId quien) {
        return new NuevaDenuncia(UUID.randomUUID(), UUID.randomUUID(), quien, TipoDeObjetoDenunciado.PUBLICACION, objetivo, null, autor, "ESCUELA", "texto",
                null, List.of(), MotivoDeDenuncia.ACOSO, null, 1, 1, AHORA, AHORA.plus(Duration.ofHours(24)));
    }

    private List<ResultadoDelRegistro> enParalelo(List<UserId> quienes) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(quienes.size());
        CountDownLatch salida = new CountDownLatch(1);
        try {
            List<Future<ResultadoDelRegistro>> futuros = new ArrayList<>();
            for (UserId quien : quienes) {
                Callable<ResultadoDelRegistro> tarea = () -> {
                    salida.await();
                    return denuncias.registrar(denuncia(quien));
                };
                futuros.add(pool.submit(tarea));
            }
            salida.countDown();
            List<ResultadoDelRegistro> resultados = new ArrayList<>();
            for (Future<ResultadoDelRegistro> futuro : futuros) {
                resultados.add(futuro.get());
            }
            return resultados;
        } finally {
            pool.shutdownNow();
        }
    }

    // spec 061 FR-005
    @Test
    @DisplayName("seis personas denuncian a la vez lo mismo: un solo caso, seis denunciantes y un solo «caso nuevo»")
    void variasPersonasUnSoloCaso() throws Exception {
        List<UserId> personas = new ArrayList<>();
        for (int i = 0; i < HILOS; i++) {
            personas.add(persona());
        }

        List<ResultadoDelRegistro> resultados = enParalelo(personas);

        assertThat(resultados).extracting(ResultadoDelRegistro::denunciaId).containsOnly(resultados.get(0).denunciaId());
        assertThat(resultados).filteredOn(ResultadoDelRegistro::casoNuevo).hasSize(1);
        assertThat(resultados).allMatch(ResultadoDelRegistro::denunciaNueva);
        assertThat(denuncias.personasConPeso(resultados.get(0).denunciaId())).isEqualTo(HILOS);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM renaser.denuncias WHERE tipo = 'PUBLICACION' AND objetivo_id = :o").param("o", objetivo).query(Integer.class)
                .single()).isEqualTo(1);
    }

    // spec 061 FR-004
    @Test
    @DisplayName("la misma persona toca seis veces a la vez: una sola denuncia suya cuenta, las demás responden «ya denunciada»")
    void laMismaPersonaUnaSolaVez() throws Exception {
        UserId ella = persona();

        List<ResultadoDelRegistro> resultados = enParalelo(java.util.Collections.nCopies(HILOS, ella));

        assertThat(resultados).filteredOn(ResultadoDelRegistro::denunciaNueva).hasSize(1);
        assertThat(denuncias.personasConPeso(resultados.get(0).denunciaId())).isEqualTo(1);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM renaser.denuncias WHERE objetivo_id = :o").param("o", objetivo).query(Integer.class).single()).isEqualTo(1);
    }
}
