package com.renaser.os.mentoring.application.services;

import com.renaser.os.FormacionesDePrueba;
import com.renaser.os.RelojDePrueba;
import com.renaser.os.TestcontainersConfiguration;
import com.renaser.os.community.api.AcompanamientoFinder;
import com.renaser.os.community.api.AcompanamientoFinder.HistorialDeMentores;
import com.renaser.os.leadership.application.ports.in.ConsultarPadronDeMentoresUseCase;
import com.renaser.os.mentoring.api.EvaluacionDeMentorFinder;
import com.renaser.os.mentoring.api.EvaluacionDeMentorFinder.EvaluacionDeMentor;
import com.renaser.os.mentoring.application.ports.in.ConsultarEvaluacionPropiaUseCase;
import com.renaser.os.mentoring.application.ports.in.ConsultarEvaluacionPropiaUseCase.EvaluacionPropia;
import com.renaser.os.points.infrastructure.adapter.in.rest.home.MedidorDeConsultas;
import com.renaser.os.shared.domain.UserId;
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
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Plan de escala, foco 3b (A-2): la evaluación del mes de los mentores que lee el líder (padrón, ficha, «Por resolver», reporte y
 * documentos) sale en lote y es EXACTAMENTE la misma que la de antes, que era la evaluación propia de cada mentor pedida de a uno
 * ({@link ConsultarEvaluacionPropiaUseCase}, sin cambios): misma nota, mismos conteos, mismo estado, misma zona y mismo corte.
 *
 * <p>La semilla junta lo que mueve la nota: un mentor con dos grupos (uno en una cohorte sin política) y un aprendiz en los dos (D-139),
 * aprendices que entran y salen a mitad de mes, un relevo de mentor, un grupo ya terminado, un grupo del Diplomado en una cohorte de
 * Tokio, un aprendiz suspendido, días opcionales, entregas a tiempo, tarde, verificadas y faltantes, y un mentor sin grupos. Se compara
 * el mes en curso, los dos anteriores y el siguiente (todavía sin empezar). El reloj está fijo: el corte es el mismo en los dos caminos.
 *
 * <p>La segunda prueba fija la invariancia: las evaluaciones y el padrón del líder cuestan las mismas sentencias con 2 mentores más que
 * con 6 (antes, ≈ 20 por mentor). Usa la configuración de {@code HoyYCalendarioSinConsultaPorEventoIT} para compartir el contexto.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({TestcontainersConfiguration.class, MedidorDeConsultas.class})
class EvaluacionesDeMentoresEnLoteIT {

    private static final ZoneId LIMA = ZoneId.of("America/Lima");

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private RelojDePrueba reloj;
    @Autowired
    private EvaluacionDeMentorFinder evaluaciones;
    @Autowired
    private ConsultarEvaluacionPropiaUseCase evaluacionPropia;
    @Autowired
    private AcompanamientoFinder acompanamiento;
    @Autowired
    private ConsultarPadronDeMentoresUseCase padron;

    private final List<UUID> usuarios = new ArrayList<>();
    private final List<UUID> grupos = new ArrayList<>();
    private final List<UUID> cohortes = new ArrayList<>();
    private UUID habito;
    private UUID habitoOpcional;
    private Instant ahora;
    private LocalDate hoy;

    @BeforeEach
    void preparar() {
        ahora = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        reloj.fijar(ahora);
        hoy = ahora.atZone(LIMA).toLocalDate();
        habito = habito("Evidencia lote " + UUID.randomUUID(), "OBLIGATORIA");
        habitoOpcional = habito("Opcional lote " + UUID.randomUUID(), "OPCIONAL");
    }

