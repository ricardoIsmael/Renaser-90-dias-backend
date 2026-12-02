package com.renaser.os.support.infrastructure.adapter.in.rest.ticketmentor;

import com.renaser.os.FormacionesDePrueba;
import com.renaser.os.RelojDePrueba;
import com.renaser.os.TestcontainersConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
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
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Issue #169 (misma causa que #167): quién puede responder y archivar el ticket de mentoría de un aprendiz. La fuente de verdad es la
 * asignación vigente del grupo ({@code asignaciones_celula}, la misma con la que el mentor ve su lista de «los míos»), no
 * {@code participantes_programa.mentor_id}, que puede estar vacío o ser de un mentor anterior.
 *
 * <p>Sobre el Tomcat real, con sesión de verdad y Postgres con las filas sembradas.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
class TicketDelMentorVigenteIT {

    private static final Instant AHORA = Instant.parse("2027-03-10T15:00:00Z");
    private static final String RESPUESTA = "{\"mentorAnswer\":\"Prueba con una sola cosa\"}";

    @LocalServerPort
    private int puerto;
    @Autowired
    private SessionRepository<? extends Session> sesiones;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private RelojDePrueba reloj;

    private final HttpClient http = HttpClient.newHttpClient();
    private final List<UUID> usuarios = new ArrayList<>();
    private final List<UUID> grupos = new ArrayList<>();
    private UUID cohorte;

    private UUID grupoDeAna;
    private UUID ana;
    private UUID ticketDeAna;

    @BeforeEach
    void sembrar() {
        reloj.fijar(AHORA);
        cohorte = UUID.randomUUID();
        jdbc.update("INSERT INTO renaser.cohortes (id, nombre, fecha_inicio) VALUES (?, 'Cohorte #169', DATE '2027-03-01')", cohorte);
        grupoDeAna = grupo("REGULAR", "Fenix 169");
        // Ana NO tiene mentor_id en participantes_programa: es el caso del issue.
        ana = aprendiz(grupoDeAna, null);
        ticketDeAna = ticket(ana);
    }

    @AfterEach
    void limpiar() {
        usuarios.forEach(id -> jdbc.update("DELETE FROM renaser.tickets_mentor WHERE participante_id = ?", id));
        usuarios.forEach(id -> jdbc.update("DELETE FROM renaser.notificaciones WHERE usuario_id = ?", id));
        grupos.forEach(id -> jdbc.update("DELETE FROM renaser.celulas WHERE id = ?", id));
        usuarios.forEach(id -> jdbc.update("DELETE FROM renaser.formaciones_personal WHERE usuario_id = ?", id));
        usuarios.reversed().forEach(id -> jdbc.update("DELETE FROM renaser.usuarios WHERE id = ?", id));
        jdbc.update("DELETE FROM renaser.politicas_mentoria WHERE cohorte_id = ?", cohorte);
        jdbc.update("DELETE FROM renaser.cohortes WHERE id = ?", cohorte);
    }

    @Test
    @DisplayName("el mentor que acompaña HOY responde y archiva el ticket de su aprendiz aunque mentor_id esté vacío")
    void elMentorVigenteResponde() throws Exception {
        UUID mentor = mentor("MENTOR");
        asignar(grupoDeAna, mentor, "MENTOR", "2027-03-01", null);

        assertThat(responder(ticketDeAna, mentor).statusCode()).isEqualTo(200);
        assertThat(archivar(ticketDeAna, mentor).statusCode()).isEqualTo(200);
    }

    @Test
    @DisplayName("la guía de la recepción que acompaña hoy al aprendiz también responde su ticket")
    void laGuiaVigenteResponde() throws Exception {
        UUID recepcion = grupo("RECEPCION", "Recepción 169");
        UUID nuevo = aprendiz(recepcion, null);
        UUID guia = mentor("GUIA_APRENDIZ");
        asignar(recepcion, guia, "GUIA", "2027-03-01", null);

        assertThat(responder(ticket(nuevo), guia).statusCode()).isEqualTo(200);
    }

    @Test
    @DisplayName("un mentor de OTRO grupo recibe 403 al responder y al archivar")
    void elMentorDeOtroGrupoRecibe403() throws Exception {
        UUID mentorDeAna = mentor("MENTOR");
        asignar(grupoDeAna, mentorDeAna, "MENTOR", "2027-03-01", null);
        UUID otroGrupo = grupo("REGULAR", "Otro 169");
        UUID otroMentor = mentor("MENTOR");
        asignar(otroGrupo, otroMentor, "MENTOR", "2027-03-01", null);
        assertThat(responder(ticketDeAna, mentorDeAna).statusCode()).isEqualTo(200);

        assertThat(responder(ticketDeAna, otroMentor).statusCode()).isEqualTo(403);
        assertThat(archivar(ticketDeAna, otroMentor).statusCode()).isEqualTo(403);
    }

    @Test
    @DisplayName("un mentor que ROTÓ (asignación cerrada) recibe 403 aunque participantes_programa.mentor_id todavía lo nombre; el de hoy responde")
    void elMentorRotadoRecibe403() throws Exception {
        UUID rotado = mentor("MENTOR");
        asignar(grupoDeAna, rotado, "MENTOR", "2027-02-15", "2027-03-05");
        jdbc.update("UPDATE renaser.participantes_programa SET mentor_id = ? WHERE usuario_id = ?", rotado, ana);
        UUID actual = mentor("MENTOR");
        asignar(grupoDeAna, actual, "MENTOR", "2027-03-05", null);
        assertThat(responder(ticketDeAna, actual).statusCode()).isEqualTo(200);

        assertThat(responder(ticketDeAna, rotado).statusCode()).isEqualTo(403);
        assertThat(archivar(ticketDeAna, rotado).statusCode()).isEqualTo(403);
        assertThat(archivar(ticketDeAna, actual).statusCode()).isEqualTo(200);
    }

