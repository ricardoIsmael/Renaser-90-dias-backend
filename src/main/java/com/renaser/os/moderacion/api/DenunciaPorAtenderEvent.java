package com.renaser.os.moderacion.api;

import java.util.List;
import java.util.UUID;

/**
 * Se abrió un caso de denuncia nuevo (spec 061, FR-018): hay que avisar a quienes lo pueden atender. {@code moderadores} ya excluye a la persona denunciada y a
 * quienes denunciaron el caso (FR-017); si no queda ninguno elegible, trae a Soporte TI. El evento nunca lleva quién denunció.
 */
public record DenunciaPorAtenderEvent(UUID denunciaId, String formacion, List<UUID> moderadores) {
}
