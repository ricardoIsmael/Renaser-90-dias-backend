package com.renaser.os.community.application.services;

import com.renaser.os.FormacionesDePrueba;
import com.renaser.os.RelojDePrueba;
import com.renaser.os.TestcontainersConfiguration;
import com.renaser.os.community.api.AcompanamientoFinder;
import com.renaser.os.community.api.MentorVigenteFinder;
import com.renaser.os.community.application.ports.in.celula.ConsultarMisCelulasUseCase;
import com.renaser.os.community.application.ports.out.acompanamiento.LoadAsignacionesPort;
import com.renaser.os.community.application.ports.out.acompanamiento.LoadPoliticaMentoriaPort;
import com.renaser.os.community.application.ports.out.celula.LoadCelulaPort;
import com.renaser.os.community.application.ports.out.participante.ConsultarCelulaDeParticipantePort;
import com.renaser.os.community.domain.model.acompanamiento.FuncionAcompanamiento;
import com.renaser.os.community.domain.model.celula.CelulaId;
import com.renaser.os.mentoring.api.MedicionDeMentoresFinder;
import com.renaser.os.points.infrastructure.adapter.in.rest.home.MedidorDeConsultas;
import com.renaser.os.shared.domain.UserId;
import com.renaser.os.users.api.AlcanceDeFormacionFinder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Plan de escala, foco 3a (A-4): los recorridos de grupos de {@code community} leen los grupos, las políticas de sus cohortes y las
 * asignaciones de todos de una vez, y responden EXACTAMENTE lo mismo que el camino de antes ({@link GruposComoAntes}, copiado del
 * código anterior), en el mismo orden y con los mismos campos.
 *
 * <p>La semilla junta lo que cambia la respuesta: un grupo en curso con mentor y aprendices (uno suspendido, otro que ya salió), uno en
 * curso sin mentor, uno terminado y uno programado con su mentor todavía asignado, una recepción con su guía, un grupo del Diplomado en
 * una cohorte sin política (la de defecto) con relevo de mentor a mitad de periodo, uno de una cohorte en Tokio y uno sin periodo; y
 * mentores con dos grupos, con relevo, sin grupos. La base es la de toda la suite: las listas comparan también los grupos que dejaron
 * otras pruebas, lo que solo agranda el caso.
 *
 * <p>La segunda prueba fija la invariancia: las mismas sentencias con 3 grupos más que con 15 (antes, 1 + 3 por grupo). Cuenta con el
 * {@link MedidorDeConsultas} solo las del hilo de la prueba; usa su misma configuración para compartir el contexto de Spring.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({TestcontainersConfiguration.class, MedidorDeConsultas.class})
class GruposEnLoteIT {

    private static final ZoneId LIMA = ZoneId.of("America/Lima");

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private RelojDePrueba reloj;
    @Autowired
    private AcompanamientoFinder acompanamiento;
    @Autowired
    private MentorVigenteFinder mentorVigente;
    @Autowired
    private ConsultarMisCelulasUseCase misCelulas;
    @Autowired
    private ConsultarCelulaDeParticipantePort celulaDeParticipante;
    @Autowired
    private AlcanceDeFormacionFinder formaciones;
    @Autowired
    private MedicionDeMentoresFinder medicion;
    @Autowired
    private LoadCelulaPort celulas;
    @Autowired
    private LoadAsignacionesPort asignaciones;
    @Autowired
    private LoadPoliticaMentoriaPort politicas;

    private final List<UUID> usuarios = new ArrayList<>();
    private final List<UUID> grupos = new ArrayList<>();
    private final List<UUID> cohortes = new ArrayList<>();
    private Instant ahora;
    private LocalDate hoy;
    private GruposComoAntes antes;

    @BeforeEach
    void preparar() {
        ahora = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        reloj.fijar(ahora);
        hoy = ahora.atZone(LIMA).toLocalDate();
        antes = new GruposComoAntes(celulas, asignaciones, politicas);
    }

    @AfterEach
    void limpiar() {
        grupos.forEach(id -> jdbc.update("DELETE FROM renaser.asignaciones_celula WHERE celula_id = ?", id));
        grupos.forEach(id -> jdbc.update("DELETE FROM renaser.celulas WHERE id = ?", id));
        cohortes.forEach(id -> jdbc.update("DELETE FROM renaser.politicas_mentoria WHERE cohorte_id = ?", id));
        cohortes.forEach(id -> jdbc.update("DELETE FROM renaser.cohortes WHERE id = ?", id));
        usuarios.forEach(id -> jdbc.update("DELETE FROM renaser.formaciones_personal WHERE usuario_id = ?", id));
        usuarios.forEach(id -> jdbc.update("DELETE FROM renaser.usuarios WHERE id = ?", id));
        usuarios.clear();
        grupos.clear();
        cohortes.clear();
    }

