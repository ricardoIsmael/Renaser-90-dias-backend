package com.renaser.os.points.infrastructure.adapter.in.rest.home;

import com.renaser.os.FormacionesDePrueba;
import com.renaser.os.TestcontainersConfiguration;
import com.renaser.os.calendar.application.ports.in.audiencia.PedidoDeAudiencia;
import com.renaser.os.calendar.application.ports.in.evento.CrearEventoUseCase.CrearEventoCommand;
import com.renaser.os.calendar.application.ports.in.evento.ListarEventosParaVisorUseCase;
import com.renaser.os.calendar.application.ports.in.meet.EventosConMeetUseCase;
import com.renaser.os.calendar.domain.model.evento.RolUsuario;
import com.renaser.os.calendar.domain.model.evento.TipoAudiencia;
import com.renaser.os.calendar.domain.model.evento.TipoEvento;
import com.renaser.os.calendar.domain.model.evento.TipoUbicacion;
import com.renaser.os.calendar.domain.model.evento.audiencia.ParteDeAudiencia;
import com.renaser.os.calendar.domain.model.evento.audiencia.TipoDeParte;
import com.renaser.os.points.api.ProximoEventoFinder;
import com.renaser.os.shared.domain.Formacion;
import com.renaser.os.shared.domain.UserId;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Plan de escala, foco 5 (A-3, E-705): el «Próximo evento» de {@code GET /api/v1/home} ({@link ProximoEventoFinder}) y la lista de
 * {@code GET /api/v1/calendar/events} ({@link ListarEventosParaVisorUseCase}) cuestan las MISMAS sentencias con 3 eventos de cada tipo que con 20.
 * Con el código anterior esta misma prueba medía 49 → 202 en {@code /home} y 40 → 193 en el calendario (por HTTP). Antes, cada evento de un grupo ajeno costaba tres consultas ({@code perteneceHoy}: el grupo,
 * su política y sus asignaciones), cada Mentoría del Alquimista una lectura del semáforo y cada evento con audiencia elegida de un grupo otra vez
 * la pertenencia: con 17 eventos más de cada tipo, decenas de sentencias más por pedido.
 *
 * <p>Los eventos de cada tipo son los que más crecen con el programa: sesiones de grupo (una por grupo y por semana), mentorías del Alquimista
 * y convocatorias del líder a un grupo. Cada sesión de grupo es de un grupo DISTINTO, para que la prueba no pase por recordar la respuesta de
 * un mismo grupo. Cuenta con el {@link MedidorDeConsultas} (a nivel JDBC: JPA y {@code JdbcClient}) solo las sentencias del hilo de la prueba,
 * llamando a los casos de uso que esos endpoints usan: así mide justo lo que depende de los eventos y no suma pedidos HTTP con 60 eventos a la
 * medición por endpoint del CI (sus topes salen de las IT de siempre). Usa la misma configuración que {@code HomeMensajeDelSemaforoIT}: comparte
 * su contexto de Spring.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({TestcontainersConfiguration.class, MedidorDeConsultas.class})
class HoyYCalendarioSinConsultaPorEventoIT {

    private static final ZoneId LIMA = ZoneId.of("America/Lima");

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private EventosConMeetUseCase eventos;
    @Autowired
    private ProximoEventoFinder proximoEvento;
    @Autowired
    private ListarEventosParaVisorUseCase listar;

    private final List<UUID> usuarios = new ArrayList<>();
    private final List<UUID> grupos = new ArrayList<>();
    private final List<UUID> creados = new ArrayList<>();
    private UUID cohorte;
    private UserId admin;
    private UserId lider;
    private UserId aprendiz;
    private Instant base;
    private int orden;

