package com.renaser.os.moderacion.application.services;

import com.renaser.os.moderacion.application.ports.out.DenunciasPort;
import com.renaser.os.shared.domain.UserId;
import com.renaser.os.users.api.PersonalDeModeracionFinder;
import org.springframework.stereotype.Component;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * A quién se le avisa de un caso (spec 061, FR-017, FR-018 y FR-032): Administración y Alquimista, menos la persona denunciada y menos quienes denunciaron el
 * caso (nadie atiende lo suyo ni lo que denunció). Si no queda ninguno, Soporte TI, con la misma exclusión. Mentor, guía y líder no son destinatarios nunca.
 */
@Component
class DestinatariosDeModeracion {

    private final PersonalDeModeracionFinder personal;
    private final DenunciasPort denuncias;

    DestinatariosDeModeracion(PersonalDeModeracionFinder personal, DenunciasPort denuncias) {
        this.personal = personal;
        this.denuncias = denuncias;
    }

    List<UUID> de(UUID denunciaId, UserId autorDelObjetivo) {
        Set<UserId> excluidos = new HashSet<>(denuncias.denunciantesDe(denunciaId));
        if (autorDelObjetivo != null) {
            excluidos.add(autorDelObjetivo);
        }
        List<UUID> elegibles = sin(personal.administradoresActivos(), excluidos);
        return elegibles.isEmpty() ? sin(personal.soporteTiActivo(), excluidos) : elegibles;
    }

    private static List<UUID> sin(List<UserId> personas, Set<UserId> excluidos) {
        return personas.stream().filter(persona -> !excluidos.contains(persona)).map(UserId::value).toList();
    }
}
