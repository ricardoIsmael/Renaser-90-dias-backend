package com.renaser.os.notifications.infrastructure.adapter.in.event;

import com.renaser.os.moderacion.api.ContenidoOcultadoPorModeracionEvent;
import com.renaser.os.moderacion.api.DenunciaPorAtenderEvent;
import com.renaser.os.moderacion.api.DenunciaPorVencerEvent;
import com.renaser.os.moderacion.api.DenunciaResueltaEvent;
import com.renaser.os.notifications.application.ports.in.notificacion.EmitirNotificacionUseCase;
import com.renaser.os.notifications.application.ports.in.notificacion.EmitirNotificacionUseCase.EmitirNotificacionCommand;
import com.renaser.os.notifications.domain.model.notificacion.TipoNotificacion;
import com.renaser.os.shared.domain.UserId;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

/**
 * Los avisos de la moderación de Comunidad (spec 061, FR-018 y FR-019), por la bandeja y el push, con el tipo {@code ANUNCIO_SISTEMA}. <b>Ningún texto nombra a nadie
 * ni dice quién denunció</b>: los destinatarios llegan en el evento y el cuerpo es fijo. Cada aviso lleva su origen determinista (caso, destinatario y clase), así
 * una entrega repetida del evento no lo duplica. SIN-SUPERAR: son avisos de un solo hecho, no de un estado que se actualiza.
 */
@Component
class DenunciasNotificationListener {

    static final String RUTA_DE_LA_BANDEJA = "/admin/denuncias";

    private final EmitirNotificacionUseCase emitir;

    DenunciasNotificationListener(EmitirNotificacionUseCase emitir) {
        this.emitir = emitir;
    }

    @ApplicationModuleListener
    void on(DenunciaPorAtenderEvent evento) {
        avisarATodos(evento.moderadores(), evento.denunciaId(), "nueva", "Denuncia nueva", "Hay una denuncia nueva por revisar.");
    }

    @ApplicationModuleListener
    void on(DenunciaPorVencerEvent evento) {
        String clase = evento.vencida() ? "vencida" : "mitad";
        String cuerpo = evento.vencida() ? "Una denuncia venció sin atender." : "Una denuncia sigue sin atender y vence pronto.";
        avisarATodos(evento.moderadores(), evento.denunciaId(), clase, "Denuncia sin atender", cuerpo);
    }

    @ApplicationModuleListener
    void on(DenunciaResueltaEvent evento) {
        String cuerpo = evento.huboMedidas() ? "Revisamos tu denuncia y tomamos medidas."
                : "Revisamos tu denuncia y no encontramos que incumpla las normas. Gracias por avisar.";
        avisarATodos(evento.denunciantes(), evento.denunciaId(), "resuelta", "Revisamos tu denuncia", cuerpo, null);
    }

    @ApplicationModuleListener
    void on(ContenidoOcultadoPorModeracionEvent evento) {
        String que = switch (evento.tipo()) {
            case "COMENTARIO" -> "comentario";
            case "MENSAJE" -> "mensaje";
            default -> "publicación";
        };
        avisarATodos(List.of(evento.autorId()), evento.denunciaId(), "oculto", "Moderación de la comunidad",
                "Un moderador ocultó tu " + que + " porque no cumple las normas de la comunidad.", null);
    }

    private void avisarATodos(List<UUID> destinatarios, UUID denunciaId, String clase, String titulo, String cuerpo) {
        avisarATodos(destinatarios, denunciaId, clase, titulo, cuerpo, RUTA_DE_LA_BANDEJA);
    }

    private void avisarATodos(List<UUID> destinatarios, UUID denunciaId, String clase, String titulo, String cuerpo, String ruta) {
        for (UUID destinatario : destinatarios) {
            UUID origen = UUID.nameUUIDFromBytes(("denuncia|" + denunciaId + "|" + destinatario + "|" + clase).getBytes(StandardCharsets.UTF_8));
            emitir.emitir(new EmitirNotificacionCommand(UserId.of(destinatario), TipoNotificacion.ANUNCIO_SISTEMA, titulo, cuerpo, ruta, origen));
        }
    }
}