    @Test
    @DisplayName("foco 3a: grupos con mentor, en curso, de un periodo, de una lista, aprendices, tramos y «mis grupos» salen idénticos al camino de a uno")
    void elCaminoEnLoteRespondeLoMismoQueElDeAUno() {
        Semilla s = sembrar();

        assertThat(acompanamiento.gruposConMentorVigente(ahora)).as("grupos con mentor vigente")
                .isEqualTo(antes.gruposConMentorVigente(ahora))
                .extracting(g -> g.grupoId()).contains(s.enCurso, s.diplomado, s.sinPeriodo).doesNotContain(s.sinMentor, s.terminado);
        assertThat(acompanamiento.gruposRegularesEnCurso(ahora)).as("grupos regulares en curso")
                .isEqualTo(antes.gruposRegularesEnCurso(ahora))
                .extracting(g -> g.grupoId()).contains(s.sinMentor).doesNotContain(s.recepcion, s.programado);
        for (LocalDate[] periodo : List.of(new LocalDate[]{hoy.minusDays(15), hoy.minusDays(12)},
                new LocalDate[]{hoy.minusDays(30), hoy}, new LocalDate[]{hoy.plusDays(3), hoy.plusDays(8)},
                new LocalDate[]{hoy.minusDays(8), hoy.minusDays(8)})) {
            assertThat(acompanamiento.gruposRegularesEnCursoEntre(periodo[0], periodo[1]))
                    .as("grupos en curso entre %s y %s", periodo[0], periodo[1])
                    .isEqualTo(antes.gruposRegularesEnCursoEntre(periodo[0], periodo[1]));
        }

        List<UUID> pedidos = List.of(s.diplomado, s.enCurso, s.enCurso, UUID.randomUUID(), s.terminado, s.recepcion, s.sinMentor);
        assertThat(mentorVigente.deLosGrupos(pedidos, ahora)).as("los grupos de una lista (repetido e inexistente incluidos)")
                .isEqualTo(antes.deLosGrupos(pedidos, ahora)).hasSize(5);
        Map<UUID, List<UserId>> deAUno = new LinkedHashMap<>();
        new java.util.LinkedHashSet<>(pedidos).forEach(grupo -> deAUno.put(grupo, antes.aprendicesVigentes(grupo, ahora)));
        assertThat(acompanamiento.aprendicesVigentesDe(pedidos, ahora)).as("los aprendices vigentes de cada grupo")
                .containsExactlyEntriesOf(deAUno);

        for (UserId persona : s.todos()) {
            for (Instant[] ventana : List.of(new Instant[]{Instant.EPOCH, null}, new Instant[]{diaLima(-15), ahora},
                    new Instant[]{diaLima(-40), diaLima(-12)})) {
                assertThat(acompanamiento.tramosDeMentor(persona, ventana[0], ventana[1])).as("tramos de mentor")
                        .isEqualTo(antes.tramosDe(persona, ventana[0], ventana[1], a -> a.funcion() == FuncionAcompanamiento.MENTOR));
                assertThat(acompanamiento.tramosDeAcompanante(persona, ventana[0], ventana[1])).as("tramos de acompañante")
                        .isEqualTo(antes.tramosDe(persona, ventana[0], ventana[1],
                                a -> a.funcion() == FuncionAcompanamiento.MENTOR || a.funcion() == FuncionAcompanamiento.GUIA));
            }
        }
        for (UserId activo : List.of(s.mentorDeDos, s.entrante, s.aprendiz, s.aprendizDiplomado, s.sinGrupos, s.guia)) {
            assertThat(misCelulas.misCelulas(activo).stream().map(c -> c.celula().id()).toList()).as("«mis grupos» de %s", activo)
                    .isEqualTo(antes.misCelulas(activo, ahora, celulaDeParticipante.celulaDeUsuario(activo).orElse(null),
                            formaciones.de(activo)));
        }
        assertThat(misCelulas.misCelulas(s.mentorDeDos)).as("el mentor ve su grupo en curso y no el terminado").hasSize(1);
    }

    @Test
    @DisplayName("foco 3a: los recorridos de grupos cuestan las mismas sentencias con 3 grupos más que con 15")
    void elCostoNoCreceConLosGrupos() {
        UserId lider = usuario("LIDER_MENTORES", "ACTIVO");
        UUID cohorte = cohorte("America/Lima", 4);
        List<UUID> conPocos = gruposConMentorYAprendices(cohorte, 3);
        Map<String, Long> pocos = medir(lider, conPocos);
        List<UUID> conMuchos = new ArrayList<>(conPocos);
        conMuchos.addAll(gruposConMentorYAprendices(cohorte, 12));
        Map<String, Long> muchos = medir(lider, conMuchos);

        assertThat(pocos.values()).as("hubo sentencias que contar").allMatch(n -> n > 0);
        assertThat(muchos).as("sentencias de cada recorrido con 15 grupos nuevos contra 3 (antes, 1 + 3 por grupo)").isEqualTo(pocos);
    }

