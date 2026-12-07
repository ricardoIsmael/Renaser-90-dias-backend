package com.renaser.os.chat.application.ports.out.mensaje;

import com.renaser.os.chat.domain.model.mensaje.Mensaje;

public interface SaveMensajePort {

    Mensaje save(Mensaje mensaje);

    /**
     * Foco 10 (E-711): guarda un mensaje que se acaba de ESCRIBIR, con un id recien emitido. Es un solo INSERT (sin el SELECT del
     * {@code merge} de {@link #save}); si ya hubiera una fila con ese id, falla en vez de pisarla. Para ocultar, restaurar o cualquier
     * cambio de un mensaje que ya existe se sigue usando {@link #save}. El cuerpo por defecto es {@link #save} (los dobles de prueba).
     */
    default Mensaje guardarNuevo(Mensaje mensaje) {
        return save(mensaje);
    }
}
