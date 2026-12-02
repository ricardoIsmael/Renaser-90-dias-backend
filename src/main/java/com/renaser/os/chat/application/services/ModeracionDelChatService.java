package com.renaser.os.chat.application.services;

import com.renaser.os.chat.api.MensajesDeChatDenunciables;
import com.renaser.os.chat.application.ports.in.conversacion.AutorizarAccesoAConversacionUseCase;
import com.renaser.os.chat.application.ports.out.conversacion.LoadConversacionPort;
import com.renaser.os.chat.application.ports.out.mensaje.LoadMensajePort;
import com.renaser.os.chat.application.ports.out.mensaje.SaveMensajePort;
import com.renaser.os.chat.domain.model.conversacion.Conversacion;
import com.renaser.os.chat.domain.model.conversacion.TipoConversacion;
import com.renaser.os.chat.domain.model.mensaje.Mensaje;
import com.renaser.os.chat.domain.model.mensaje.MensajeId;
import com.renaser.os.shared.domain.UserId;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * La cara de la spec 061 que el chat le da a `moderacion`: leer un mensaje denunciado con la misma puerta de visibilidad del chat y retirarlo. No cambia ninguna
 * regla del chat: la autorización es {@link AutorizarAccesoAConversacionUseCase} y retirar es poner la columna {@code oculto} que ya existía.
 */
@Service
class ModeracionDelChatService implements MensajesDeChatDenunciables {

    private static final int MENSAJES_DE_CONTEXTO = 5;

    private final LoadMensajePort loadMensajePort;
    private final LoadConversacionPort loadConversacionPort;
    private final SaveMensajePort saveMensajePort;
    private final AutorizarAccesoAConversacionUseCase autorizacion;

    ModeracionDelChatService(LoadMensajePort loadMensajePort, LoadConversacionPort loadConversacionPort,
                             SaveMensajePort saveMensajePort, AutorizarAccesoAConversacionUseCase autorizacion) {
        this.loadMensajePort = loadMensajePort;
        this.loadConversacionPort = loadConversacionPort;
        this.saveMensajePort = saveMensajePort;
        this.autorizacion = autorizacion;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<MensajeDeChat> mensajeVisiblePara(UUID mensajeId, UserId quienMira) {
        Optional<Mensaje> mensaje = loadMensajePort.porId(MensajeId.of(mensajeId))
                .filter(m -> !m.esDelPrograma() && !m.oculto());
        return mensaje.flatMap(m -> loadConversacionPort.porId(m.conversacionId())
                .filter(conversacion -> autorizacion.puedeVer(conversacion.id(), quienMira))
                .map(conversacion -> aDenunciable(m, conversacion)));
    }

    @Override
    @Transactional
    public boolean ocultarMensaje(UUID mensajeId) {
        Optional<Mensaje> mensaje = loadMensajePort.porId(MensajeId.of(mensajeId)).filter(m -> !m.oculto());
        mensaje.ifPresent(m -> saveMensajePort.save(m.ocultadoPorModeracion()));
        return mensaje.isPresent();
    }

    @Override
    @Transactional
    public boolean restaurarMensaje(UUID mensajeId) {
        Optional<Mensaje> mensaje = loadMensajePort.porId(MensajeId.of(mensajeId)).filter(Mensaje::oculto);
        mensaje.ifPresent(m -> saveMensajePort.save(m.restauradoPorModeracion()));
        return mensaje.isPresent();
    }

    private MensajeDeChat aDenunciable(Mensaje mensaje, Conversacion conversacion) {
        boolean deGrupo = conversacion.tipo() == TipoConversacion.CELULA || conversacion.tipo() == TipoConversacion.GLOBAL;
        return new MensajeDeChat(mensaje.id().value(), conversacion.id().value(), mensaje.emisorId(),
                conversacion.formacion().codigo(), deGrupo, mensaje.texto(), mensaje.mediaRuta(), anterioresA(mensaje, deGrupo));
    }

    /**
     * Los hasta 5 mensajes anteriores, del más viejo al más nuevo. <b>En un 1 a 1 o en soporte solo van los de la persona denunciada</b>: ahí el único otro
     * participante es quien denunció, y mostrar lo que escribió (aunque sin nombre) delataría quién fue (SC-002). En un grupo van todos, sin nombres.
     * Los retirados por moderación no se copian (ya no se deben ver); los retirados por moderación no se copian (ya no se deben ver). */
    private List<MensajeDelContexto> anterioresA(Mensaje mensaje, boolean deGrupo) {
        List<Mensaje> recientesPrimero = loadMensajePort.pagina(mensaje.conversacionId(), mensaje.creadoEn(), MENSAJES_DE_CONTEXTO);
        List<MensajeDelContexto> contexto = recientesPrimero.stream()
                .filter(anterior -> !anterior.oculto() && anterior.eliminadoEn() == null)
                .filter(anterior -> deGrupo || anterior.escritoPor(mensaje.emisorId()))
                .map(anterior -> new MensajeDelContexto(anterior.texto(), anterior.tipo().name(),
                        anterior.escritoPor(mensaje.emisorId()), anterior.creadoEn()))
                .collect(java.util.stream.Collectors.toCollection(java.util.ArrayList::new));
        Collections.reverse(contexto);
        return contexto;
    }
}
