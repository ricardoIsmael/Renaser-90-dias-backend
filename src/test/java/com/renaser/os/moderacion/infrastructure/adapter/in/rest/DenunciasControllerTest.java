package com.renaser.os.moderacion.infrastructure.adapter.in.rest;

import com.renaser.os.chat.domain.model.conversacion.ConversacionId;
import com.renaser.os.chat.domain.model.mensaje.Mensaje;
import com.renaser.os.chat.domain.model.mensaje.MensajeId;
import com.renaser.os.chat.domain.model.mensaje.TipoMensaje;
import com.renaser.os.chat.infrastructure.adapter.in.rest.mensaje.MensajeResponse;
import com.renaser.os.moderacion.application.ports.in.BandejaDeDenunciasUseCase.Denunciado;
import com.renaser.os.moderacion.application.ports.in.BandejaDeDenunciasUseCase.DetalleDeDenuncia;
import com.renaser.os.moderacion.application.ports.in.BandejaDeDenunciasUseCase.ResumenDeDenuncia;
import com.renaser.os.moderacion.application.ports.in.BandejaDeDenunciasUseCase;
import com.renaser.os.moderacion.application.ports.in.DenunciarUseCase;
import com.renaser.os.moderacion.application.ports.in.DenunciarUseCase.ResultadoDeDenunciar;
import com.renaser.os.moderacion.application.ports.in.ResolverDenunciaUseCase;
import com.renaser.os.moderacion.domain.model.ContextoDeMensaje;
import com.renaser.os.moderacion.domain.model.MotivoConCantidad;
import com.renaser.os.moderacion.domain.model.MotivoDeDenuncia;
import com.renaser.os.moderacion.domain.model.TipoDeObjetoDenunciado;
import com.renaser.os.shared.domain.UserId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Lo que sale por HTTP de denunciar y de la bandeja: el contrato que lee la app y lo que nunca debe salir (spec 061). */
class DenunciasControllerTest {

    private final UserId yo = UserId.of(UUID.randomUUID());
    private final UUID objetivo = UUID.randomUUID();

    // spec 061 FR-007
    @Test
    @DisplayName("la respuesta de denunciar es la misma tenga o no el caso otras denuncias: solo estado y yaDenunciada; 201 si se creó, 200 si ya estaba")
    void respuestaDeDenunciar() {
        DenunciarUseCase caso = mock(DenunciarUseCase.class);
        DenunciasController controlador = new DenunciasController(caso);
        var pedido = new DenunciasController.DenunciaRequest(TipoDeObjetoDenunciado.PUBLICACION, objetivo, null, MotivoDeDenuncia.ACOSO, null);

        when(caso.denunciar(any())).thenReturn(new ResultadoDeDenunciar(false));
        ResponseEntity<Map<String, Object>> creada = controlador.denunciar(yo, pedido);
        when(caso.denunciar(any())).thenReturn(new ResultadoDeDenunciar(true));
        ResponseEntity<Map<String, Object>> repetida = controlador.denunciar(yo, pedido);

        assertThat(creada.getStatusCode().value()).isEqualTo(201);
        assertThat(repetida.getStatusCode().value()).isEqualTo(200);
        assertThat(creada.getBody()).containsOnlyKeys("estado", "yaDenunciada").containsEntry("estado", "enviada").containsEntry("yaDenunciada", false);
        assertThat(repetida.getBody()).containsOnlyKeys("estado", "yaDenunciada").containsEntry("yaDenunciada", true);
    }

    // spec 061 FR-016, SC-002
    @Test
    @DisplayName("la bandeja y el detalle no traen ningún campo de quien denunció; el contexto va con etiquetas, no con nombres")
    void bandejaSinDenunciantes() {
        BandejaDeDenunciasUseCase bandeja = mock(BandejaDeDenunciasUseCase.class);
        UUID caso = UUID.randomUUID();
        Instant vence = Instant.parse("2026-12-01T01:25:00Z");
        ResumenDeDenuncia resumen = new ResumenDeDenuncia(caso, TipoDeObjetoDenunciado.MENSAJE, "ESCUELA", 0, "ABIERTA", null, 2,
                List.of(new MotivoConCantidad(MotivoDeDenuncia.ACOSO, 2)), "extracto", vence.minusSeconds(60), vence, false, false,
                new Denunciado(UUID.randomUUID(), "Persona denunciada", null, "TRAINEE"));
        DetalleDeDenuncia detalle = new DetalleDeDenuncia(resumen, "texto", null, List.of(new ContextoDeMensaje("anterior", "TEXTO", true, vence),
                new ContextoDeMensaje("de otra persona", "TEXTO", false, vence)), List.of("me insulta"), false, null);
        when(bandeja.listar(yo, true, null, 0)).thenReturn(List.of(resumen));
        when(bandeja.ver(yo, caso)).thenReturn(detalle);
        DenunciasAdminController controlador = new DenunciasAdminController(bandeja, mock(ResolverDenunciaUseCase.class));

        Map<String, Object> lista = controlador.listar(yo, null, null, null);
        Map<String, Object> ficha = controlador.ver(yo, caso);

        assertThat(lista).containsOnlyKeys("items", "nextCursor");
        assertThat(ficha).containsEntry("prioridad", 0).containsEntry("motivoPrincipal", "Acoso o insultos").containsEntry("copiaTexto", "texto")
                .containsEntry("autorNombre", "Persona denunciada");
        assertThat(ficha.keySet()).noneMatch(clave -> clave.toLowerCase().contains("denunciante") && !clave.equals("denuncianteMarcado"));
        List<String> autores = ((List<?>) ficha.get("contexto")).stream().map(fila -> String.valueOf(((Map<?, ?>) fila).get("autor"))).toList();
        assertThat(autores).containsExactly("Persona denunciada", "Otra persona");
    }

    // spec 061 SC-010, FR-038
    @Test
    @DisplayName("la respuesta de un mensaje solo gana campos: blocked va en false para quien no bloqueó a nadie, y lo que ya existía no cambia")
    void contratoAditivo() {
        Mensaje mensaje = Mensaje.escribir(MensajeId.of(UUID.randomUUID()), new ConversacionId(UUID.randomUUID()), yo, TipoMensaje.TEXTO, "hola", null, null,
                null, null, null, null, Instant.parse("2026-11-30T01:25:00Z"));

        MensajeResponse respuesta = MensajeResponse.from(mensaje);

        assertThat(respuesta.blocked()).isFalse();
        assertThat(respuesta.type()).isEqualTo("TEXT");
        assertThat(respuesta.text()).isEqualTo("hola");
        assertThat(respuesta.hidden()).isFalse();
    }
}
