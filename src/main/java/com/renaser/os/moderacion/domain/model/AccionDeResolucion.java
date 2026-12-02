package com.renaser.os.moderacion.domain.model;

/**
 * Cómo terminó una denuncia (spec 061, FR-014). Las cuatro primeras las elige quien atiende; las dos últimas las pone el sistema.
 */
public enum AccionDeResolucion {
    OCULTAR(true),
    ELIMINAR(true),
    SUSPENDER(true),
    DESESTIMAR(true),
    /** El contenido ya estaba oculto cuando se atendió (se ocultó solo, o lo ocultó su autor). */
    YA_OCULTO(false),
    /** La cuenta de la persona denunciada ya fue suspendida por otro camino. */
    CUENTA_SUSPENDIDA(false);

    private final boolean laEligeQuienAtiende;

    AccionDeResolucion(boolean laEligeQuienAtiende) {
        this.laEligeQuienAtiende = laEligeQuienAtiende;
    }

    public boolean laEligeQuienAtiende() {
        return laEligeQuienAtiende;
    }

    /** Si quien denunció recibe «tomamos medidas» (todo menos desestimar). */
    public boolean huboMedidas() {
        return this != DESESTIMAR;
    }

    /** La denuncia queda {@code DESESTIMADA} solo con la acción de desestimar; todo lo demás es {@code RESUELTA}. */
    public String estadoFinal() {
        return this == DESESTIMAR ? "DESESTIMADA" : "RESUELTA";
    }
}