    @AfterEach
    void limpiar() {
        usuarios.forEach(id -> jdbc.update("DELETE FROM renaser.evidencias WHERE participante_id = ?", id));
        usuarios.forEach(id -> jdbc.update("DELETE FROM renaser.registros_habito WHERE participante_id = ?", id));
        grupos.forEach(id -> jdbc.update("DELETE FROM renaser.asignaciones_celula WHERE celula_id = ?", id));
        usuarios.forEach(id -> jdbc.update("DELETE FROM renaser.participantes_programa WHERE usuario_id = ?", id));
        grupos.forEach(id -> jdbc.update("DELETE FROM renaser.celulas WHERE id = ?", id));
        cohortes.forEach(id -> jdbc.update("DELETE FROM renaser.politicas_mentoria WHERE cohorte_id = ?", id));
        cohortes.forEach(id -> jdbc.update("DELETE FROM renaser.cohortes WHERE id = ?", id));
        usuarios.forEach(id -> jdbc.update("DELETE FROM renaser.formaciones_personal WHERE usuario_id = ?", id));
        usuarios.forEach(id -> jdbc.update("DELETE FROM renaser.usuarios WHERE id = ?", id));
        jdbc.update("DELETE FROM renaser.habitos WHERE id IN (?, ?)", habito, habitoOpcional);
        usuarios.clear();
        grupos.clear();
        cohortes.clear();
    }

    @Test
    @DisplayName("foco 3b: la evaluación del mes de varios mentores en lote es idéntica a la evaluación propia de cada uno")
    void laEvaluacionEnLoteEsLaMismaQueLaDeAUno() {
        List<UserId> mentores = sembrar();
        YearMonth actual = YearMonth.from(hoy);
        boolean algunaCalculada = false;
        for (YearMonth mes : List.of(actual, actual.minusMonths(1), actual.minusMonths(2), actual.plusMonths(1))) {
            Map<UserId, EvaluacionDeMentor> deAUno = new LinkedHashMap<>();
            mentores.forEach(mentor -> deAUno.put(mentor, comoAntes(evaluacionPropia.evaluacionDe(mentor, mes))));

            assertThat(evaluaciones.evaluacionesDe(mentores, mes)).as("las evaluaciones de %s en lote", mes)
                    .containsExactlyEntriesOf(deAUno);
            for (UserId mentor : mentores) {
                assertThat(evaluaciones.evaluacionDe(mentor, mes)).as("la evaluación de %s en %s", mentor, mes).isEqualTo(deAUno.get(mentor));
            }
            algunaCalculada |= deAUno.values().stream().anyMatch(e -> "CALCULADA".equals(e.estado()) && e.porcentaje() != null);
        }
        assertThat(algunaCalculada).as("la semilla da al menos una nota calculada (si no, la comparación no prueba nada)").isTrue();
    }

    @Test
    @DisplayName("foco 3b: el historial de varios mentores leído de una vez responde lo mismo que las lecturas de a una")
    void elHistorialEnLoteRespondeLoMismo() {
        List<UserId> mentores = sembrar();
        HistorialDeMentores historial = acompanamiento.historialDeMentores(mentores);
        Instant inicioDelMes = YearMonth.from(hoy).minusMonths(1).atDay(1).atStartOfDay(LIMA).toInstant();
        UserId ajeno = usuario("MENTOR", "ACTIVO");
        for (UserId mentor : concatenar(mentores, ajeno)) {
            for (Instant[] ventana : List.of(new Instant[]{Instant.EPOCH, null}, new Instant[]{inicioDelMes, ahora})) {
                assertThat(historial.tramosDeMentor(mentor, ventana[0], ventana[1])).as("tramos de %s", mentor)
                        .isEqualTo(acompanamiento.tramosDeMentor(mentor, ventana[0], ventana[1]));
            }
        }
        for (UUID grupo : concatenar(grupos, UUID.randomUUID())) {
            assertThat(historial.grupo(grupo)).as("el grupo %s", grupo).isEqualTo(acompanamiento.grupo(grupo));
            assertThat(historial.tramosDeAprendices(grupo, inicioDelMes, ahora)).as("los tramos de aprendices de %s", grupo)
                    .isEqualTo(acompanamiento.tramosDeAprendices(grupo, inicioDelMes, ahora));
            assertThat(historial.tramosDeAprendices(grupo, inicioDelMes, null))
                    .isEqualTo(acompanamiento.tramosDeAprendices(grupo, inicioDelMes, null));
        }
    }

