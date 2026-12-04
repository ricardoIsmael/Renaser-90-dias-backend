package com.renaser.os.users.infrastructure.adapter.out.persistence.rolpersonalizado;

import com.renaser.os.TestcontainersConfiguration;
import com.renaser.os.shared.domain.UserId;
import com.renaser.os.users.api.UserRole;
import com.renaser.os.users.domain.model.rolpersonalizado.RolPersonalizado;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;

import javax.sql.DataSource;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Plan de escala, foco 8: las funcionalidades de un rol personalizado se guardaban con un {@code INSERT} por clave (45 con el catálogo de hoy) en cada
 * {@code POST} y cada {@code PUT /soporte-ti/roles}. Contra Postgres de verdad, con el adaptador real sobre una fuente de datos que cuenta las sentencias
 * que se preparan: guardar un rol con 45 claves son 2 sentencias (el rol y sus claves) y editarlo, 3 (el rol, borrar y volver a insertar las claves),
 * tenga las claves que tenga; y lo que se lee después es exactamente lo que se guardó. Contra el código anterior falla: eran 46 y 47.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class ClavesDelRolEnUnaSentenciaIT {

    @Autowired
    private DataSource dataSource;
    @Autowired
    private JdbcTemplate jdbc;

    private final AtomicInteger sentencias = new AtomicInteger();
    private RolesPersonalizadosJdbcAdapter adaptador;
    private UUID soporte;
    private UUID rolId;

    @BeforeEach
    void preparar() {
        adaptador = new RolesPersonalizadosJdbcAdapter(JdbcClient.create(contandoSentencias(dataSource)));
        soporte = UUID.randomUUID();
        jdbc.update("INSERT INTO renaser.usuarios (id, email, nombre_completo, rol, estado) VALUES (?, ?, 'Soporte de prueba', "
                + "CAST('SOPORTE_TI' AS renaser.rol_usuario), 'ACTIVO')", soporte, "claves-lote-" + soporte + "@renaser.test");
        rolId = UUID.randomUUID();
    }

    @AfterEach
    void limpiar() {
        jdbc.update("DELETE FROM renaser.roles_personalizados WHERE id = ?", rolId);
        jdbc.update("DELETE FROM renaser.usuarios WHERE id = ?", soporte);
    }

    @Test
    @DisplayName("foco 8: guardar un rol con 45 funcionalidades son 2 sentencias, no 46, y se leen las 45")
    void crearConCuarentaYCincoClaves() {
        Set<String> claves = claves("alta", 45);

        sentencias.set(0);
        adaptador.insertar(rol(claves, 1));

        assertThat(sentencias.get()).as("el INSERT del rol y UN INSERT con todas sus claves").isEqualTo(2);
        assertThat(clavesGuardadas()).containsExactlyInAnyOrderElementsOf(claves);
    }

    @Test
    @DisplayName("foco 8: editar un rol borra y reinserta sus claves en 3 sentencias, con 45 o con 3 claves, y quedan las nuevas")
    void editarNoDependeDeCuantasClavesTenga() {
        adaptador.insertar(rol(claves("alta", 45), 1));

        sentencias.set(0);
        assertThat(adaptador.actualizar(rol(claves("muchas", 45), 2), 1)).isTrue();
        int conCuarentaYCinco = sentencias.get();
        assertThat(clavesGuardadas()).containsExactlyInAnyOrderElementsOf(claves("muchas", 45));

        sentencias.set(0);
        assertThat(adaptador.actualizar(rol(claves("pocas", 3), 3), 2)).isTrue();
        int conTres = sentencias.get();

        assertThat(conCuarentaYCinco).as("UPDATE del rol, DELETE de sus claves y UN INSERT").isEqualTo(3);
        assertThat(conTres).isEqualTo(conCuarentaYCinco);
        assertThat(clavesGuardadas()).containsExactlyInAnyOrderElementsOf(claves("pocas", 3));
        assertThat(adaptador.porId(rolId).orElseThrow().funcionalidades()).containsExactlyInAnyOrderElementsOf(claves("pocas", 3));
    }

    @Test
    @DisplayName("foco 8: un rol sin funcionalidades se guarda sin sentencia de claves y queda sin ninguna")
    void sinClaves() {
        sentencias.set(0);
        adaptador.insertar(rol(Set.of(), 1));

        assertThat(sentencias.get()).isEqualTo(1);
        assertThat(clavesGuardadas()).isEmpty();
    }

    private RolPersonalizado rol(Set<String> claves, long version) {
        Instant ahora = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        return RolPersonalizado.rehidratar(rolId, "Rol en lote " + rolId.toString().substring(0, 6), null, UserRole.MENTOR, true, claves,
                version, UserId.of(soporte), ahora, UserId.of(soporte), ahora);
    }

    private List<String> clavesGuardadas() {
        return jdbc.queryForList("SELECT clave FROM renaser.roles_personalizados_funcionalidades WHERE rol_id = ?", String.class, rolId);
    }

    /** Claves que cumplen el CHECK de V115 ({@code ^[a-z_]+(\.[a-z_]+)*$}): «prefijo.clave_a», «prefijo.clave_b»… */
    private static Set<String> claves(String prefijo, int cuantas) {
        return IntStream.range(0, cuantas).mapToObj(i -> prefijo + ".clave_" + (char) ('a' + i / 26) + (char) ('a' + i % 26))
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    /** La misma fuente de datos, pero cada {@code prepareStatement} de sus conexiones suma uno al contador. */
    private DataSource contandoSentencias(DataSource real) {
        return (DataSource) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] {DataSource.class}, (proxy, metodo, args) -> {
            Object resultado = invocar(real, metodo, args);
            if (resultado instanceof Connection conexion) {
                return Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] {Connection.class}, (p, m, a) -> {
                    if (m.getName().equals("prepareStatement") || m.getName().equals("prepareCall")) {
                        sentencias.incrementAndGet();
                    }
                    return invocar(conexion, m, a);
                });
            }
            return resultado;
        });
    }

    private static Object invocar(Object destino, java.lang.reflect.Method metodo, Object[] args) throws Throwable {
        try {
            return metodo.invoke(destino, args);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }
}
