package com.renaser.os.chat.application.services;

import com.renaser.os.chat.api.MensajesDeChatDenunciables.MensajeDeChat;
import com.renaser.os.chat.application.ports.in.conversacion.AutorizarAccesoAConversacionUseCase;
import com.renaser.os.chat.application.ports.out.conversacion.LoadConversacionPort;
import com.renaser.os.chat.application.ports.out.mensaje.LoadMensajePort;
import com.renaser.os.chat.application.ports.out.mensaje.SaveMensajePort;
import com.renaser.os.chat.domain.model.conversacion.Conversacion;
import com.renaser.os.chat.domain.model.conversacion.ConversacionId;
import com.renaser.os.chat.domain.model.conversacion.TipoConversacion;
import com.renaser.os.chat.domain.model.mensaje.Mensaje;
import com.renaser.os.chat.domain.model.mensaje.MensajeId;
import com.renaser.os.chat.domain.model.mensaje.TipoMensaje;
import com.renaser.os.shared.domain.Formacion;
import com.renaser.os.shared.domain.UserId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ModeracionDelChatServiceTest {

    private static final Instant T0 = Instant.parse("2026-11-30T01:25:00Z");

    private final LoadMensajePort mensajes = mock(LoadMensajePort.class);
    private final LoadConversacionPort conversaciones = mock(LoadConversacionPort.class);
    private final SaveMensajePort guardar = mock(SaveMensajePort.class);
    private final AutorizarAccesoAConversacionUseCase autorizacion = mock(AutorizarAccesoAConversacionUseCase.class);
    private final ModeracionDelChatService servicio = new ModeracionDelChatService(mensajes, conversaciones, guardar, autorizacion);

    private final ConversacionId conversacion = new ConversacionId(UUID.randomUUID());
    private final UserId denunciado = UserId.of(UUID.randomUUID());
    private final UserId denunciante = UserId.of(UUID.randomUUID());

    @BeforeEach
    void preparar() {
        when(autorizacion.puedeVer(conversacion, denunciante)).thenReturn(true);
    }

    private Mensaje mensaje(UserId emisor, String texto, int segundos) {
        return Mensaje.escribir(MensajeId.of(UUID.randomUUID()), conversacion, emisor, TipoMensaje.TEXTO, texto, null, null, null, null, null, null,
                T0.plusSeconds(segundos));
    }

    private Mensaje denunciadoMensaje() {
        Mensaje denunciado = mensaje(this.denunciado, "el denunciado", 100);
        when(mensajes.porId(denunciado.id())).thenReturn(Optional.of(denunciado));
        return denunciado;
    }

    private void conversacionDe(TipoConversacion tipo) {
        Conversacion c = tipo == TipoConversacion.DIRECTA
                ? Conversacion.rehydrate(conversacion, tipo, null, "a_b", null, T0, Formacion.ESCUELA)
                : Conversacion.rehydrate(conversacion, tipo, UUID.randomUUID(), null, "Grupo", T0, Formacion.ESCUELA);
        when(conversaciones.porId(conversacion)).thenReturn(Optional.of(c));
    }

    // spec 061 FR-006, SC-002
    @Test
    @DisplayName("en un 1 a 1 el contexto solo trae lo que escribió la persona denunciada: lo del otro participante, que es quien denunció, no viaja")
    void unoAUnoNoDelataAlDenunciante() {
        Mensaje objetivo = denunciadoMensaje();
        conversacionDe(TipoConversacion.DIRECTA);
        when(mensajes.pagina(any(), any(), anyInt())).thenReturn(List.of(mensaje(denunciante, "lo que escribió quien denuncia", 90),
                mensaje(denunciado, "otro del denunciado", 80)));

        MensajeDeChat visto = servicio.mensajeVisiblePara(objetivo.id().value(), denunciante).orElseThrow();

        assertThat(visto.deGrupo()).isFalse();
        assertThat(visto.anteriores()).extracting(m -> m.texto()).containsExactly("otro del denunciado");
        assertThat(visto.anteriores()).allMatch(m -> m.delDenunciado());
        assertThat(visto.anteriores().toString()).doesNotContain(denunciante.value().toString());
    }

    // spec 061 FR-006
    @Test
    @DisplayName("en un grupo el contexto trae los 5 anteriores, del más viejo al más nuevo, sin ids ni nombres de nadie")
    void grupoTraeTodos() {
        Mensaje objetivo = denunciadoMensaje();
        conversacionDe(TipoConversacion.CELULA);
        when(mensajes.pagina(any(), any(), anyInt())).thenReturn(List.of(mensaje(denunciante, "reciente", 90), mensaje(denunciado, "antiguo", 80)));

        MensajeDeChat visto = servicio.mensajeVisiblePara(objetivo.id().value(), denunciante).orElseThrow();

        assertThat(visto.deGrupo()).isTrue();
        assertThat(visto.anteriores()).extracting(m -> m.texto()).containsExactly("antiguo", "reciente");
        assertThat(visto.anteriores().toString()).doesNotContain(denunciante.value().toString());
    }

    // spec 061 FR-003
    @Test
    @DisplayName("si quien denuncia no puede ver la conversación, el mensaje no existe para él")
    void sinAcceso() {
        Mensaje objetivo = denunciadoMensaje();
        conversacionDe(TipoConversacion.CELULA);
        when(autorizacion.puedeVer(conversacion, denunciante)).thenReturn(false);

        assertThat(servicio.mensajeVisiblePara(objetivo.id().value(), denunciante)).isEmpty();
    }

    // spec 061 FR-012
    @Test
    @DisplayName("ocultar un mensaje pone oculto = true y es idempotente; restaurar lo devuelve")
    void ocultarYRestaurar() {
        Mensaje objetivo = denunciadoMensaje();

        assertThat(servicio.ocultarMensaje(objetivo.id().value())).isTrue();
        verify(guardar).save(org.mockito.ArgumentMatchers.argThat(m -> m.oculto()));

        Mensaje oculto = objetivo.ocultadoPorModeracion();
        when(mensajes.porId(objetivo.id())).thenReturn(Optional.of(oculto));
        assertThat(servicio.ocultarMensaje(objetivo.id().value())).isFalse();
        assertThat(servicio.restaurarMensaje(objetivo.id().value())).isTrue();
    }
}
