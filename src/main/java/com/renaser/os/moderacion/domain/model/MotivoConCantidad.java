package com.renaser.os.moderacion.domain.model;

/** Cuántas personas dieron un motivo en un caso. Nunca dice quiénes. */
public record MotivoConCantidad(MotivoDeDenuncia motivo, int cantidad) {
}
