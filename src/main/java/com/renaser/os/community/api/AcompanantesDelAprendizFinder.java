package com.renaser.os.community.api;

import com.renaser.os.shared.domain.UserId;

import java.time.Instant;
import java.util.Set;

/**
 * Quiénes acompañan HOY a un aprendiz: la pregunta inversa de {@link AprendicesDelAcompananteFinder}, para avisarle al mentor o a la guía
 * que le toca (p. ej. un ticket de mentoría recién abierto) sin mirar {@code participantes_programa.mentor_id}, que puede estar vacío o ser
 * de un mentor que ya rotó (#169, misma causa que #167).
 *
 * <p>Interfaz aparte de {@link AprendicesDelAcompananteFinder} para que cada una diga una sola cosa, y con el mismo criterio de «acompaña»:
 * una asignación vigente de mentor o de guía, en un grupo que está corriendo en ese instante y de la formación que esa persona tiene
 * activa. Si {@code x} está en {@code acompanantesDe(a)}, entonces {@code a} está en {@code aprendicesQueAcompana(x)}. El soporte
 * (administración cubriendo el grupo) no cuenta: no es quien atiende al aprendiz.
 */
public interface AcompanantesDelAprendizFinder {

    /**
     * Los mentores y las guías con asignación vigente en los grupos de los que el aprendiz es parte HOY. Vacío si no tiene grupo, si su
     * grupo no está corriendo o si nadie lo acompaña todavía (el caso normal de quien recién entró y espera su grupo).
     */
    Set<UserId> acompanantesDe(UserId aprendiz, Instant instante);
}
