package com.renaser.os.moderacion.api;

import java.util.List;
import java.util.UUID;

/**
 * Se resolvió un caso: quien denunció recibe «Revisamos tu denuncia…» (spec 061, FR-019). {@code denunciantes} solo viaja de `moderacion` a `notifications`
 * para dirigir el aviso; el texto nunca nombra a nadie y ninguna respuesta de la API lo devuelve.
 */
public record DenunciaResueltaEvent(UUID denunciaId, boolean huboMedidas, List<UUID> denunciantes) {
}
