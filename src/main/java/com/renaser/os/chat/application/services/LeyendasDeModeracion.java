package com.renaser.os.chat.application.services;

import com.renaser.os.chat.application.ports.in.mensaje.MensajeEnriquecido;
import com.renaser.os.chat.domain.model.mensaje.Mensaje;
import com.renaser.os.shared.domain.UserId;

import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Lo que ve quien NO debe ver un mensaje (spec 061, FR-012 y FR-021): el texto del mensaje de una persona que bloqueó, o del que la moderación retiró, se cambia
 * <b>en el servidor</b> por una leyenda, así también la web y las versiones viejas de la app lo obedecen. Los textos son los de la spec.
 */
final class LeyendasDeModeracion {

    static final String DE_PERSONA_BLOQUEADA = "Mensaje de una persona que bloqueaste";
    static final String DENUNCIADO_POR_QUIEN_MIRA = "Mensaje que denunciaste";
    static final String OCULTO_POR_MODERACION = "Mensaje oculto por moderación";

    private LeyendasDeModeracion() {
    }

    /** La página del listado, con la leyenda donde corresponde. Lo propio y lo del programa nunca se esconde. */
    static List<MensajeEnriquecido> deLaPagina(List<MensajeEnriquecido> pagina, UserId quienMira, Set<UserId> bloqueadas, Set<UUID> denunciados) {
        return pagina.stream().map(enriquecido -> deUno(enriquecido, quienMira, bloqueadas, denunciados)).toList();
    }

    /** El «último mensaje» de la bandeja: sin esto el texto de alguien bloqueado se vería en la lista de chats. */
    static Mensaje ultimoParaMostrar(Mensaje ultimo, UserId quienMira, Set<UserId> bloqueadas, Set<UUID> denunciados) {
        if (ultimo == null) {
            return null;
        }
        if (deBloqueada(ultimo, quienMira, bloqueadas)) {
            return ultimo.conLeyenda(DE_PERSONA_BLOQUEADA);
        }
        if (denunciados.contains(ultimo.id().value())) {
            return ultimo.conLeyenda(DENUNCIADO_POR_QUIEN_MIRA);
        }
        return ultimo.oculto() ? ultimo.conLeyenda(OCULTO_POR_MODERACION) : ultimo;
    }

    private static MensajeEnriquecido deUno(MensajeEnriquecido enriquecido, UserId quienMira, Set<UserId> bloqueadas, Set<UUID> denunciados) {
        if (deBloqueada(enriquecido.mensaje(), quienMira, bloqueadas)) {
            return enriquecido.deUnaPersonaBloqueada(DE_PERSONA_BLOQUEADA);
        }
        if (denunciados.contains(enriquecido.mensaje().id().value())) {
            return enriquecido.ocultoPorModeracion(DENUNCIADO_POR_QUIEN_MIRA);
        }
        return enriquecido.mensaje().oculto() ? enriquecido.ocultoPorModeracion(OCULTO_POR_MODERACION) : enriquecido;
    }

    private static boolean deBloqueada(Mensaje mensaje, UserId quienMira, Set<UserId> bloqueadas) {
        return !bloqueadas.isEmpty() && !mensaje.esDelPrograma() && !mensaje.escritoPor(quienMira)
                && bloqueadas.contains(mensaje.emisorId());
    }
}
