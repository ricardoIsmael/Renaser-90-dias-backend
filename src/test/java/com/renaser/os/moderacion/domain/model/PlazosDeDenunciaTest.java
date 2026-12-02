package com.renaser.os.moderacion.domain.model;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class PlazosDeDenunciaTest {

    private final PlazosDeDenuncia plazos = new PlazosDeDenuncia(Duration.ofHours(24), Duration.ofHours(12));
    // 01:25 UTC es todavía el día anterior en Lima: el plazo es un instante, no un día de calendario.
    private final Instant creada = Instant.parse("2026-11-30T01:25:00Z");

    // spec 061 FR-018
    @Test
    @DisplayName("24 horas normales y 12 si es menor de edad o seguridad, contadas en instantes")
    void plazos() {
        assertThat(plazos.venceEn(creada, MotivoDeDenuncia.ACOSO)).isEqualTo(Instant.parse("2026-12-01T01:25:00Z"));
        assertThat(plazos.venceEn(creada, MotivoDeDenuncia.MENOR_DE_EDAD)).isEqualTo(Instant.parse("2026-11-30T13:25:00Z"));
        assertThat(plazos.venceEn(creada, MotivoDeDenuncia.SEGURIDAD)).isEqualTo(Instant.parse("2026-11-30T13:25:00Z"));
        assertThat(plazos.venceEn(creada, MotivoDeDenuncia.SEXUAL)).isEqualTo(Instant.parse("2026-12-01T01:25:00Z"));
    }

    // spec 061 FR-015
    @Test
    @DisplayName("menor de edad, seguridad y contenido sexual salen primero en la bandeja")
    void prioridad() {
        assertThat(PlazosDeDenuncia.prioridadDe(MotivoDeDenuncia.SEXUAL)).isZero();
        assertThat(PlazosDeDenuncia.prioridadDe(MotivoDeDenuncia.SPAM)).isEqualTo(1);
        assertThat(PlazosDeDenuncia.prioridadDe(List.of(MotivoDeDenuncia.SPAM, MotivoDeDenuncia.MENOR_DE_EDAD))).isZero();
    }
}
