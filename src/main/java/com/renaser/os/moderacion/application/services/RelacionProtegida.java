package com.renaser.os.moderacion.application.services;

import com.renaser.os.community.api.AprendicesDelAcompananteFinder;
import com.renaser.os.shared.domain.Clock;
import com.renaser.os.shared.domain.Formacion;
import com.renaser.os.shared.domain.UserId;
import com.renaser.os.users.api.AlcanceDeFormacionFinder;
import com.renaser.os.users.api.UserRole;
import com.renaser.os.users.api.UserSummary;
import com.renaser.os.users.api.UserSummaryFinder;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Si dos personas tienen una relación protegida en el programa (spec 061, FR-024): quien acompaña a la otra, el líder de su formación, o Administración,
 * Alquimista y Soporte TI. Entre ellas no se puede bloquear del todo (sí silenciar y denunciar); un bloqueo que ya existía y se vuelve protegido queda
 * <b>en pausa</b> mientras dure la relación (FR-026): nada se guarda, se calcula al leer, así no hay que tocar nada cuando cambia el mentor.
 *
 * <p>Es simétrica a propósito: al mentor tampoco se le permite bloquear a sus aprendices (el chat y los avisos del programa no se pueden cortar desde ningún
 * lado). Usa solo los contratos públicos de `community` y de `users`: quién acompaña a quién, los roles y las formaciones.
 */
@Component
class RelacionProtegida {

    private final UserSummaryFinder usuarios;
    private final AprendicesDelAcompananteFinder aprendicesDelAcompanante;
    private final AlcanceDeFormacionFinder formaciones;
    private final Clock clock;

    RelacionProtegida(UserSummaryFinder usuarios, AprendicesDelAcompananteFinder aprendicesDelAcompanante,
                      AlcanceDeFormacionFinder formaciones, Clock clock) {
        this.usuarios = usuarios;
        this.aprendicesDelAcompanante = aprendicesDelAcompanante;
        this.formaciones = formaciones;
        this.clock = clock;
    }

    /** De {@code candidatas}, las que tienen una relación protegida con {@code quien}. Una consulta de perfiles para todas. */
    Set<UserId> deQuienConQuienLoEs(UserId quien, Set<UserId> candidatas) {
        if (candidatas.isEmpty()) {
            return Set.of();
        }
        Map<UserId, UserSummary> perfiles = usuarios.findByIds(conQuien(quien, candidatas));
        UserSummary yo = perfiles.get(quien);
        if (yo == null) {
            return Collections.emptySet();
        }
        Instant ahora = clock.now();
        return candidatas.stream().filter(otra -> perfiles.containsKey(otra) && entre(yo, perfiles.get(otra), ahora)).collect(java.util.stream.Collectors.toSet());
    }

    boolean entre(UserId a, UserId b) {
        return !deQuienConQuienLoEs(a, Set.of(b)).isEmpty();
    }

    private boolean entre(UserSummary yo, UserSummary otra, Instant ahora) {
        return esDelPersonalDeAdministracion(otra.role()) || le(yo, otra, ahora) || le(otra, yo, ahora) || sonDelEquipoDelLider(yo, otra);
    }

    private static boolean esDelPersonalDeAdministracion(UserRole rol) {
        return rol == UserRole.ADMIN || rol == UserRole.ALCHEMIST || rol == UserRole.IT_SUPPORT;
    }

    /** {@code acompanante} acompaña HOY a {@code aprendiz} en un grupo: mentor o guía vigente. */
    private boolean le(UserSummary acompanante, UserSummary aprendiz, Instant ahora) {
        return acompanante.role().actuaComoMentor()
                && aprendicesDelAcompanante.aprendicesQueAcompana(acompanante.id(), ahora).contains(aprendiz.id());
    }

    /** El líder de mentores y quien está en su equipo (mentores, guías y aprendices de su formación). Dos líderes entre sí no son una relación protegida. */
    private boolean sonDelEquipoDelLider(UserSummary uno, UserSummary otro) {
        boolean unoLidera = uno.role() == UserRole.MENTOR_LEAD;
        boolean otroLidera = otro.role() == UserRole.MENTOR_LEAD;
        return unoLidera != otroLidera && compartenFormacion(uno.id(), otro.id());
    }

    private boolean compartenFormacion(UserId a, UserId b) {
        Set<Formacion> deA = formaciones.formacionesDe(a);
        return formaciones.formacionesDe(b).stream().anyMatch(deA::contains);
    }

    private static List<UserId> conQuien(UserId quien, Set<UserId> candidatas) {
        return java.util.stream.Stream.concat(java.util.stream.Stream.of(quien), candidatas.stream()).distinct().toList();
    }
}
