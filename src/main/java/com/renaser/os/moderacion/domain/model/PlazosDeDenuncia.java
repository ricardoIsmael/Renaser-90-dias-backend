package com.renaser.os.moderacion.domain.model;

import java.time.Duration;
import java.time.Instant;
import java.util.Collection;

/**
 * Los plazos para atender una denuncia (spec 061, FR-018): 24 horas, o 12 si el motivo es de plazo corto. Son instantes absolutos, no días de calendario
 * (principio V de la constitución): no dependen de la zona de nadie. Las duraciones llegan de la configuración, no están clavadas.
 */
public final class PlazosDeDenuncia {

    private final Duration normal;
    private final Duration corto;

    public PlazosDeDenuncia(Duration normal, Duration corto) {
        this.normal = normal;
        this.corto = corto;
    }

    /** Cuándo vence un caso que nace a las {@code creada} con ese motivo. */
    public Instant venceEn(Instant creada, MotivoDeDenuncia motivo) {
        return creada.plus(motivo.esDePlazoCorto() ? corto : normal);
    }

    /** La prioridad que se guarda: 0 sale primero, 1 es la normal. */
    public static int prioridadDe(Collection<MotivoDeDenuncia> motivos) {
        return motivos.stream().anyMatch(MotivoDeDenuncia::esDeAltaPrioridad) ? 0 : 1;
    }

    public static int prioridadDe(MotivoDeDenuncia motivo) {
        return motivo.esDeAltaPrioridad() ? 0 : 1;
    }
}
