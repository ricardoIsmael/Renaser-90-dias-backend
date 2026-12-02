package com.renaser.os.users.application.services;

import com.renaser.os.shared.domain.UserId;
import com.renaser.os.users.api.PersonalDeModeracionFinder;
import com.renaser.os.users.api.UserRole;
import com.renaser.os.users.api.UserStatus;
import com.renaser.os.users.application.ports.out.user.LoadUserPort;
import com.renaser.os.users.domain.model.user.User;
import org.springframework.stereotype.Service;

import java.util.Collection;
import java.util.List;
import java.util.Set;

@Service
class PersonalDeModeracionFinderService implements PersonalDeModeracionFinder {

    /** Más que de sobra: Administración y Alquimista son un puñado de personas. */
    private static final int TOPE = 200;

    private final LoadUserPort loadUserPort;

    PersonalDeModeracionFinderService(LoadUserPort loadUserPort) {
        this.loadUserPort = loadUserPort;
    }

    @Override
    public List<UserId> administradoresActivos() {
        return activosCon(List.of(UserRole.ADMIN, UserRole.ALCHEMIST));
    }

    @Override
    public List<UserId> soporteTiActivo() {
        return activosCon(List.of(UserRole.IT_SUPPORT));
    }

    private List<UserId> activosCon(Collection<UserRole> roles) {
        List<UserId> ids = loadUserPort.byRoles(roles, UserStatus.ACTIVE, 0, TOPE).stream().map(User::id).toList();
        Set<UserId> deMentira = loadUserPort.cuentasDePruebaEntre(ids);
        return ids.stream().filter(id -> !deMentira.contains(id)).toList();
    }
}
