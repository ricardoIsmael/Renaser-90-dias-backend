package com.renaser.os.chat.application.services;

import com.renaser.os.chat.application.ports.in.mensaje.MensajeEnriquecido;
import com.renaser.os.chat.domain.model.conversacion.ConversacionId;
import com.renaser.os.chat.domain.model.mensaje.Mensaje;
import com.renaser.os.chat.domain.model.mensaje.MensajeId;
import com.renaser.os.chat.domain.model.mensaje.TipoMensaje;
import com.renaser.os.shared.domain.UserId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class LeyendasDeModeracionTest {

    private final ConversacionId conversacion = new ConversacionId(UUID.randomUUID());
    private final UserId yo = UserId.of(UUID.randomUUID());
    private final UserId bloqueado = UserId.of(UUID.randomUUID());
    private final UserId otra = UserId.of(UUID.randomUUID());

    private MensajeEnriquecido de(UserId emisor, String texto) {
        Mensaje m = Mensaje.escribir(MensajeId.of(UUID.randomUUID()), conversacion, emisor, TipoMensaje.IMAGEN, texto, "bucket", "chat/" + conversacion.value()
                + "/fotos/x", "image/jpeg", 10, null, null, Instant.parse("2026-11-30T01:25:00Z"));
        return new MensajeEnriquecido(m, "Nombre", "avatar", null, "https://firmada");
    }

    // spec 061 FR-021, FR-038
    @Test
    @DisplayName("el mensaje de una persona bloqueada llega como texto con la leyenda, sin foto, nombre ni avatar, y con la marca blocked")
    void deBloqueada() {
        List<MensajeEnriquecido> pagina = LeyendasDeModeracion.deLaPagina(List.of(de(bloqueado, "secreto"), de(otra, "hola")), yo, Set.of(bloqueado), Set.of());

        MensajeEnriquecido bloqueadaVista = pagina.get(0);
        assertThat(bloqueadaVista.deBloqueado()).isTrue();
        assertThat(bloqueadaVista.mensaje().tipo()).isEqualTo(TipoMensaje.TEXTO);
        assertThat(bloqueadaVista.mensaje().texto()).isEqualTo("Mensaje de una persona que bloqueaste");
        assertThat(bloqueadaVista.mensaje().mediaRuta()).isNull();
        assertThat(bloqueadaVista.mediaUrl()).isNull();
        assertThat(bloqueadaVista.nombreEmisor()).isNull();
        assertThat(bloqueadaVista.avatarEmisor()).isNull();
        assertThat(pagina.get(1).deBloqueado()).isFalse();
        assertThat(pagina.get(1).mensaje().texto()).isEqualTo("hola");
    }

    // spec 061 FR-012
    @Test
    @DisplayName("un mensaje oculto por moderación llega con «Mensaje oculto por moderación» y sin su foto")
    void ocultoPorModeracion() {
        MensajeEnriquecido oculto = new MensajeEnriquecido(de(otra, "malo").mensaje().ocultadoPorModeracion(), "Nombre", null, null, "https://firmada");

        MensajeEnriquecido visto = LeyendasDeModeracion.deLaPagina(List.of(oculto), yo, Set.of(), Set.of()).get(0);

        assertThat(visto.mensaje().texto()).isEqualTo("Mensaje oculto por moderación");
        assertThat(visto.mediaUrl()).isNull();
        assertThat(visto.mensaje().oculto()).isTrue();
    }

    // spec 061 (decisión del 30/11)
    @Test
    @DisplayName("el mensaje que quien mira denunció llega con la leyenda y sin foto, también como último mensaje de la bandeja")
    void denunciadoPorQuienMira() {
        MensajeEnriquecido denunciado = de(otra, "ofensivo");
        java.util.Set<UUID> ids = Set.of(denunciado.mensaje().id().value());

        MensajeEnriquecido visto = LeyendasDeModeracion.deLaPagina(List.of(denunciado), yo, Set.of(), ids).get(0);

        assertThat(visto.mensaje().texto()).isEqualTo("Mensaje que denunciaste");
        assertThat(visto.mensaje().mediaRuta()).isNull();
        assertThat(visto.mediaUrl()).isNull();
        assertThat(LeyendasDeModeracion.ultimoParaMostrar(denunciado.mensaje(), yo, Set.of(), ids).texto()).isEqualTo("Mensaje que denunciaste");
    }

    // spec 061 FR-021
    @Test
    @DisplayName("lo propio nunca se esconde, ni siquiera si la persona está bloqueada")
    void loPropio() {
        MensajeEnriquecido mio = de(yo, "mío");

        assertThat(LeyendasDeModeracion.deLaPagina(List.of(mio), yo, Set.of(yo), Set.of()).get(0).mensaje().texto()).isEqualTo("mío");
    }

    // spec 061 FR-021
    @Test
    @DisplayName("el último mensaje de la bandeja de chats tampoco filtra el texto de alguien bloqueado")
    void ultimoDeLaBandeja() {
        Mensaje ultimo = de(bloqueado, "texto privado").mensaje();

        assertThat(LeyendasDeModeracion.ultimoParaMostrar(ultimo, yo, Set.of(bloqueado), Set.of()).texto()).isEqualTo("Mensaje de una persona que bloqueaste");
        assertThat(LeyendasDeModeracion.ultimoParaMostrar(null, yo, Set.of(bloqueado), Set.of())).isNull();
    }
}