    private Map<String, Long> medir(UserId lider, List<UUID> ids) {
        // La primera vuelta calienta lo que se lee una vez por proceso (catálogos, alcance): no es lo que se mide.
        acompanamiento.gruposConMentorVigente(ahora);
        medicion.vigente(formaciones.de(lider));
        Map<String, Long> sentencias = new LinkedHashMap<>();
        sentencias.put("gruposConMentorVigente", sentencias(() -> acompanamiento.gruposConMentorVigente(ahora)));
        sentencias.put("gruposRegularesEnCurso", sentencias(() -> acompanamiento.gruposRegularesEnCurso(ahora)));
        sentencias.put("gruposRegularesEnCursoEntre", sentencias(() -> acompanamiento.gruposRegularesEnCursoEntre(hoy.minusDays(7), hoy)));
        sentencias.put("deLosGrupos", sentencias(() -> mentorVigente.deLosGrupos(ids, ahora)));
        sentencias.put("aprendicesVigentesDe", sentencias(() -> acompanamiento.aprendicesVigentesDe(ids, ahora)));
        sentencias.put("medición del padrón de mentores", sentencias(() -> medicion.vigente(formaciones.de(lider))));
        return sentencias;
    }

    /** Las sentencias que manda a la base {@code accion}, solo las de este hilo (las tareas programadas del contexto escriben aparte). */
    private static long sentencias(Runnable accion) {
        String hilo = Thread.currentThread().getName();
        MedidorDeConsultas.reiniciar();
        accion.run();
        return MedidorDeConsultas.sentencias().stream().filter(sentencia -> sentencia.hilo().equals(hilo)).count();
    }

    private List<UUID> gruposConMentorYAprendices(UUID cohorte, int cuantos) {
        List<UUID> creados = new ArrayList<>();
        for (int i = 0; i < cuantos; i++) {
            UUID grupo = grupo(cohorte, "Invariancia " + UUID.randomUUID(), "REGULAR", hoy.minusDays(20), hoy.plusDays(20), "ESCUELA");
            asignar(grupo, usuario("MENTOR", "ACTIVO"), "MENTOR", diaLima(-20), null);
            asignar(grupo, usuario("APRENDIZ", "ACTIVO"), "APRENDIZ", diaLima(-19), null);
            asignar(grupo, usuario("APRENDIZ", "ACTIVO"), "APRENDIZ", diaLima(-19), null);
            creados.add(grupo);
        }
        return creados;
    }

    private record Semilla(UUID enCurso, UUID sinMentor, UUID terminado, UUID programado, UUID recepcion, UUID diplomado,
                           UUID tokio, UUID sinPeriodo, UserId mentorDeDos, UserId saliente, UserId entrante, UserId guia,
                           UserId mentorSinPeriodo, UserId sinGrupos, UserId aprendiz, UserId suspendido, UserId exAprendiz,
                           UserId aprendizDiplomado) {

        List<UserId> todos() {
            return List.of(mentorDeDos, saliente, entrante, guia, mentorSinPeriodo, sinGrupos, aprendiz, suspendido, exAprendiz,
                    aprendizDiplomado);
        }
    }

