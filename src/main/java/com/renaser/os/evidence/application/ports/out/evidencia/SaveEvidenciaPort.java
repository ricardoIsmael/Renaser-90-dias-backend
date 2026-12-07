package com.renaser.os.evidence.application.ports.out.evidencia;

import com.renaser.os.evidence.domain.model.evidencia.Evidencia;

public interface SaveEvidenciaPort {

    Evidencia save(Evidencia evidencia);

    /**
     * Foco 10 (E-711): guarda una evidencia que se acaba de REGISTRAR, con un id recien emitido. Es un solo INSERT (sin el SELECT del
     * {@code merge} de {@link #save}); si ya hubiera una fila con ese id, falla en vez de pisarla. Revisar, anular o cualquier cambio de
     * una evidencia que ya existe sigue usando {@link #save}. El cuerpo por defecto es {@link #save} (los dobles de prueba).
     */
    default Evidencia guardarNueva(Evidencia evidencia) {
        return save(evidencia);
    }
}