    @Test
    @DisplayName("foco 3b: las evaluaciones y el padrón del líder cuestan las mismas sentencias con 2 mentores más que con 6")
    void elCostoNoCreceConLosMentores() {
        UserId lider = usuario("LIDER_MENTORES", "ACTIVO");
        UUID cohorte = cohorte("America/Lima");
        List<UserId> pocos = mentoresConGrupo(cohorte, 2);
        // La primera vuelta calienta lo que se lee una vez por proceso (catálogos): no es lo que se mide.
        padron.padron(lider);
        long evaluacionesConPocos = sentencias(() -> evaluaciones.evaluacionesDe(pocos, YearMonth.from(hoy)));
        long padronConPocos = sentencias(() -> padron.padron(lider));

        List<UserId> muchos = new ArrayList<>(pocos);
        muchos.addAll(mentoresConGrupo(cohorte, 4));
        long evaluacionesConMuchos = sentencias(() -> evaluaciones.evaluacionesDe(muchos, YearMonth.from(hoy)));
        long padronConMuchos = sentencias(() -> padron.padron(lider));

        assertThat(evaluaciones.evaluacionesDe(muchos, YearMonth.from(hoy))).as("se evaluaron todos").hasSize(6);
        assertThat(evaluacionesConPocos).as("hubo sentencias que contar").isPositive();
        assertThat(evaluacionesConMuchos).as("sentencias de las evaluaciones con 6 mentores contra 2 (antes, ≈ 20 por mentor)")
                .isEqualTo(evaluacionesConPocos);
        assertThat(padronConMuchos).as("sentencias del padrón de mentores con 4 mentores más").isEqualTo(padronConPocos);
    }

    /** Lo que hacía {@code EvaluacionDeMentorService} antes: la evaluación propia del mentor, recortada a lo que ve el líder. */
    private static EvaluacionDeMentor comoAntes(EvaluacionPropia propia) {
        return new EvaluacionDeMentor(propia.mes(), propia.zona(), propia.porcentaje(), propia.entregadas(), propia.esperadas(),
                propia.alumnosEvaluados(), propia.estado(), propia.versionFormula(), propia.corteEn());
    }

    private static long sentencias(Runnable accion) {
        String hilo = Thread.currentThread().getName();
        MedidorDeConsultas.reiniciar();
        accion.run();
        return MedidorDeConsultas.sentencias().stream().filter(sentencia -> sentencia.hilo().equals(hilo)).count();
    }

    private List<UserId> mentoresConGrupo(UUID cohorte, int cuantos) {
        List<UserId> mentores = new ArrayList<>();
        for (int i = 0; i < cuantos; i++) {
            UserId mentor = usuario("MENTOR", "ACTIVO");
            UUID grupo = grupo(cohorte, "Invariancia", "ESCUELA", hoy.minusDays(40), hoy.plusDays(40));
            asignar(grupo, mentor, "MENTOR", dia(-40), null);
            for (int j = 0; j < 2; j++) {
                UserId aprendiz = aprendiz(grupo, "ACTIVO");
                asignar(grupo, aprendiz, "APRENDIZ", dia(-39), null);
                obligaciones(aprendiz, 20, j);
            }
            mentores.add(mentor);
        }
        return mentores;
    }

