package com.renaser.os.users.api;

import com.renaser.os.shared.domain.UserId;

import java.util.List;

/**
 * Quiénes atienden las denuncias de Comunidad (spec 061): Administración y Alquimista activos, de cualquier formación y sin las cuentas de prueba. Vive en
 * `users` porque la tabla de personas es suya; `moderacion` solo recibe los ids para avisarles.
 */
public interface PersonalDeModeracionFinder {

    /** Los ADMIN y ALCHEMIST activos. Vacío si no hay ninguno. */
    List<UserId> administradoresActivos();

    /** Los IT_SUPPORT activos: solo atienden cuando no queda ningún administrador elegible (spec 061, FR-032). */
    List<UserId> soporteTiActivo();
}
