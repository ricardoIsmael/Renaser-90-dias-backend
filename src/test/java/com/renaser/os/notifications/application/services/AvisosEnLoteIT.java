package com.renaser.os.notifications.application.services;

import com.renaser.os.TestcontainersConfiguration;
import com.renaser.os.notifications.application.ports.in.notificacion.EmitirNotificacionUseCase.EmitirNotificacionCommand;
import com.renaser.os.notifications.application.ports.out.push.MensajePush;
import com.renaser.os.notifications.application.ports.out.push.PushPort;
import com.renaser.os.notifications.domain.model.notificacion.TipoNotificacion;
import com.renaser.os.notifications.domain.model.tokenpush.TokenPush;
import com.renaser.os.shared.domain.UserId;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Plan de escala, foco 6a (A-6, E-706): el aviso de un mensaje de chat se emite en lote ({@link NotificacionService#emitirEnLote}) y no con un
 * {@code emitir} por destinatario (≈ 8 sentencias por persona; en la comunidad general, decenas de miles por mensaje).
 *
 * <p>Contra Postgres de verdad (el push se captura con un doble de {@link PushPort}):
 * <ul>
 *   <li><b>Lo mismo que de a uno.</b> Una población con de todo —con la preferencia de mensajes apagada, con la preferencia prendida a propósito,
 *   suspendidas, una cuenta de prueba de «ver como», una ya avisada de ese mensaje (el outbox lo reentregó), una sin tokens y una que no existe—
 *   recibe el MISMO aviso por los dos caminos: las mismas filas con el mismo título, cuerpo y ruta, y el push a las mismas personas con el mismo
 *   texto. El camino de a uno es el {@code emitir} de siempre con otro mensaje de origen.</li>
 *   <li><b>No crece con los destinatarios.</b> Las sentencias de avisar a 3 personas y a 50 son las mismas (todas entran en un lote): 5 y 5
 *   al escribir esto. De a una, con los mismos destinatarios, eran 15 y 244.</li>
 * </ul>
 */
@SpringBootTest
@Import({TestcontainersConfiguration.class, ContadorDeSentencias.class})
class AvisosEnLoteIT {

    private static final TipoNotificacion TIPO = TipoNotificacion.MENSAJE_CHAT;

    @MockitoBean
    private PushPort pushPort;

    @Autowired
    private NotificacionService servicio;
    @Autowired
    private JdbcTemplate jdbc;

    private final List<UUID> usuarios = new ArrayList<>();
    private final Map<String, UserId> gente = new HashMap<>();

    @BeforeEach
    void sembrar() {
        when(pushPort.enviar(anyList(), any())).thenReturn(List.of());
    }

    @AfterEach
    void limpiar() {
        usuarios.forEach(id -> jdbc.update("DELETE FROM renaser.notificaciones WHERE usuario_id = ?", id));
        usuarios.forEach(id -> jdbc.update("DELETE FROM renaser.tokens_push WHERE usuario_id = ?", id));
        usuarios.forEach(id -> jdbc.update("DELETE FROM renaser.preferencias_notificacion WHERE usuario_id = ?", id));
        usuarios.forEach(id -> jdbc.update("DELETE FROM renaser.usuarios WHERE id = ?", id));
        usuarios.clear();
        gente.clear();
    }

    @Test
    @DisplayName("foco 6a: en lote avisa a las mismas personas, con el mismo texto y el mismo push, que de a una")
    void enLoteEsLoMismoQueDeAUna() {
        List<UserId> poblacion = poblacion();
        UUID deAUna = UUID.randomUUID();
        UUID enLote = UUID.randomUUID();
        yaAvisada(gente.get("ya avisada"), deAUna);
        yaAvisada(gente.get("ya avisada"), enLote);

        clearInvocations(pushPort);
        for (EmitirNotificacionCommand comando : comandos(poblacion, deAUna)) {
            servicio.emitir(comando);
        }
        Map<UserId, MensajePush> pushDeAUna = pushes();

        clearInvocations(pushPort);
        Set<UserId> avisadosEnLote = servicio.emitirEnLote(comandos(poblacion, enLote));
        Map<UserId, MensajePush> pushEnLote = pushes();

        assertThat(filas(enLote)).as("las filas del aviso en lote contra las de a una (destinatario, título, cuerpo, ruta)")
                .isEqualTo(filas(deAUna));
        assertThat(avisadosEnLote).as("lo que devuelve emitirEnLote: a quiénes se les guardó")
                .containsExactlyInAnyOrderElementsOf(filas(enLote).keySet());
        assertThat(pushEnLote).as("el push en lote contra el de a una (a quién y con qué texto)").isEqualTo(pushDeAUna);

        // La grilla no es vacía: cada caso hizo lo suyo.
        assertThat(filas(enLote).keySet())
                .contains(gente.get("común 1"), gente.get("prendida"), gente.get("suspendida 1"), gente.get("sin tokens"))
                .doesNotContain(gente.get("apagada 1"), gente.get("apagada 5"), gente.get("de prueba"), gente.get("ya avisada"),
                        gente.get("no existe"));
        assertThat(pushEnLote.keySet()).contains(gente.get("común 1"), gente.get("prendida"))
                .doesNotContain(gente.get("suspendida 1"), gente.get("suspendida 2"), gente.get("sin tokens"), gente.get("ya avisada"));
    }

    @Test
    @DisplayName("foco 6a: avisar a 3 personas y a 50 cuesta las mismas sentencias")
    void elCostoNoCreceConLosDestinatarios() {
        List<UserId> tres = new ArrayList<>();
        List<UserId> cincuenta = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            UserId persona = persona("invariancia " + i, "ACTIVO", false);
            conToken(persona);
            if (i % 10 == 0) {
                jdbc.update("INSERT INTO renaser.preferencias_notificacion (usuario_id, tipo, habilitada) VALUES (?, 'MENSAJE_CHAT', ?)",
                        persona.value(), i % 20 == 0);
            }
            cincuenta.add(persona);
            if (i < 3) {
                tres.add(persona);
            }
        }
        servicio.emitirEnLote(comandos(tres, UUID.randomUUID())); // calienta lo que se lee una vez por proceso

        long conTres = ContadorDeSentencias.contar(() -> servicio.emitirEnLote(comandos(tres, UUID.randomUUID())));
        long conCincuenta = ContadorDeSentencias.contar(() -> servicio.emitirEnLote(comandos(cincuenta, UUID.randomUUID())));

        // El camino de antes, de a una, con los mismos destinatarios: crece con cada persona.
        long deAUnaConTres = ContadorDeSentencias.contar(() -> comandos(tres, UUID.randomUUID()).forEach(servicio::emitir));
        long deAUnaConCincuenta = ContadorDeSentencias.contar(() -> comandos(cincuenta, UUID.randomUUID()).forEach(servicio::emitir));

        assertThat(conTres).as("hubo sentencias que contar").isPositive();
        assertThat(conCincuenta).as("sentencias para avisar a 50 contra 3 (de a una eran ≈ 8 por persona)").isEqualTo(conTres);
        assertThat(deAUnaConCincuenta).as("de a una, el costo crece con cada persona (lo que el lote evita)").isGreaterThan(deAUnaConTres + 47 * 4);
    }

    // ── Escenario ───────────────────────────────────────────────────────────

    /** Con de todo; todas con un token salvo «sin tokens» y «no existe». */
    private List<UserId> poblacion() {
        List<UserId> poblacion = new ArrayList<>();
        for (int i = 1; i <= 30; i++) {
            poblacion.add(conToken(persona("común " + i, "ACTIVO", false)));
        }
        for (int i = 1; i <= 5; i++) {
            UserId apagada = conToken(persona("apagada " + i, "ACTIVO", false));
            jdbc.update("INSERT INTO renaser.preferencias_notificacion (usuario_id, tipo, habilitada) VALUES (?, 'MENSAJE_CHAT', false)",
                    apagada.value());
            poblacion.add(apagada);
        }
        UserId prendida = conToken(persona("prendida", "ACTIVO", false));
        jdbc.update("INSERT INTO renaser.preferencias_notificacion (usuario_id, tipo, habilitada) VALUES (?, 'MENSAJE_CHAT', true)",
                prendida.value());
        poblacion.add(prendida);
        poblacion.add(conToken(persona("suspendida 1", "SUSPENDIDO", false)));
        poblacion.add(conToken(persona("suspendida 2", "SUSPENDIDO", false)));
        poblacion.add(conToken(persona("de prueba", "ACTIVO", true)));
        poblacion.add(conToken(persona("ya avisada", "ACTIVO", false)));
        poblacion.add(persona("sin tokens", "ACTIVO", false));
        UserId fantasma = UserId.of(UUID.randomUUID());
        gente.put("no existe", fantasma);
        poblacion.add(fantasma);
        return poblacion;
    }

    /** Un texto distinto por persona, como el del chat (el nombre del chat y los sin leer son de cada una). */
    private List<EmitirNotificacionCommand> comandos(List<UserId> destinatarios, UUID mensaje) {
        List<EmitirNotificacionCommand> comandos = new ArrayList<>();
        for (int i = 0; i < destinatarios.size(); i++) {
            comandos.add(new EmitirNotificacionCommand(destinatarios.get(i), TIPO, "Fénix (" + (i + 2) + " mensajes nuevos)",
                    "Ana Pérez: hola " + i, "/chat/fenix", mensaje));
        }
        return comandos;
    }

    private UserId persona(String nombre, String estado, boolean deCuentaDePrueba) {
        UUID id = UUID.randomUUID();
        String email = deCuentaDePrueba ? "ver-como+" + id + "@renaser.invalid" : "lote-" + id + "@renaser.test";
        jdbc.update("""
                INSERT INTO renaser.usuarios (id, email, nombre_completo, rol, estado, es_cuenta_de_prueba)
                VALUES (?, ?, ?, 'APRENDIZ', CAST(? AS renaser.estado_usuario), ?)
                """, id, email, nombre, estado, deCuentaDePrueba);
        usuarios.add(id);
        UserId persona = UserId.of(id);
        gente.put(nombre, persona);
        return persona;
    }

    private UserId conToken(UserId persona) {
        jdbc.update("""
                INSERT INTO renaser.tokens_push (id, usuario_id, token, plataforma, creado_en, actualizado_en)
                VALUES (?, ?, ?, 'ANDROID', now(), now())
                """, UUID.randomUUID(), persona.value(), "ExponentPushToken[" + UUID.randomUUID() + "]");
        return persona;
    }

    private void yaAvisada(UserId persona, UUID mensaje) {
        jdbc.update("""
                INSERT INTO renaser.notificaciones (usuario_id, tipo, titulo, cuerpo, ruta_app, origen_evento_id)
                VALUES (?, 'MENSAJE_CHAT', 'antes', 'antes', '/chat/fenix', ?)
                """, persona.value(), mensaje);
    }

    /** Las filas NUEVAS de ese mensaje (sin la que ya estaba), por destinatario: título, cuerpo y ruta. */
    private Map<UserId, String> filas(UUID mensaje) {
        return jdbc.query("""
                        SELECT usuario_id, titulo, cuerpo, ruta_app FROM renaser.notificaciones
                        WHERE origen_evento_id = ? AND tipo = 'MENSAJE_CHAT' AND titulo <> 'antes'
                        """, (fila, n) -> Map.entry(UserId.of(fila.getObject("usuario_id", UUID.class)),
                        fila.getString("titulo") + " | " + fila.getString("cuerpo") + " | " + fila.getString("ruta_app")), mensaje)
                .stream().collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    /** El push que salió, por destinatario (el dueño de los tokens): el mensaje entero. */
    @SuppressWarnings("unchecked")
    private Map<UserId, MensajePush> pushes() {
        Map<UserId, MensajePush> porPersona = new HashMap<>();
        if (mockingDetails(pushPort).getInvocations().isEmpty()) {
            return porPersona;
        }
        ArgumentCaptor<List<TokenPush>> tokens = ArgumentCaptor.forClass(List.class);
        ArgumentCaptor<MensajePush> mensajes = ArgumentCaptor.forClass(MensajePush.class);
        verify(pushPort, atLeast(1)).enviar(tokens.capture(), mensajes.capture());
        for (int i = 0; i < tokens.getAllValues().size(); i++) {
            for (TokenPush token : tokens.getAllValues().get(i)) {
                porPersona.put(token.usuarioId(), mensajes.getAllValues().get(i));
            }
        }
        return porPersona;
    }
}