    /** Los mentores de la semilla, en el orden en que se piden. */
    private List<UserId> sembrar() {
        UUID lima = cohorte("America/Lima");
        UUID sinPolitica = cohorte(null);
        UUID tokio = cohorte("Asia/Tokyo");
        UserId deDos = usuario("MENTOR", "ACTIVO");
        UserId saliente = usuario("MENTOR", "ACTIVO");
        UserId entrante = usuario("MENTOR", "ACTIVO");
        UserId deTerminado = usuario("MENTOR", "ACTIVO");
        UserId deTokio = usuario("MENTOR", "ACTIVO");
        UserId sinGrupos = usuario("MENTOR", "ACTIVO");

        UUID uno = grupo(lima, "Uno", "ESCUELA", hoy.minusDays(70), hoy.plusDays(30));
        UUID dos = grupo(sinPolitica, "Dos", "ESCUELA", hoy.minusDays(70), hoy.plusDays(30));
        asignar(uno, deDos, "MENTOR", dia(-70), null);
        asignar(dos, deDos, "MENTOR", dia(-70), null);
        UserId enLosDos = aprendiz(uno, "ACTIVO");
        asignar(uno, enLosDos, "APRENDIZ", dia(-69), null);
        asignar(dos, enLosDos, "APRENDIZ", dia(-69), null);
        UserId entraTarde = aprendiz(uno, "ACTIVO");
        asignar(uno, entraTarde, "APRENDIZ", dia(-20), null);
        UserId seVa = aprendiz(dos, "ACTIVO");
        asignar(dos, seVa, "APRENDIZ", dia(-69), dia(-25));
        UserId suspendido = aprendiz(dos, "SUSPENDIDO");
        asignar(dos, suspendido, "APRENDIZ", dia(-60), null);

        UUID conRelevo = grupo(lima, "Relevo", "ESCUELA", hoy.minusDays(70), hoy.plusDays(30));
        asignar(conRelevo, saliente, "MENTOR", dia(-70), dia(-33));
        asignar(conRelevo, entrante, "MENTOR", dia(-33), null);
        UserId delRelevo = aprendiz(conRelevo, "ACTIVO");
        asignar(conRelevo, delRelevo, "APRENDIZ", dia(-69), null);
        UserId otroDelRelevo = aprendiz(conRelevo, "ACTIVO");
        asignar(conRelevo, otroDelRelevo, "APRENDIZ", dia(-50), dia(-10));

        UUID terminado = grupo(lima, "Terminado", "ESCUELA", hoy.minusDays(80), hoy.minusDays(35));
        asignar(terminado, deTerminado, "MENTOR", dia(-80), null);
        UserId delTerminado = aprendiz(terminado, "ACTIVO");
        asignar(terminado, delTerminado, "APRENDIZ", dia(-79), dia(-35));

        UUID enTokio = grupo(tokio, "Tokio", "DIPLOMADO", hoy.minusDays(60), hoy.plusDays(60));
        asignar(enTokio, deTokio, "MENTOR", dia(-60), null);
        UserId deDiplomado = aprendiz(enTokio, "ACTIVO");
        asignar(enTokio, deDiplomado, "APRENDIZ", dia(-59), null);

        int variante = 0;
        for (UserId aprendiz : List.of(enLosDos, entraTarde, seVa, suspendido, delRelevo, otroDelRelevo, delTerminado, deDiplomado)) {
            obligaciones(aprendiz, 75, variante++);
        }
        return List.of(deDos, saliente, entrante, deTerminado, deTokio, sinGrupos);
    }

    /**
     * Un registro obligatorio por día los últimos {@code dias} días (y uno opcional cada tres), con entregas que varían por día y por
     * {@code variante}: a tiempo y verificada, a tiempo sin verificar, tarde, o ninguna.
     */
    private void obligaciones(UserId aprendiz, int dias, int variante) {
        for (int atras = 1; atras <= dias; atras++) {
            LocalDate fecha = hoy.minusDays(atras);
            UUID registro = registro(aprendiz, habito, fecha, false);
            switch ((atras + variante) % 4) {
                case 0 -> evidencia(aprendiz, registro, fecha.atTime(18, 0).atZone(LIMA).toInstant(), "VALIDA");
                case 1 -> evidencia(aprendiz, registro, fecha.atTime(20, 0).atZone(LIMA).toInstant(), "PENDIENTE");
                case 2 -> evidencia(aprendiz, registro, fecha.plusDays(3).atTime(9, 0).atZone(LIMA).toInstant(), "PENDIENTE");
                default -> {
                    // Sin entrega.
                }
            }
            if (atras % 3 == 0) {
                registro(aprendiz, habitoOpcional, fecha, true);
            }
        }
    }

