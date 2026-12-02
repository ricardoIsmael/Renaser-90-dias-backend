package com.renaser.os.community.application.ports.in.celula;

import com.renaser.os.community.domain.model.celula.Celula;
import com.renaser.os.community.domain.model.cohorte.Cohorte;
import com.renaser.os.community.application.ports.in.celula.ConsultarCelulasUseCase.PerfilBasico;
import com.renaser.os.shared.domain.UserId;

import java.util.List;
import java.util.Optional;

/**
 * CM-01: la celula del aprendiz que pregunta. Solo TRAINEE (app/api/v1/me/cell/route.ts:26)
 * — a diferencia del ranking, este endpoint viejo nunca tuvo rama para MENTOR.
 *
 * <p>Sin celula NO es un error (misma app/api/v1/me/cell/route.ts:32-34): {@link Optional#empty()}
 * y el controller responde 200 {@code {assigned:false}} (corregido 2026-09-02: antes era 404,
 * indistinguible de un error real para el cliente — ver
 * docs/historial/informes/comunidad-mentor-y-tribu.md), no una excepcion.
 */
public interface ConsultarMiCelulaUseCase {

    Optional<MiCelula> miCelula(UserId traineeId);

    List<PerfilBasico> misCompaneros(UserId traineeId);

    /**
     * @param rutaFotoMentor la ruta de la tarjeta con nombre del mentor en el chat del grupo (D-206);
     *                       {@code null} si no hay mentor, si el grupo no tiene chat, si el modo del chat
     *                       es «su foto si la subió» y la subió, o en {@code /me/cell}, que no la calcula
     *                       (endpoint viejo, D-142)
     */
    record MiCelula(Celula celula, Cohorte cohorte, PerfilBasico mentor, int cantidadMiembros,
                     int totalCelulasEnCohorte, String rutaFotoMentor) {
    }
}
