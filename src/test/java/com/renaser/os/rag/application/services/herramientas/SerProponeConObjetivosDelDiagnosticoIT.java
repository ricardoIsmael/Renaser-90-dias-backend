package com.renaser.os.rag.application.services.herramientas;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.renaser.os.TestcontainersConfiguration;
import com.renaser.os.onboarding.application.ports.in.diagnostico.AsignarFichaUseCase;
import com.renaser.os.onboarding.application.ports.in.diagnostico.DiagnosticoDeLaPersonaUseCase;
import com.renaser.os.onboarding.application.ports.in.diagnostico.DiagnosticoDeLaPersonaUseCase.ResultadoDeTerminar;
import com.renaser.os.onboarding.application.ports.in.diagnostico.EditarDiagnosticoUseCase;
import com.renaser.os.onboarding.application.ports.in.diagnostico.EditarDiagnosticoUseCase.PreguntaPedida;
import com.renaser.os.onboarding.application.ports.in.diagnostico.PublicarDiagnosticoUseCase;
import com.renaser.os.onboarding.application.ports.in.diagnostico.PublicarDiagnosticoUseCase.BorradorAdministrado;
import com.renaser.os.onboarding.domain.model.diagnostico.DestinoDeRespuesta;
import com.renaser.os.onboarding.domain.model.diagnostico.OpcionDelDiagnostico;
import com.renaser.os.onboarding.domain.model.diagnostico.PreguntaDelDiagnostico;
import com.renaser.os.onboarding.domain.model.diagnostico.RespuestaEntrante;
import com.renaser.os.onboarding.domain.model.estado.TipoDeFicha;
import com.renaser.os.rag.application.ports.in.propuesta.ProponerAccionUseCase;
import com.renaser.os.rag.application.ports.out.rocas.PlanificarRocasPort;
import com.renaser.os.rag.domain.model.herramienta.InvocacionHerramienta;
import com.renaser.os.rag.domain.model.herramienta.ResultadoHerramienta;
import com.renaser.os.shared.domain.UserId;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Issue #60 del backend (E-673) contra Postgres real, y el E2E que pedía la app (RENASER-LAB/Renaser-90-dias-frontend-#229): una persona que terminó su
 * diagnóstico y NUNCA abrió Plan le pide a SER su semana, y SER deja la propuesta.
 *
 * <p>Desde la app no se puede aislar: Hoy llama a {@code GET /api/v1/rocks/master}, que ya crea las Rocas Maestras del diagnóstico, y con eso el caso
 * pasaba aunque la compuerta estuviera rota. Acá nadie lee {@code /rocks/master}: la persona responde y termina su diagnóstico con los mismos casos de
 * uso que la app (las tres metas nacen de sus respuestas) y lo primero que toca sus rocas es la herramienta {@code proponer_plan_de_la_semana}, armada
 * con los beans reales salvo el modelo de lenguaje. Sin el arreglo, la compuerta lee cero rocas y la herramienta responde «No se creó ninguna
 * propuesta: todavía no tiene escritos sus tres objetivos…».
 *
 * <p>La herramienta se construye a mano porque solo existe con {@code confirmacion-con-botones} prendido; prenderlo abriría otro contexto de Spring
 * (como {@link CrearHabitoPersonalPorPropuestaIT}). El diagnóstico se publica una sola vez por contexto: si otra prueba de este mismo contexto ya lo
 * publicó, se usa esa versión.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class SerProponeConObjetivosDelDiagnosticoIT {

    private static final String DECLARACION = "Declaro que lo que respondo es verdad y autorizo a Renaser a usarlo para acompañarme.";

    @Autowired private PublicarDiagnosticoUseCase publicar;
    @Autowired private EditarDiagnosticoUseCase editar;
    @Autowired private AsignarFichaUseCase asignar;
    @Autowired private DiagnosticoDeLaPersonaUseCase diagnostico;
    @Autowired private PlanificarRocasPort planificarPort;
    @Autowired private ProponerAccionUseCase proponerAccion;
    @Autowired private MapaParaProponer mapa;
    @Autowired private CompuertaParaProponer compuerta;
    @Autowired private JdbcTemplate jdbc;

    private final ObjectMapper json = new ObjectMapper();
    private final List<UUID> usuarios = new ArrayList<>();

    @AfterEach
    void limpiar() {
        // ON DELETE CASCADE arrastra participación, estado de onboarding, respuestas, rocas y propuestas.
        usuarios.reversed().forEach(id -> jdbc.update("DELETE FROM renaser.usuarios WHERE id = ?", id));
        usuarios.clear();
    }

    @Test
    @DisplayName("con el diagnóstico terminado y sin haber abierto Plan, SER propone el plan de la semana y los objetivos quedan creados del diagnóstico")
    void proponeSinQueAbraPlan() { // spec 038 FR-014
        UserId admin = usuario("ADMIN", false);
        UserId persona = usuario("APRENDIZ", true);
        publicadoPor(admin);
        assertThat(asignar.asignar(admin, List.of(persona), TipoDeFicha.CON_DIAGNOSTICO).asignadas()).isEqualTo(1);

        responderYTerminar(persona);
        assertThat(rocasMaestrasDe(persona)).as("nadie leyó Plan todavía: no hay ninguna Roca Maestra").isZero();

        ResultadoHerramienta resultado = new ProponerPlanDeLaSemanaHerramienta(planificarPort, proponerAccion, mapa, compuerta)
                .ejecutar(persona, planDeLaSemana());

        assertThat(resultado).as("SER no debe responder «No se creó ninguna propuesta…»: %s", resultado)
                .isInstanceOf(ResultadoHerramienta.Exito.class);
        assertThat(((ResultadoHerramienta.Exito) resultado).contenido()).contains("Propuesta creada: Crear los objetivos de la semana.")
                .doesNotContain(CompuertaParaProponer.SIN_PROPUESTA);
        assertThat(proponerAccion.pendienteDe(persona, ProponerPlanDeLaSemanaHerramienta.NOMBRE)).as("la tarjeta queda pendiente de confirmar").isPresent();
        assertThat(jdbc.queryForList("""
                SELECT eje FROM renaser.rocas_maestras WHERE participante_id = ? AND origen = 'DIAGNOSTICO' AND confirmada_en IS NULL
                """, String.class, persona.value()))
                .as("las tres Rocas Maestras nacieron del diagnóstico, por confirmar")
                .containsExactlyInAnyOrder("CUERPO", "TRABAJO", "RELACIONES");
    }

    // ------------------------------------------------------------------------------------------------ ayudas

    private UserId usuario(String rol, boolean conPrograma) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO renaser.usuarios (id, email, nombre_completo, rol, estado)
                VALUES (?, ?, 'Persona IT', CAST(? AS renaser.rol_usuario), 'ACTIVO')
                """, id, id + "@renaser.test", rol);
        usuarios.add(id);
        if (conPrograma) {
            jdbc.update("INSERT INTO renaser.participantes_programa (usuario_id, dia_programa, programa_activado_en) VALUES (?, 10, now())", id);
        }
        return UserId.of(id);
    }

    /** Publica el borrador sembrado (con la declaración escrita, como en {@code DiagnosticoDeIngresoIT}) si este contexto todavía no tiene versión publicada. */
    private void publicadoPor(UserId admin) {
        BorradorAdministrado borrador = publicar.ver(admin);
        if (borrador.publicada() != null) {
            return;
        }
        PreguntaDelDiagnostico declaracion = borrador.secciones().stream().flatMap(s -> s.preguntas().stream())
                .map(EditarDiagnosticoUseCase.PreguntaAdministrada::pregunta)
                .filter(p -> "diag_p23".equals(p.clave())).findFirst().orElseThrow();
        editar.actualizarPregunta(admin, declaracion.id(), new PreguntaPedida(declaracion.seccionId(), declaracion.texto(), DECLARACION,
                declaracion.tipo(), declaracion.requerida(), declaracion.maximoOpciones(), declaracion.opciones(), declaracion.escala(),
                declaracion.condicion(), declaracion.alimenta(), declaracion.formaciones(), declaracion.precarga()));
        publicar.publicar(admin, 0);
    }

    /** Responde lo mínimo de cada pregunta según su tipo y su destino, y termina: nacen los tres objetivos, con su meta medible. */
    private void responderYTerminar(UserId persona) {
        List<RespuestaEntrante> respuestas = new ArrayList<>();
        for (PreguntaDelDiagnostico p : diagnostico.abrir(persona).ficha().preguntas()) {
            RespuestaEntrante r = switch (p.tipo()) {
                case TEXTO, AREA_TEXTO -> new RespuestaEntrante(p.id(), textoDe(p.alimenta()), null, null, null, null);
                case NUMERO -> new RespuestaEntrante(p.id(), null, BigDecimal.valueOf(numeroDe(p.alimenta())), null, null, null);
                case SELECCION_UNICA -> new RespuestaEntrante(p.id(), opcionDe(p), null, null, null, null);
                case CUADRICULA -> new RespuestaEntrante(p.id(), null, null, null, null, filasConPuntaje(p.opciones()));
                case CASILLA -> new RespuestaEntrante(p.id(), null, null, true, null, null);
                default -> null;
            };
            if (r != null) {
                respuestas.add(r);
            }
        }
        diagnostico.guardar(persona, respuestas);
        ResultadoDeTerminar fin = diagnostico.terminar(persona);
        assertThat(fin.objetivos()).as("del diagnóstico nacen tres objetivos").hasSize(3);
    }

    private static String textoDe(DestinoDeRespuesta destino) {
        if (destino == DestinoDeRespuesta.UNIDAD_CUERPO) {
            return "kg";
        }
        return destino == DestinoDeRespuesta.UNIDAD_NEGOCIO ? "S/ al mes" : "Respuesta de prueba";
    }

    /** Cuerpo: de 92 a 85 kg; Negocio: de 10 000 a 15 000 soles al mes; Relaciones: de 5 a 8 sobre 10. Cualquier otro número: la edad. */
    private static int numeroDe(DestinoDeRespuesta destino) {
        if (destino == null) {
            return 34;
        }
        return switch (destino) {
            case PARTIDA_CUERPO -> 92;
            case META_CUERPO -> 85;
            case PARTIDA_NEGOCIO -> 10000;
            case META_NEGOCIO -> 15000;
            case PARTIDA_RELACIONES -> 5;
            case META_RELACIONES -> 8;
            default -> 34;
        };
    }

    private static String opcionDe(PreguntaDelDiagnostico p) {
        if (p.alimenta() == DestinoDeRespuesta.PRIORIDAD_PRINCIPAL
                && p.opciones().stream().anyMatch(o -> "TRABAJO".equals(o.valor()))) {
            return "TRABAJO";
        }
        return p.opciones().getLast().valor();
    }

    private String filasConPuntaje(List<OpcionDelDiagnostico> filas) {
        ObjectNode puntajes = json.createObjectNode();
        filas.forEach(o -> puntajes.put(o.valor(), 3));
        return puntajes.toString();
    }

    private static InvocacionHerramienta planDeLaSemana() {
        return new InvocacionHerramienta(ProponerPlanDeLaSemanaHerramienta.NOMBRE, Map.of(ProponerPlanDeLaSemanaHerramienta.ARGUMENTO_PLAN, """
                {"objetivos":[{"eje":"CUERPO","titulo":"Entrenar tres días"},
                              {"eje":"TRABAJO","titulo":"Cerrar 2 ventas"},
                              {"eje":"RELACIONES","titulo":"Cenar en familia el domingo"}]}
                """));
    }

    private int rocasMaestrasDe(UserId persona) {
        return jdbc.queryForObject("SELECT count(*) FROM renaser.rocas_maestras WHERE participante_id = ?", Integer.class, persona.value());
    }
}
