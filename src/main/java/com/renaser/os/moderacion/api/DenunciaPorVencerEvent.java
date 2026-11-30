package com.renaser.os.moderacion.api;

import java.util.List;
import java.util.UUID;

/**
 * Un caso sigue sin atender: a la mitad de su plazo ({@code vencida = false}) o al vencerlo ({@code vencida = true}). Cada aviso sale una sola vez por caso
 * (spec 061, FR-018 y SC-005). Los destinatarios son los de {@link DenunciaPorAtenderEvent}.
 */
public record DenunciaPorVencerEvent(UUID denunciaId, boolean vencida, List<UUID> moderadores) {
}