    @Test
    @DisplayName("sin asignación vigente (el aprendiz no tiene grupo) nadie opera su ticket aunque mentor_id nombre a un mentor: el puntero no es respaldo")
    void sinGrupoElPunteroNoAutoriza() throws Exception {
        UUID otroGrupo = grupo("REGULAR", "Otro 169");
        UUID mentorConPuntero = mentor("MENTOR");
        asignar(otroGrupo, mentorConPuntero, "MENTOR", "2027-03-01", null);
        UUID sinGrupo = usuario("APRENDIZ");
        jdbc.update("INSERT INTO renaser.participantes_programa (usuario_id, dia_programa, fecha_inicio, timezone, mentor_id) "
                + "VALUES (?, 10, DATE '2027-03-01', 'America/Lima', ?)", sinGrupo, mentorConPuntero);

        assertThat(responder(ticket(sinGrupo), mentorConPuntero).statusCode()).isEqualTo(403);
    }

    // ── Pedido y semilla ────────────────────────────────────────────────────

    private HttpResponse<String> responder(UUID ticket, UUID actor) throws Exception {
        return post("/api/v1/tickets/" + ticket + "/answer", RESPUESTA, actor);
    }

    private HttpResponse<String> archivar(UUID ticket, UUID actor) throws Exception {
        return post("/api/v1/tickets/" + ticket + "/save-to-library", "", actor);
    }

    private HttpResponse<String> post(String ruta, String cuerpo, UUID actor) throws Exception {
        HttpRequest pedido = HttpRequest.newBuilder(URI.create("http://localhost:" + puerto + ruta))
                .header("X-Auth-Token", guardarSesion(sesiones, actor)).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(cuerpo)).build();
        return http.send(pedido, HttpResponse.BodyHandlers.ofString());
    }

    private static <S extends Session> String guardarSesion(SessionRepository<S> repositorio, UUID usuario) {
        S sesion = repositorio.createSession();
        SecurityContext contexto = SecurityContextHolder.createEmptyContext();
        contexto.setAuthentication(new UsernamePasswordAuthenticationToken(usuario.toString(), null, List.of()));
        sesion.setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY, contexto);
        repositorio.save(sesion);
        return sesion.getId();
    }

    private UUID usuario(String rol) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO renaser.usuarios (id, email, nombre_completo, rol, estado) "
                + "VALUES (?, ?, ?, CAST(? AS renaser.rol_usuario), 'ACTIVO')", id, id + "@tickets-169.test", rol + " de prueba", rol);
        usuarios.add(id);
        return id;
    }

    private UUID mentor(String rol) {
        UUID id = usuario(rol);
        jdbc.update("INSERT INTO renaser.perfiles_mentor (usuario_id) VALUES (?)", id);
        // Lo que hace la aplicación al dar de alta al personal: sin su formación activa no acompaña ningún grupo (spec 022).
        FormacionesDePrueba.alPersonalLeAsignaLaEscuela(jdbc, id, rol);
        return id;
    }

    private UUID grupo(String tipo, String nombre) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO renaser.celulas (id, nombre, cohorte_id, tipo, periodo_inicio, periodo_fin) "
                + "VALUES (?, ?, ?, CAST(? AS renaser.tipo_celula), DATE '2027-03-01', DATE '2027-04-30')", id, nombre, cohorte, tipo);
        grupos.add(id);
        return id;
    }

    /** Un aprendiz de ese grupo, con su fila del programa y {@code mentor_id} como diga la prueba. */
    private UUID aprendiz(UUID grupo, UUID mentorId) {
        UUID id = usuario("APRENDIZ");
        jdbc.update("INSERT INTO renaser.participantes_programa (usuario_id, dia_programa, fecha_inicio, timezone, celula_id, mentor_id) "
                + "VALUES (?, 10, DATE '2027-03-01', 'America/Lima', ?, ?)", id, grupo, mentorId);
        asignar(grupo, id, "APRENDIZ", "2027-03-01", null);
        return id;
    }

    private void asignar(UUID grupo, UUID usuario, String funcion, String desde, String hasta) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO renaser.asignaciones_celula (id, celula_id, usuario_id, funcion, inicio, fin, motivo, clave_operacion) "
                + "VALUES (?, ?, ?, CAST(? AS renaser.funcion_acompanamiento), CAST(? AS timestamptz), CAST(? AS timestamptz), "
                + "'ADMINISTRATIVO', ?)", id, grupo, usuario, funcion, desde + "T00:00:00Z",
                hasta == null ? null : hasta + "T00:00:00Z", "ticket-169|" + id);
    }

    private UUID ticket(UUID participante) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO renaser.tickets_mentor (id, participante_id, descripcion_bloqueo, soluciones_intentadas, impacto_meta_smart, creado_en) "
                + "VALUES (?, ?, 'Bloqueo', 'Intento', 'Impacto', CAST('2027-03-09T10:00:00Z' AS timestamptz))", id, participante);
        return id;
    }
}