    @BeforeEach
    void sembrar() {
        base = Instant.now().plus(Duration.ofHours(2)).truncatedTo(ChronoUnit.MINUTES);
        orden = 0;
        cohorte = UUID.randomUUID();
        jdbc.update("INSERT INTO renaser.cohortes (id, nombre, fecha_inicio) VALUES (?, 'Cohorte invariancia', ?)", cohorte,
                LocalDate.now(LIMA).minusDays(10));
        admin = usuario("ADMIN");
        lider = usuario("LIDER_MENTORES");
        UUID suGrupo = grupo();
        aprendiz = usuario("APRENDIZ");
        jdbc.update("""
                INSERT INTO renaser.participantes_programa (usuario_id, dia_programa, timezone, celula_id, fecha_inicio, programa_activado_en)
                VALUES (?, 10, 'America/Lima', ?, ?, now())
                """, aprendiz.value(), suGrupo, LocalDate.now(LIMA).minusDays(9));
        jdbc.update("""
                INSERT INTO renaser.asignaciones_celula (celula_id, usuario_id, funcion, inicio, motivo, clave_operacion)
                VALUES (?, ?, 'APRENDIZ', now() - interval '1 day', 'ADMINISTRATIVO', ?)
                """, suGrupo, aprendiz.value(), "prueba-" + UUID.randomUUID());
        for (int atras = 1; atras <= 7; atras++) {
            jdbc.update("""
                    INSERT INTO renaser.semaforo_dias (participante_id, fecha, habitos_programados, habitos_cumplidos,
                                                       objetivos_programados, objetivos_cumplidos, calculado_en)
                    VALUES (?, ?, 10, 10, 0, 0, now())
                    """, aprendiz.value(), LocalDate.now(LIMA).minusDays(atras));
        }
    }

    @AfterEach
    void limpiar() {
        creados.forEach(id -> jdbc.update("DELETE FROM renaser.eventos WHERE id = ?", id));
        usuarios.forEach(id -> jdbc.update("DELETE FROM renaser.eventos WHERE creado_por = ?", id));
        usuarios.forEach(id -> jdbc.update("DELETE FROM renaser.semaforo_dias WHERE participante_id = ?", id));
        grupos.forEach(id -> jdbc.update("DELETE FROM renaser.asignaciones_celula WHERE celula_id = ?", id));
        usuarios.forEach(id -> jdbc.update("DELETE FROM renaser.participantes_programa WHERE usuario_id = ?", id));
        grupos.forEach(id -> jdbc.update("DELETE FROM renaser.celulas WHERE id = ?", id));
        usuarios.forEach(id -> jdbc.update("DELETE FROM renaser.formaciones_personal WHERE usuario_id = ?", id));
        usuarios.forEach(id -> jdbc.update("DELETE FROM renaser.usuarios WHERE id = ?", id));
        jdbc.update("DELETE FROM renaser.cohortes WHERE id = ?", cohorte);
        usuarios.clear();
        grupos.clear();
        creados.clear();
    }

    @Test
    @DisplayName("foco 5: el «Próximo evento» de Hoy y la lista del calendario cuestan las mismas sentencias con 3 eventos de cada tipo que con 20")
    void elCostoNoCreceConLosEventos() {
        sembrarEventos(3);
        // La primera llamada calienta lo que se lee una vez por proceso (catálogos): no es lo que se mide.
        assertThat(proximoEvento.proximoEventoDe(aprendiz)).as("el aprendiz ve la Mentoría del Alquimista (está en verde)").isPresent();
        listar.listar(aprendiz, Instant.now(), Instant.now().plus(Duration.ofDays(3)));
        long hoyConPocos = sentencias(() -> proximoEvento.proximoEventoDe(aprendiz));
        long calendarioConPocos = sentencias(this::listarTresDias);
        int visiblesConPocos = listarTresDias().size();

        sembrarEventos(17);
        long hoyConMuchos = sentencias(() -> proximoEvento.proximoEventoDe(aprendiz));
        long calendarioConMuchos = sentencias(this::listarTresDias);

        assertThat(listarTresDias()).as("el aprendiz ve más eventos (las 20 mentorías), no los de grupos ajenos").hasSize(visiblesConPocos + 17);
        assertThat(hoyConPocos).as("hubo sentencias que contar").isPositive();
        assertThat(hoyConMuchos).as("sentencias del «Próximo evento» con 20 eventos de cada tipo contra 3 (antes crecía con cada evento)")
                .isEqualTo(hoyConPocos);
        assertThat(calendarioConMuchos).as("sentencias de la lista del calendario con 20 eventos de cada tipo contra 3").isEqualTo(calendarioConPocos);
    }