    private UUID registro(UserId aprendiz, UUID deHabito, LocalDate fecha, boolean opcional) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO renaser.registros_habito (id, participante_id, habito_id, fecha_ejecucion, dia_programa, tipo_dia, es_opcional, estado)
                VALUES (?, ?, ?, ?, 1, CAST('DISCIPLINA' AS renaser.tipo_dia), ?, CAST('COMPLETADO' AS renaser.estado_registro))
                """, id, aprendiz.value(), deHabito, fecha, opcional);
        return id;
    }

    private void evidencia(UserId aprendiz, UUID registro, Instant subida, String estado) {
        jdbc.update("""
                INSERT INTO renaser.evidencias (participante_id, registro_habito_id, tipo, contenido_texto, subida_en, estado_validacion)
                VALUES (?, ?, CAST('TEXTO' AS renaser.tipo_evidencia), 'hecho', ?, CAST(? AS renaser.estado_validacion))
                """, aprendiz.value(), registro, Timestamp.from(subida), estado);
    }

    private UUID habito(String titulo, String exigencia) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO renaser.habitos (id, titulo, categoria_clave, exigencia_evidencia)
                VALUES (?, ?, (SELECT clave FROM renaser.categorias_habito LIMIT 1), CAST(? AS renaser.exigencia_evidencia))
                """, id, titulo, exigencia);
        return id;
    }

    private Instant dia(int dias) {
        return hoy.plusDays(dias).atStartOfDay(LIMA).toInstant();
    }

    private UUID cohorte(String zona) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO renaser.cohortes (id, nombre, fecha_inicio) VALUES (?, ?, ?)", id, "Cohorte evaluación " + id, hoy.minusDays(120));
        if (zona != null) {
            jdbc.update("INSERT INTO renaser.politicas_mentoria (cohorte_id, zona_horaria) VALUES (?, ?)", id, zona);
        }
        cohortes.add(id);
        return id;
    }

    private UUID grupo(UUID cohorte, String nombre, String formacion, LocalDate inicio, LocalDate fin) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO renaser.celulas (id, nombre, cohorte_id, tipo, periodo_inicio, periodo_fin, formacion)
                VALUES (?, ?, ?, CAST('REGULAR' AS renaser.tipo_celula), ?, ?, ?)
                """, id, nombre + " " + id.toString().substring(0, 6), cohorte, inicio, fin, formacion);
        grupos.add(id);
        return id;
    }

    private void asignar(UUID grupo, UserId usuario, String funcion, Instant inicio, Instant fin) {
        jdbc.update("""
                INSERT INTO renaser.asignaciones_celula (celula_id, usuario_id, funcion, inicio, fin, motivo, clave_operacion)
                VALUES (?, ?, CAST(? AS renaser.funcion_acompanamiento), ?, ?, 'ADMINISTRATIVO', ?)
                """, grupo, usuario.value(), funcion, Timestamp.from(inicio), fin == null ? null : Timestamp.from(fin),
                "evaluacion-" + UUID.randomUUID());
    }

    private UserId aprendiz(UUID grupo, String estado) {
        UserId aprendiz = usuario("APRENDIZ", estado);
        jdbc.update("""
                INSERT INTO renaser.participantes_programa (usuario_id, dia_programa, timezone, celula_id, fecha_inicio, programa_activado_en)
                VALUES (?, 80, 'America/Lima', ?, ?, now())
                """, aprendiz.value(), grupo, hoy.minusDays(79));
        return aprendiz;
    }

    private UserId usuario(String rol, String estado) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO renaser.usuarios (id, email, nombre_completo, rol, estado)
                VALUES (?, ?, ?, CAST(? AS renaser.rol_usuario), CAST(? AS renaser.estado_usuario))
                """, id, "evaluacion-" + id + "@renaser.test", "Evaluación " + rol, rol, estado);
        FormacionesDePrueba.alPersonalLeAsignaLaEscuela(jdbc, id, rol);
        usuarios.add(id);
        return UserId.of(id);
    }

    private static <T> List<T> concatenar(List<T> lista, T otro) {
        List<T> todos = new ArrayList<>(lista);
        todos.add(otro);
        return todos;
    }
}
