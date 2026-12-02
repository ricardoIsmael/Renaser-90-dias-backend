package com.renaser.os.moderacion.application.services;

import com.renaser.os.moderacion.application.ports.out.DenunciasPort;
import com.renaser.os.moderacion.application.ports.out.DenunciasPort.CasoDeDenuncia;
import com.renaser.os.shared.domain.NotAuthorizedException;
import com.renaser.os.shared.domain.UserId;
import com.renaser.os.users.api.UserRole;
import com.renaser.os.users.api.UserStatus;
import com.renaser.os.users.api.UserSummary;
import com.renaser.os.users.api.UserSummaryFinder;
import org.springframework.stereotype.Component;

/**
 * Quién puede atender las denuncias (spec 061, FR-032 y FR-036): Administración y Alquimista, y Soporte TI. El permiso {@code HANDLE_REPORTS} lo pide el
 * controller, pero para MENTOR y TRAINEE_GUIDE la matriz de permisos todavía corre en modo sombra (no deniega): por eso el rol se vuelve a exigir acá, como en
 * {@code PublicacionMuroService.requireModerador}. El mentor, la guía y el líder nunca ven la bandeja ni su contador.
 */
@Component
class GuardiaDeDenuncias {

    private final UserSummaryFinder usuarios;
    private final DenunciasPort denuncias;

    GuardiaDeDenuncias(UserSummaryFinder usuarios, DenunciasPort denuncias) {
        this.usuarios = usuarios;
        this.denuncias = denuncias;
    }

    /** El caso es contra quien mira, o lo denunció quien mira: no es suyo para atender y no debe saber que existe (FR-017). */
    boolean esDelPropio(UserId actor, CasoDeDenuncia caso) {
        return actor.equals(caso.autorDelObjetivo()) || denuncias.denunciantesDe(caso.id()).contains(actor);
    }

    /** @throws NotAuthorizedException (403) si no es Administración, Alquimista o Soporte TI, o si su cuenta no está activa */
    void exigirQuienAtiende(UserId actor) {
        UserSummary quien = usuarios.findById(actor).orElseThrow(() -> new NotAuthorizedException("Cuenta inexistente o suspendida"));
        if (quien.status() != UserStatus.ACTIVE) {
            throw new NotAuthorizedException("La cuenta está suspendida");
        }
        boolean atiende = quien.role() == UserRole.ADMIN || quien.role() == UserRole.ALCHEMIST || quien.role() == UserRole.IT_SUPPORT;
        if (!atiende) {
            throw new NotAuthorizedException("Solo Administración y Alquimista atienden las denuncias");
        }
    }
}
