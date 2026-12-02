package com.renaser.os.moderacion.domain.model;

import java.time.Instant;

/** Un mensaje anterior al denunciado, copiado con el caso: sin id ni nombre de quien lo escribió, solo si fue la persona denunciada (spec 061, FR-006 y SC-002). */
public record ContextoDeMensaje(String texto, String tipo, boolean delDenunciado, Instant creadoEn) {
}