    private List<?> listarTresDias() {
        Instant desde = Instant.now();
        return listar.listar(aprendiz, desde, desde.plus(Duration.ofDays(3)));
    }

    /** Las sentencias que manda a la base {@code accion}, solo las de este hilo (las tareas programadas del contexto escriben aparte). */
    private static long sentencias(Runnable accion) {
        String hilo = Thread.currentThread().getName();
        MedidorDeConsultas.reiniciar();
        accion.run();
        return MedidorDeConsultas.sentencias().stream().filter(sentencia -> sentencia.hilo().equals(hilo)).count();
    }

    /**
     * {@code cuantos} eventos de cada tipo: una sesión del grupo de un grupo NUEVO (ajeno al aprendiz), una Mentoría del Alquimista para todos
     * (el semáforo del aprendiz) y una convocatoria del líder a otro grupo nuevo.
     */
    private void sembrarEventos(int cuantos) {
        for (int i = 0; i < cuantos; i++) {
            deAdmin(TipoEvento.SESION_ESPECIAL, TipoAudiencia.CELULA, grupo());
            deAdmin(TipoEvento.MENTORIA_ALQUIMISTA, TipoAudiencia.TODOS, null);
            UUID id = eventos.crear(new CrearEventoCommand(lider, "Convocatoria " + orden, null, siguienteInicio(), 60, LIMA, TipoUbicacion.MEET,
                    "https://meet.google.com/abc-defg-hij", TipoAudiencia.SELECCION, null, null, null, TipoEvento.SESION_PERSONALIZADA, false, false,
                    false, null, Set.of(), List.of(), null, null,
                    new PedidoDeAudiencia(List.of(new ParteDeAudiencia(TipoDeParte.GRUPO, conUnAprendiz(grupo()), null)), false)))
                    .evento().evento().id().value();
            creados.add(id);
        }
    }

    private void deAdmin(TipoEvento tipo, TipoAudiencia audiencia, UUID grupo) {
        UUID id = eventos.crear(new CrearEventoCommand(admin, "Invariancia " + orden, null, siguienteInicio(), 60, LIMA, TipoUbicacion.MEET,
                "https://meet.google.com/abc-defg-hij", audiencia, null, null, grupo, tipo, false, false, false, null, Set.<RolUsuario>of(),
                List.of(), Formacion.ESCUELA, null, null)).evento().evento().id().value();
        creados.add(id);
    }

    private Instant siguienteInicio() {
        return base.plus(Duration.ofMinutes(5L * orden++));
    }

    private UUID grupo() {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO renaser.celulas (id, nombre, cohorte_id) VALUES (?, ?, ?)", id, "Grupo " + id.toString().substring(0, 6), cohorte);
        grupos.add(id);
        return id;
    }

    /** La convocatoria a un grupo vacío se rechaza (FR-005): el grupo lleva un aprendiz que no es el que mira. */
    private UUID conUnAprendiz(UUID grupo) {
        UserId otro = usuario("APRENDIZ");
        jdbc.update("""
                INSERT INTO renaser.participantes_programa (usuario_id, dia_programa, timezone, celula_id, fecha_inicio, programa_activado_en)
                VALUES (?, 10, 'America/Lima', ?, ?, now())
                """, otro.value(), grupo, LocalDate.now(LIMA).minusDays(9));
        jdbc.update("""
                INSERT INTO renaser.asignaciones_celula (celula_id, usuario_id, funcion, inicio, motivo, clave_operacion)
                VALUES (?, ?, 'APRENDIZ', now() - interval '1 day', 'ADMINISTRATIVO', ?)
                """, grupo, otro.value(), "prueba-" + UUID.randomUUID());
        return grupo;
    }

    private UserId usuario(String rol) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO renaser.usuarios (id, email, nombre_completo, rol, estado) VALUES (?, ?, ?, CAST(? AS renaser.rol_usuario), 'ACTIVO')",
                id, "invariancia-" + id + "@renaser.test", "Invariancia " + rol, rol);
        FormacionesDePrueba.alPersonalLeAsignaLaEscuela(jdbc, id, rol);
        usuarios.add(id);
        return UserId.of(id);
    }
}
