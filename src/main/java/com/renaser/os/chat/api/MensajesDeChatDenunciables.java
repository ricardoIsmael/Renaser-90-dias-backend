package com.renaser.os.chat.api;

import com.renaser.os.shared.domain.UserId;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Lo que `moderacion` le pide al chat para recibir la denuncia de un mensaje (spec 061, FR-001, FR-003 y FR-006) y para retirarlo (FR-012). Un mensaje solo se
 * puede denunciar si quien denuncia puede ver su conversación, con la <b>misma regla</b> que el chat (formación, pertenencia al grupo, rol de staff): si no, es
 * como si no existiera.
 */
public interface MensajesDeChatDenunciables {

    /**
     * El mensaje y sus 5 anteriores, si {@code quienMira} puede ver la conversación. Vacío si el mensaje no existe, es del programa, ya está oculto o no
     * se puede ver la conversación.
     */
    Optional<MensajeDeChat> mensajeVisiblePara(UUID mensajeId, UserId quienMira);

    /** Pone {@code oculto = true} (el mismo campo que ya existía y nadie usaba). {@code false} si ya estaba oculto o no existe. */
    boolean ocultarMensaje(UUID mensajeId);

    /** Quita {@code oculto} (al desestimar una denuncia que lo había ocultado solo). {@code false} si no estaba oculto o no existe. */
    boolean restaurarMensaje(UUID mensajeId);

    /**
     * @param deGrupo   un chat de grupo o de la comunidad: ahí una denuncia con peso puede ocultarlo sola (FR-010); en un 1 a 1 o en soporte, solo decide Administración
     * @param formacion el código de la formación de la conversación
     * @param anteriores los hasta 5 mensajes anteriores de la misma conversación, del más viejo al más nuevo
     */
    record MensajeDeChat(UUID id, UUID conversacionId, UserId emisorId, String formacion, boolean deGrupo, String texto,
                         String mediaRuta, List<MensajeDelContexto> anteriores) {
    }

    /**
     * Un mensaje anterior, <b>sin el nombre ni el id de quien lo escribió</b>: solo si lo escribió la persona denunciada. Así el contexto no delata quién
     * denunció (SC-002: el denunciante pudo escribir uno de esos 5).
     */
    record MensajeDelContexto(String texto, String tipo, boolean delDenunciado, Instant creadoEn) {
    }
}
