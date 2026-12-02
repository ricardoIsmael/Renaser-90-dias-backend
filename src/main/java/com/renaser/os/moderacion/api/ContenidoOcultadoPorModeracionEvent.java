package com.renaser.os.moderacion.api;

import java.util.UUID;

/**
 * La moderación ocultó contenido de {@code autorId} (a mano o por tres denuncias): su autor recibe «Un moderador ocultó tu publicación porque no cumple las
 * normas de la comunidad», sin decir quién denunció (spec 061, FR-019). {@code tipo} es {@code PUBLICACION}, {@code COMENTARIO} o {@code MENSAJE}.
 */
public record ContenidoOcultadoPorModeracionEvent(UUID denunciaId, UUID autorId, String tipo) {
}
