package com.renaser.os.points.infrastructure.adapter.in.rest.home;

import com.renaser.os.RelojDePrueba;
import com.renaser.os.TestcontainersConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.session.Session;
import org.springframework.session.SessionRepository;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Predicate;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * E-703 — el contexto de la persona se lee UNA vez por pedido: el resumen de su participación
 * ({@code select (pp.usuario_id is not null) as inscrito …}), la fila de su cuenta por id y su pertenencia a formaciones.
 * Antes cada colaborador del caso de uso lo volvía a pedir: la medición del 2026-12-03 contó la participación 4 veces en
 * {@code /home}, {@code /radar/history} y el radar del líder, y 15 en Mi Radar; la cuenta, 4.
 *
 * <p>Cuenta las sentencias con el {@link MedidorDeConsultas} (a nivel JDBC: ve JPA y {@code JdbcClient}), solo las del hilo
 * del pedido. Usa la misma configuración que {@code HomeMensajeDelSemaforoIT}: comparte su contexto de Spring.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({TestcontainersConfiguration.class, MedidorDeConsultas.class})
class ContextoDeLaPersonaUnaVezPorPedidoIT {

    private static final Instant LUNES_10_LIMA = Instant.parse("2026-10-19T15:00:00Z");
    private static final LocalDate INICIO_DIA_20 = LocalDate.of(2026, 9, 30);

    /** {@code ConsultarResumenParticipacionPersistenceAdapter.QUERY_RESUMEN} (la de una persona, no la de varias). */
    private static final Predicate<String> RESUMEN_DE_LA_PARTICIPACION = sql -> sql.contains("AS inscrito")
            && sql.contains("WHERE u.id = ?");
    /** {@code UserPersistenceAdapter.byId}: la cuenta por su clave. */
    private static final Predicate<String> CUENTA_POR_ID = sql -> {
        String s = sql.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
        return s.contains("from renaser.usuarios uje1_0 where uje1_0.id=?");
    };
    /** {@code PertenenciaJdbcAdapter.de}: la formación de la persona. */
    private static final Predicate<String> PERTENENCIA = sql -> sql.contains("AS activado") && sql.contains("WHERE u.id = ?");

    @LocalServerPort
    private int puerto;
    @Autowired
    private SessionRepository<? extends Session> sesiones;
    @Autowired
    private JdbcClient jdbcClient;
    @Autowired
    private RelojDePrueba reloj;
    @Autowired
    private org.springframework.jdbc.core.JdbcTemplate jdbc;

    private final HttpClient http = HttpClient.newHttpClient();
    private final List<UUID> usuarios = new ArrayList<>();
    private UUID aprendiz;
    private UUID admin;

    @BeforeEach
    void sembrar() {
        reloj.fijar(LUNES_10_LIMA);
        aprendiz = usuario("APRENDIZ");
        jdbcClient.sql("""
                        INSERT INTO renaser.participantes_programa (usuario_id, dia_programa, fecha_inicio,
                                                                    programa_activado_en, timezone)
                        VALUES (:id, 20, :inicio, :activado, 'America/Lima')
                        """)
                .param("id", aprendiz).param("inicio", INICIO_DIA_20)
                .param("activado", Timestamp.from(Instant.parse("2026-09-25T15:00:00Z"))).update();
        admin = usuario("ADMIN");
        com.renaser.os.FormacionesDePrueba.alPersonalLeAsignaLaEscuela(jdbc, admin, "ADMIN");
    }

    @AfterEach
    void limpiar() {
        usuarios.reversed().forEach(id -> jdbcClient.sql("DELETE FROM renaser.usuarios WHERE id = :id")
                .param("id", id).update());
    }

    @ParameterizedTest(name = "{0}: la participación, la cuenta y la pertenencia, una vez cada una")
    @ValueSource(strings = {"/api/v1/home", "/api/v1/radar/history", "/api/v1/radar/mi-radar",
            "/api/v1/leadership/people/{aprendiz}/radar"})
    void elContextoDeLaPersonaSeLeeUnaVez(String ruta) throws Exception {
        boolean delLider = ruta.contains("{aprendiz}");
        String pedida = ruta.replace("{aprendiz}", aprendiz.toString());
        String sesion = sesionDe(delLider ? admin : aprendiz);

        MedidorDeConsultas.reiniciar();
        HttpResponse<String> respuesta = get(pedida, sesion);
        List<String> delPedido = MedidorDeConsultas.sentencias().stream()
                .filter(MedidorDeConsultas.Sentencia::esDeUnPedidoHttp).map(MedidorDeConsultas.Sentencia::sql).toList();

        assertThat(respuesta.statusCode()).as(respuesta.body()).isEqualTo(200);
        assertThat(delPedido.stream().filter(RESUMEN_DE_LA_PARTICIPACION).count())
                .as("resumen de la participación en %s (antes 4–15)", ruta).isLessThanOrEqualTo(delLider ? 2 : 1);
        assertThat(delPedido.stream().filter(CUENTA_POR_ID).count())
                .as("la cuenta por id en %s (antes 3–4)", ruta).isLessThanOrEqualTo(delLider ? 2 : 1);
        assertThat(delPedido.stream().filter(PERTENENCIA).count())
                .as("la pertenencia a formaciones en %s", ruta).isLessThanOrEqualTo(delLider ? 2 : 1);
    }

    private UUID usuario(String rol) {
        UUID id = UUID.randomUUID();
        jdbcClient.sql("""
                        INSERT INTO renaser.usuarios (id, email, nombre_completo, rol, estado)
                        VALUES (:id, :email, :nombre, CAST(:rol AS renaser.rol_usuario), 'ACTIVO')
                        """)
                .param("id", id).param("email", id + "@renaser.test").param("nombre", "Contexto " + rol).param("rol", rol)
                .update();
        usuarios.add(id);
        return id;
    }

    private HttpResponse<String> get(String ruta, String sesion) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + puerto + ruta))
                .header("X-Auth-Token", sesion).GET().build(), HttpResponse.BodyHandlers.ofString());
    }

    private String sesionDe(UUID usuario) {
        return guardarSesion(sesiones, usuario);
    }

    private static <S extends Session> String guardarSesion(SessionRepository<S> repositorio, UUID usuario) {
        S sesion = repositorio.createSession();
        SecurityContext contexto = SecurityContextHolder.createEmptyContext();
        contexto.setAuthentication(new UsernamePasswordAuthenticationToken(usuario.toString(), null, List.of()));
        sesion.setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY, contexto);
        repositorio.save(sesion);
        return sesion.getId();
    }
}