    private Semilla sembrar() {
        UUID lima = cohorte("America/Lima", 5);
        UUID sinPolitica = cohorte(null, 0);
        UUID tokio = cohorte("Asia/Tokyo", 2);

        UserId mentorDeDos = usuario("MENTOR", "ACTIVO");
        UserId saliente = usuario("MENTOR", "ACTIVO");
        UserId entrante = usuario("MENTOR", "ACTIVO");
        UserId guia = usuario("GUIA_APRENDIZ", "ACTIVO");
        UserId mentorSinPeriodo = usuario("MENTOR", "ACTIVO");
        UserId sinGrupos = usuario("MENTOR", "ACTIVO");
        UserId aprendiz = usuario("APRENDIZ", "ACTIVO");
        UserId suspendido = usuario("APRENDIZ", "SUSPENDIDO");
        UserId exAprendiz = usuario("APRENDIZ", "ACTIVO");
        UserId aprendizDiplomado = usuario("APRENDIZ", "ACTIVO");

        UUID enCurso = grupo(lima, "B en curso", "REGULAR", hoy.minusDays(30), hoy.plusDays(30), "ESCUELA");
        asignar(enCurso, mentorDeDos, "MENTOR", diaLima(-30), null);
        asignar(enCurso, aprendiz, "APRENDIZ", diaLima(-29), null);
        asignar(enCurso, suspendido, "APRENDIZ", diaLima(-29), null);
        asignar(enCurso, exAprendiz, "APRENDIZ", diaLima(-29), diaLima(-5));
        UUID sinMentor = grupo(lima, "C sin mentor", "REGULAR", hoy.minusDays(10), hoy.plusDays(50), "ESCUELA");
        asignar(sinMentor, exAprendiz, "APRENDIZ", diaLima(-5), null);
        UUID terminado = grupo(lima, "A terminado", "REGULAR", hoy.minusDays(60), hoy.minusDays(10), "ESCUELA");
        asignar(terminado, mentorDeDos, "MENTOR", diaLima(-60), null);
        asignar(terminado, aprendiz, "APRENDIZ", diaLima(-60), diaLima(-29));
        UUID programado = grupo(lima, "D programado", "REGULAR", hoy.plusDays(5), hoy.plusDays(95), "ESCUELA");
        asignar(programado, saliente, "MENTOR", diaLima(-1), null);
        UUID recepcion = grupo(lima, "E recepción", "RECEPCION", null, null, "ESCUELA");
        asignar(recepcion, guia, "GUIA", diaLima(-40), null);
        asignar(recepcion, aprendiz, "APRENDIZ", diaLima(-31), diaLima(-29));
        UUID diplomado = grupo(sinPolitica, "F diplomado", "REGULAR", hoy.minusDays(25), hoy.plusDays(40), "DIPLOMADO");
        asignar(diplomado, saliente, "MENTOR", diaLima(-25), diaLima(-13));
        asignar(diplomado, entrante, "MENTOR", diaLima(-13), null);
        asignar(diplomado, aprendizDiplomado, "APRENDIZ", diaLima(-24), null);
        UUID enTokio = grupo(tokio, "G tokio", "REGULAR", hoy.minusDays(20), hoy, "ESCUELA");
        asignar(enTokio, entrante, "MENTOR", diaLima(-20), null);
        UUID sinPeriodo = grupo(lima, "H sin periodo", "REGULAR", null, null, "ESCUELA");
        asignar(sinPeriodo, mentorSinPeriodo, "MENTOR", diaLima(-90), null);
        asignar(sinPeriodo, aprendiz, "APRENDIZ", diaLima(-3), null);
        return new Semilla(enCurso, sinMentor, terminado, programado, recepcion, diplomado, enTokio, sinPeriodo, mentorDeDos, saliente,
                entrante, guia, mentorSinPeriodo, sinGrupos, aprendiz, suspendido, exAprendiz, aprendizDiplomado);
    }

    /** El inicio del día {@code hoy + dias} en Lima. */
    private Instant diaLima(int dias) {
        return hoy.plusDays(dias).atStartOfDay(LIMA).toInstant();
    }

    /** @param zona null = la cohorte no tiene fila de política (se usa la de defecto) */
    private UUID cohorte(String zona, int diasAlerta) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO renaser.cohortes (id, nombre, fecha_inicio) VALUES (?, ?, ?)", id, "Cohorte lote " + id, hoy.minusDays(90));
        if (zona != null) {
            jdbc.update("INSERT INTO renaser.politicas_mentoria (cohorte_id, zona_horaria, dias_sin_actividad_alerta) VALUES (?, ?, ?)",
                    id, zona, diasAlerta);
        }
        cohortes.add(id);
        return id;
    }

    private UUID grupo(UUID cohorte, String nombre, String tipo, LocalDate inicio, LocalDate fin, String formacion) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO renaser.celulas (id, nombre, cohorte_id, tipo, periodo_inicio, periodo_fin, formacion)
                VALUES (?, ?, ?, CAST(? AS renaser.tipo_celula), ?, ?, ?)
                """, id, nombre + " " + id.toString().substring(0, 6), cohorte, tipo, inicio, fin, formacion);
        grupos.add(id);
        return id;
    }

    private void asignar(UUID grupo, UserId usuario, String funcion, Instant inicio, Instant fin) {
        jdbc.update("""
                INSERT INTO renaser.asignaciones_celula (celula_id, usuario_id, funcion, inicio, fin, motivo, clave_operacion)
                VALUES (?, ?, CAST(? AS renaser.funcion_acompanamiento), ?, ?, 'ADMINISTRATIVO', ?)
                """, grupo, usuario.value(), funcion, Timestamp.from(inicio), fin == null ? null : Timestamp.from(fin),
                "lote-" + UUID.randomUUID());
    }

    private UserId usuario(String rol, String estado) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO renaser.usuarios (id, email, nombre_completo, rol, estado)
                VALUES (?, ?, ?, CAST(? AS renaser.rol_usuario), CAST(? AS renaser.estado_usuario))
                """, id, "lote-" + id + "@renaser.test", "Lote " + rol, rol, estado);
        FormacionesDePrueba.alPersonalLeAsignaLaEscuela(jdbc, id, rol);
        usuarios.add(id);
        return UserId.of(id);
    }
}
