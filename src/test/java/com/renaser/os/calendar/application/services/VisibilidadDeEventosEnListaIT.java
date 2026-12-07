package com.renaser.os.calendar.application.services;

import com.renaser.os.FormacionesDePrueba;
import com.renaser.os.TestcontainersConfiguration;
import com.renaser.os.calendar.application.ports.in.audiencia.PedidoDeAudiencia;
import com.renaser.os.calendar.application.ports.in.evento.CrearEventoUseCase.CrearEventoCommand;
import com.renaser.os.calendar.application.ports.in.evento.ListarEventosParaVisorUseCase;
import com.renaser.os.calendar.application.ports.in.meet.EventosConMeetUseCase;
import com.renaser.os.calendar.application.ports.out.celula.ConsultarPertenenciaAGrupoPort;
import com.renaser.os.calendar.application.ports.out.celula.GruposDeHoyPort;
import com.renaser.os.calendar.application.ports.out.evento.LoadEventoPort;
import com.renaser.os.calendar.application.ports.out.participante.ConsultarProgresoParticipanteCalendarPort.ProgresoParticipanteCalendar;
import com.renaser.os.calendar.domain.model.evento.EventoId;
import com.renaser.os.calendar.domain.model.evento.RolUsuario;
import com.renaser.os.calendar.domain.model.evento.TipoAudiencia;
import com.renaser.os.calendar.domain.model.evento.TipoEvento;
import com.renaser.os.calendar.domain.model.evento.TipoUbicacion;
import com.renaser.os.calendar.domain.model.evento.audiencia.ColorDeAudiencia;
import com.renaser.os.calendar.domain.model.evento.audiencia.ParteDeAudiencia;
import com.renaser.os.calendar.domain.model.evento.audiencia.TipoDeParte;
import com.renaser.os.points.api.ProximoEventoFinder;
import com.renaser.os.shared.domain.AlcanceDeFormacion;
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
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Plan de escala, foco 5 (A-3, E-705): la lista de eventos de Hoy («Próximo evento») y del calendario ya no pregunta por cada evento lo que no depende
 * del evento; lo resuelve UNA vez por lista ({@link ContextoDeAcceso}) y lee los grupos del visor de una vez ({@link GruposDeHoyPort}).
 *
 * <p>Esta prueba deja escrito que el arreglo no cambió quién ve qué. Contra Postgres de verdad y con los adaptadores reales (grupos de
 * {@code community}, semáforo de {@code points}, cuentas y formaciones de {@code users}), para cada visor de una grilla —administración,
 * alquimista, líder, dos mentores, aprendiz en verde y en rojo, aprendiz con un grupo adicional, aprendiz sin grupo y aprendiz de un grupo que ya
 * terminó— el conjunto de eventos que devuelve la lista es IDÉNTICO al que da el camino viejo: evento por evento, con cada pregunta al puerto
 * ({@link ContextoDeAcceso#directo}). Los eventos cubren los tipos de audiencia: para todos, por roles, de grupo (propio, ajeno, adicional y
 * terminado), la Mentoría del Alquimista (semáforo) y audiencias elegidas (los alumnos de un mentor, un color y una persona, un grupo).
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class VisibilidadDeEventosEnListaIT {

    private static final ZoneId LIMA = ZoneId.of("America/Lima");

    @Autowired
    private EventosConMeetUseCase eventos;
    @Autowired
    private ListarEventosParaVisorUseCase listar;
    @Autowired
    private ProximoEventoFinder proximoEvento;
    @Autowired
    private AccesoEventoService acceso;
    @Autowired
    private LoadEventoPort loadEventoPort;
    @Autowired
    private ConsultarPertenenciaAGrupoPort pertenencia;
    @Autowired
    private GruposDeHoyPort gruposDeHoy;
    @Autowired
    private JdbcTemplate jdbc;

    private UUID cohorte;
    private final Map<String, UserId> visores = new LinkedHashMap<>();
    private final List<UUID> usuarios = new ArrayList<>();
    private final List<UUID> grupos = new ArrayList<>();
    private final List<UUID> creados = new ArrayList<>();
    private final Map<String, UUID> eventosPorNombre = new LinkedHashMap<>();
    private Instant base;
    private int orden;

    @BeforeEach
    void sembrar() {
        base = Instant.now().plus(Duration.ofHours(2)).truncatedTo(ChronoUnit.MINUTES);
        orden = 0;
        cohorte = UUID.randomUUID();
        jdbc.update("INSERT INTO renaser.cohortes (id, nombre, fecha_inicio) VALUES (?, 'Cohorte foco 5', ?)", cohorte,
                LocalDate.now(LIMA).minusDays(10));
        UserId admin = usuario("ADMIN");
        UserId alquimista = usuario("ALQUIMISTA");
        UserId lider = usuario("LIDER_MENTORES");
        UserId mentor = conPerfil(usuario("MENTOR"));
        UserId otroMentor = conPerfil(usuario("MENTOR"));
        UserId mentorTerminado = conPerfil(usuario("MENTOR"));
        UUID grupoA = grupo(mentor, null);
        UUID grupoB = grupo(otroMentor, null);
        UUID grupoTerminado = grupo(mentorTerminado, LocalDate.now(LIMA).minusDays(5));
        UserId verde = aprendizCon(grupoA, 10);
        UserId rojo = aprendizCon(grupoA, 2);
        UserId adicional = aprendizCon(grupoA, 7);
        asignar(grupoB, adicional, "APRENDIZ");
        UserId sinGrupo = aprendizCon(null, 10);
        UserId deGrupoTerminado = aprendizCon(null, 10);
        asignar(grupoTerminado, deGrupoTerminado, "APRENDIZ");
        visores.put("admin", admin);
        visores.put("alquimista", alquimista);
        visores.put("líder", lider);
        visores.put("mentor del grupo A", mentor);
        visores.put("mentor del grupo B", otroMentor);
        visores.put("aprendiz verde", verde);
        visores.put("aprendiz rojo", rojo);
        visores.put("aprendiz con grupo adicional", adicional);
        visores.put("aprendiz sin grupo", sinGrupo);
        visores.put("aprendiz de un grupo terminado", deGrupoTerminado);

        eventosPorNombre.put("para todos", deAdmin(admin, TipoEvento.SESION_ESPECIAL, TipoAudiencia.TODOS, null, Set.of()));
        eventosPorNombre.put("solo mentores", deAdmin(admin, TipoEvento.SESION_ESPECIAL, TipoAudiencia.ROLES, null, Set.of(RolUsuario.MENTOR)));
        eventosPorNombre.put("solo aprendices", deAdmin(admin, TipoEvento.SESION_ESPECIAL, TipoAudiencia.ROLES, null, Set.of(RolUsuario.TRAINEE)));
        eventosPorNombre.put("grupo A", deAdmin(admin, TipoEvento.SESION_ESPECIAL, TipoAudiencia.CELULA, grupoA, Set.of()));
        eventosPorNombre.put("grupo B", deAdmin(admin, TipoEvento.SESION_ESPECIAL, TipoAudiencia.CELULA, grupoB, Set.of()));
        eventosPorNombre.put("grupo terminado", deAdmin(admin, TipoEvento.SESION_ESPECIAL, TipoAudiencia.CELULA, grupoTerminado, Set.of()));
        eventosPorNombre.put("mentoría del alquimista", deAdmin(admin, TipoEvento.MENTORIA_ALQUIMISTA, TipoAudiencia.TODOS, null, Set.of()));
        eventosPorNombre.put("alumnos del mentor A", elegida(mentor, TipoEvento.SESION_ESPECIAL,
                List.of(ParteDeAudiencia.sola(TipoDeParte.MIS_ALUMNOS))));
        eventosPorNombre.put("rojos y el mentor B", elegida(lider, TipoEvento.SESION_PERSONALIZADA,
                List.of(ParteDeAudiencia.color(ColorDeAudiencia.ROJO), ParteDeAudiencia.persona(otroMentor.value()))));
        eventosPorNombre.put("el grupo B elegido", elegida(lider, TipoEvento.SESION_PERSONALIZADA,
                List.of(new ParteDeAudiencia(TipoDeParte.GRUPO, grupoB, null))));
    }

    @AfterEach
    void limpiar() {
        creados.forEach(id -> jdbc.update("DELETE FROM renaser.eventos WHERE id = ?", id));
        usuarios.forEach(id -> jdbc.update("DELETE FROM renaser.eventos WHERE creado_por = ?", id));
        usuarios.forEach(id -> jdbc.update("DELETE FROM renaser.semaforo_dias WHERE participante_id = ?", id));
        grupos.forEach(id -> jdbc.update("DELETE FROM renaser.asignaciones_celula WHERE celula_id = ?", id));
        usuarios.forEach(id -> jdbc.update("DELETE FROM renaser.participantes_programa WHERE usuario_id = ?", id));
        grupos.forEach(id -> jdbc.update("UPDATE renaser.celulas SET mentor_id = NULL WHERE id = ?", id));
        grupos.forEach(id -> jdbc.update("DELETE FROM renaser.celulas WHERE id = ?", id));
        usuarios.forEach(id -> jdbc.update("DELETE FROM renaser.perfiles_mentor WHERE usuario_id = ?", id));
        usuarios.forEach(id -> jdbc.update("DELETE FROM renaser.formaciones_personal WHERE usuario_id = ?", id));
        usuarios.forEach(id -> jdbc.update("DELETE FROM renaser.usuarios WHERE id = ?", id));
        jdbc.update("DELETE FROM renaser.cohortes WHERE id = ?", cohorte);
        usuarios.clear();
        grupos.clear();
        creados.clear();
        visores.clear();
        eventosPorNombre.clear();
    }

    @Test
    @DisplayName("foco 5: para cada rol y caso, la lista del calendario y el «Próximo evento» de Hoy ven exactamente los eventos del camino de a uno")
    void laListaVeLoMismoQueElCaminoDeAUno() {
        Instant desde = Instant.now();
        Instant hasta = desde.plus(Duration.ofDays(3));
        for (var visor : visores.entrySet()) {
            Set<UUID> deAUno = deAUno(visor.getValue(), desde, hasta);
            Set<UUID> enLista = listar.listar(visor.getValue(), desde, hasta).stream().map(o -> o.evento().id().value())
                    .collect(Collectors.toSet());

            assertThat(nombres(enLista)).as("eventos de la grilla que ve %s en la lista contra el camino de a uno", visor.getKey())
                    .containsExactlyInAnyOrderElementsOf(nombres(deAUno));
            assertThat(enLista).as("todos los eventos que ve %s (también los que hubiera de otras pruebas)", visor.getKey())
                    .containsExactlyInAnyOrderElementsOf(deAUno);
            UUID primeroDeAUno = deAUno.stream().min(Comparator.comparing(this::inicioDe)).orElse(null);
            assertThat(proximoEvento.proximoEventoDe(visor.getValue()).map(ProximoEventoFinder.ProximoEvento::eventoId).orElse(null))
                    .as("«Próximo evento» de Hoy de %s", visor.getKey()).isEqualTo(primeroDeAUno);
        }
    }

    @Test
    @DisplayName("foco 5: la grilla no es vacía: cada caso ve lo que la regla dice (E-363, D-139, D-293, spec 044)")
    void cadaCasoVeLoSuyo() {
        Instant desde = Instant.now();
        Instant hasta = desde.plus(Duration.ofDays(3));

        assertThat(nombres(deLista("aprendiz verde", desde, hasta)))
                .contains("para todos", "solo aprendices", "grupo A", "mentoría del alquimista", "alumnos del mentor A")
                .doesNotContain("solo mentores", "grupo B", "grupo terminado", "rojos y el mentor B", "el grupo B elegido");
        assertThat(nombres(deLista("aprendiz rojo", desde, hasta)))
                .as("D-293: en rojo no ve la Mentoría del Alquimista").contains("rojos y el mentor B").doesNotContain("mentoría del alquimista");
        assertThat(nombres(deLista("aprendiz con grupo adicional", desde, hasta)))
                .as("D-139: el grupo adicional cuenta").contains("grupo A", "grupo B", "el grupo B elegido");
        assertThat(nombres(deLista("aprendiz sin grupo", desde, hasta)))
                .contains("para todos", "mentoría del alquimista").doesNotContain("grupo A", "grupo B", "alumnos del mentor A");
        assertThat(nombres(deLista("aprendiz de un grupo terminado", desde, hasta)))
                .as("un grupo que ya terminó no da acceso").doesNotContain("grupo terminado");
        assertThat(nombres(deLista("mentor del grupo B", desde, hasta)))
                .as("E-363: el mentor ve el evento de su grupo").contains("grupo B", "solo mentores", "rojos y el mentor B")
                .doesNotContain("grupo A", "solo aprendices");
        assertThat(nombres(deLista("líder", desde, hasta))).as("P7: el líder ve lo que crearon sus mentores").contains("alumnos del mentor A");
        assertThat(nombres(deLista("admin", desde, hasta))).containsAll(eventosPorNombre.keySet());
    }

    @Test
    @DisplayName("foco 5: los grupos de hoy de cada persona, leídos de una vez, son exactamente los que perteneceHoy responde de a uno")
    void losGruposDeHoySonLosDePerteneceHoy() {
        for (var visor : visores.entrySet()) {
            Set<UUID> deAUno = grupos.stream().filter(grupo -> pertenencia.perteneceHoy(grupo, visor.getValue())).collect(Collectors.toSet());

            assertThat(gruposDeHoy.gruposDe(visor.getValue())).as("grupos de hoy de %s", visor.getKey())
                    .containsExactlyInAnyOrderElementsOf(deAUno);
        }
    }

    /** El camino de antes, evento por evento y cada pregunta al puerto: los mismos candidatos, la misma formación. */
    private Set<UUID> deAUno(UserId visor, Instant desde, Instant hasta) {
        ProgresoParticipanteCalendar progreso = acceso.requireProgreso(visor);
        var contexto = acceso.buildVisor(progreso);
        AlcanceDeFormacion alcance = acceso.alcanceDe(visor, null);
        return loadEventoPort.candidatosParaVisor(desde, hasta).stream()
                .filter(e -> alcance.incluye(e.formacion()))
                .filter(e -> acceso.puedeAcceder(visor, progreso, contexto, e))
                .map(e -> e.id().value())
                .collect(Collectors.toSet());
    }

    private Set<UUID> deLista(String visor, Instant desde, Instant hasta) {
        return listar.listar(visores.get(visor), desde, hasta).stream().map(o -> o.evento().id().value()).collect(Collectors.toSet());
    }

    private List<String> nombres(Set<UUID> ids) {
        return eventosPorNombre.entrySet().stream().filter(e -> ids.contains(e.getValue())).map(Map.Entry::getKey).toList();
    }

    private Instant inicioDe(UUID evento) {
        return jdbc.queryForObject("SELECT inicia_en FROM renaser.eventos WHERE id = ?", java.time.OffsetDateTime.class, evento).toInstant();
    }

    // ── Escenario ───────────────────────────────────────────────────────────

    /** Cada evento empieza 10 minutos después del anterior: así el «Próximo evento» de cada visor es uno solo. */
    private Instant siguienteInicio() {
        return base.plus(Duration.ofMinutes(10L * orden++));
    }

    private UUID deAdmin(UserId admin, TipoEvento tipo, TipoAudiencia audiencia, UUID grupo, Set<RolUsuario> roles) {
        EventoId id = eventos.crear(new CrearEventoCommand(admin, "Foco 5 " + orden, null, siguienteInicio(), 60, LIMA, TipoUbicacion.MEET,
                "https://meet.google.com/abc-defg-hij", audiencia, null, null, grupo, tipo, false, false, false, null, roles, List.of(),
                Formacion.ESCUELA, null, null)).evento().evento().id();
        creados.add(id.value());
        return id.value();
    }

    private UUID elegida(UserId quien, TipoEvento tipo, List<ParteDeAudiencia> partes) {
        EventoId id = eventos.crear(new CrearEventoCommand(quien, "Foco 5 " + orden, null, siguienteInicio(), 60, LIMA, TipoUbicacion.MEET,
                "https://meet.google.com/abc-defg-hij", TipoAudiencia.SELECCION, null, null, null, tipo, false, false, false, null, Set.of(),
                List.of(), null, null, new PedidoDeAudiencia(partes, false))).evento().evento().id();
        creados.add(id.value());
        return id.value();
    }

    private UserId usuario(String rol) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO renaser.usuarios (id, email, nombre_completo, rol) VALUES (?, ?, ?, CAST(? AS renaser.rol_usuario))",
                id, "foco5-" + id + "@renaser.test", "Persona " + rol, rol);
        FormacionesDePrueba.alPersonalLeAsignaLaEscuela(jdbc, id, rol);
        usuarios.add(id);
        return UserId.of(id);
    }

    private UserId conPerfil(UserId mentorId) {
        jdbc.update("INSERT INTO renaser.perfiles_mentor (usuario_id) VALUES (?)", mentorId.value());
        return mentorId;
    }

    /** Un grupo de la cohorte con su mentor; con {@code terminoEl}, un grupo cuyo periodo ya cerró. */
    private UUID grupo(UserId mentorId, LocalDate terminoEl) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO renaser.celulas (id, nombre, mentor_id, cohorte_id) VALUES (?, ?, ?, ?)",
                id, "Grupo " + id.toString().substring(0, 6), mentorId.value(), cohorte);
        if (terminoEl != null) {
            jdbc.update("UPDATE renaser.celulas SET periodo_inicio = ?, periodo_fin = ? WHERE id = ?", terminoEl.minusDays(60), terminoEl, id);
        }
        grupos.add(id);
        asignar(id, mentorId, "MENTOR");
        return id;
    }

    /** Aprendiz inscrito, con su programa activado y siete días cerrados con {@code cumplidos} de 10: 2 es rojo, 7 amarillo, 10 verde. */
    private UserId aprendizCon(UUID grupo, int cumplidos) {
        UserId aprendiz = usuario("APRENDIZ");
        LocalDate hoy = LocalDate.now(LIMA);
        jdbc.update("""
                INSERT INTO renaser.participantes_programa (usuario_id, dia_programa, timezone, celula_id, fecha_inicio, programa_activado_en)
                VALUES (?, 10, 'America/Lima', ?, ?, now())
                """, aprendiz.value(), grupo, hoy.minusDays(9));
        if (grupo != null) {
            asignar(grupo, aprendiz, "APRENDIZ");
        }
        for (int atras = 1; atras <= 7; atras++) {
            jdbc.update("""
                    INSERT INTO renaser.semaforo_dias (participante_id, fecha, habitos_programados, habitos_cumplidos,
                                                       objetivos_programados, objetivos_cumplidos, calculado_en)
                    VALUES (?, ?, 10, ?, 0, 0, now())
                    """, aprendiz.value(), hoy.minusDays(atras), cumplidos);
        }
        return aprendiz;
    }

    private void asignar(UUID grupo, UserId usuario, String funcion) {
        jdbc.update("""
                INSERT INTO renaser.asignaciones_celula (celula_id, usuario_id, funcion, inicio, motivo, clave_operacion)
                VALUES (?, ?, CAST(? AS renaser.funcion_acompanamiento), now() - interval '1 day', 'ADMINISTRATIVO', ?)
                """, grupo, usuario.value(), funcion, "prueba-" + UUID.randomUUID());
    }
}
