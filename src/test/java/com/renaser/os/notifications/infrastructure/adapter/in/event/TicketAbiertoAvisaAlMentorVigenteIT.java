package com.renaser.os.notifications.infrastructure.adapter.in.event;

import com.renaser.os.EventosPendientes;
import com.renaser.os.FormacionesDePrueba;
import com.renaser.os.RelojDePrueba;
import com.renaser.os.TestcontainersConfiguration;
import com.renaser.os.shared.domain.UserId;
import com.renaser.os.support.application.ports.in.ticketmentor.AbrirTicketMentorUseCase;
import com.renaser.os.support.application.ports.in.ticketmentor.AbrirTicketMentorUseCase.AbrirTicketMentorCommand;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Issue #169 (misma causa que #167): a quién le llega el aviso «Nueva consulta de un aprendiz» cuando se abre un ticket de mentoría. Tiene
 * que llegarle a quien acompaña HOY al aprendiz según la asignación vigente del grupo, no al que nombre
 * {@code participantes_programa.mentor_id}, que puede estar vacío (el aviso no le llegaba a nadie) o ser de un mentor anterior (le llegaba
 * a quien ya no lo acompaña).
 *
 * <p>Contra Postgres de verdad y por el camino completo: se abre el ticket, sale el evento por el outbox de Modulith y el oyente emite.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class TicketAbiertoAvisaAlMentorVigenteIT {

    private static final Instant AHORA = Instant.parse("2027-03-10T15:00:00Z");

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private RelojDePrueba reloj;
    @Autowired
    private AbrirTicketMentorUseCase abrir;

    private final List<UUID> usuarios = new ArrayList<>();
    private final List<UUID> grupos = new ArrayList<>();
    private UUID cohorte;

    private UUID grupoDeAna;
    private UUID ana;

    @BeforeEach
    void sembrar() {
        reloj.fijar(AHORA);
        cohorte = UUID.randomUUID();
        jdbc.update("INSERT INTO renaser.cohortes (id, nombre, fecha_inicio) VALUES (?, 'Cohorte aviso #169', DATE '2027-03-01')", cohorte);
        grupoDeAna = grupo("Fenix aviso 169");
        // Ana NO tiene mentor_id en participantes_programa: es el caso del issue.
        ana = aprendiz(grupoDeAna, null);
    }

    @AfterEach
    void limpiar() {
        EventosPendientes.esperarQueTerminen(jdbc);
        usuarios.forEach(id -> jdbc.update("DELETE FROM renaser.tickets_mentor WHERE participante_id = ?", id));
        usuarios.forEach(id -> jdbc.update("DELETE FROM renaser.notificaciones WHERE usuario_id = ?", id));
        grupos.forEach(id -> jdbc.update("DELETE FROM renaser.celulas WHERE id = ?", id));
        usuarios.forEach(id -> jdbc.update("DELETE FROM renaser.formaciones_personal WHERE usuario_id = ?", id));
        usuarios.reversed().forEach(id -> jdbc.update("DELETE FROM renaser.usuarios WHERE id = ?", id));
        jdbc.update("DELETE FROM renaser.politicas_mentoria WHERE cohorte_id = ?", cohorte);
        jdbc.update("DELETE FROM renaser.cohortes WHERE id = ?", cohorte);
    }

    @Test
    @DisplayName("el aviso le llega al mentor que acompaña hoy aunque mentor_id esté vacío; al de otro grupo no")
    void leLlegaAlMentorVigente() {
        UUID mentor = mentor();
        asignar(grupoDeAna, mentor, "MENTOR", "2027-03-01", null);
        UUID otroGrupo = grupo("Otro aviso 169");
        UUID otroMentor = mentor();
        asignar(otroGrupo, otroMentor, "MENTOR", "2027-03-01", null);

        abrirTicket(ana);

        assertThat(avisos(mentor)).isEqualTo(1);
        assertThat(avisos(otroMentor)).isZero();
    }

    @Test
    @DisplayName("tras una rotación el aviso le llega al mentor de hoy y no al anterior, aunque mentor_id todavía nombre al anterior")
    void leLlegaAlDeHoyYNoAlAnterior() {
        UUID anterior = mentor();
        asignar(grupoDeAna, anterior, "MENTOR", "2027-02-15", "2027-03-05");
        jdbc.update("UPDATE renaser.participantes_programa SET mentor_id = ? WHERE usuario_id = ?", anterior, ana);
        UUID actual = mentor();
        asignar(grupoDeAna, actual, "MENTOR", "2027-03-05", null);

        abrirTicket(ana);

        assertThat(avisos(actual)).isEqualTo(1);
        assertThat(avisos(anterior)).isZero();
    }

    @Test
    @DisplayName("en la recepción el aviso le llega a la guía que acompaña hoy")
    void leLlegaALaGuia() {
        UUID recepcion = grupo("Recepción aviso 169");
        jdbc.update("UPDATE renaser.celulas SET tipo = CAST('RECEPCION' AS renaser.tipo_celula) WHERE id = ?", recepcion);
        UUID nuevo = aprendiz(recepcion, null);
        UUID guia = mentor();
        asignar(recepcion, guia, "GUIA", "2027-03-01", null);

        abrirTicket(nuevo);

        assertThat(avisos(guia)).isEqualTo(1);
    }

    @Test
    @DisplayName("sin nadie que acompañe al aprendiz (no tiene grupo) no se avisa a nadie, aunque mentor_id nombre a un mentor: el puntero no es respaldo")
    void sinGrupoNoSeAvisaANadie() {
        UUID otroGrupo = grupo("Otro aviso 169");
        UUID mentorConPuntero = mentor();
        asignar(otroGrupo, mentorConPuntero, "MENTOR", "2027-03-01", null);
        UUID sinGrupo = usuario("APRENDIZ");
        jdbc.update("INSERT INTO renaser.participantes_programa (usuario_id, dia_programa, fecha_inicio, timezone, mentor_id) "
                + "VALUES (?, 10, DATE '2027-03-01', 'America/Lima', ?)", sinGrupo, mentorConPuntero);

        abrirTicket(sinGrupo);

        assertThat(avisos(mentorConPuntero)).isZero();
    }

    // ── Acciones y semilla ──────────────────────────────────────────────────

    private void abrirTicket(UUID aprendiz) {
        abrir.abrir(new AbrirTicketMentorCommand(UserId.of(aprendiz), "Bloqueo", "Intento", "Impacto"));
        EventosPendientes.esperarQueTerminen(jdbc);
    }

    private int avisos(UUID usuario) {
        Integer n = jdbc.queryForObject("SELECT count(*) FROM renaser.notificaciones WHERE usuario_id = ? AND tipo = 'TICKET_ABIERTO'",
                Integer.class, usuario);
        return n == null ? 0 : n;
    }

    private UUID usuario(String rol) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO renaser.usuarios (id, email, nombre_completo, rol, estado) "
                + "VALUES (?, ?, ?, CAST(? AS renaser.rol_usuario), 'ACTIVO')", id, id + "@aviso-169.test", rol + " de prueba", rol);
        usuarios.add(id);
        return id;
    }

    private UUID mentor() {
        UUID id = usuario("MENTOR");
        jdbc.update("INSERT INTO renaser.perfiles_mentor (usuario_id) VALUES (?)", id);
        // Lo que hace la aplicación al dar de alta al personal: sin su formación activa no acompaña ningún grupo (spec 022).
        FormacionesDePrueba.alPersonalLeAsignaLaEscuela(jdbc, id, "MENTOR");
        return id;
    }

    private UUID grupo(String nombre) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO renaser.celulas (id, nombre, cohorte_id, tipo, periodo_inicio, periodo_fin) "
                + "VALUES (?, ?, ?, CAST('REGULAR' AS renaser.tipo_celula), DATE '2027-03-01', DATE '2027-04-30')", id, nombre, cohorte);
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
                hasta == null ? null : hasta + "T00:00:00Z", "aviso-169|" + id);
    }
}
