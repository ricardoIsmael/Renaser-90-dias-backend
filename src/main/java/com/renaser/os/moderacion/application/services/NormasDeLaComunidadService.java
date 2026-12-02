package com.renaser.os.moderacion.application.services;

import com.renaser.os.moderacion.application.ports.in.NormasDeLaComunidadUseCase;
import com.renaser.os.moderacion.application.ports.out.NormasAceptadasPort;
import com.renaser.os.moderacion.application.ports.out.RecursosDeModeracionPort;
import com.renaser.os.shared.application.Interruptores;
import com.renaser.os.shared.domain.Clock;
import com.renaser.os.shared.domain.RechazoConCodigoException;
import com.renaser.os.shared.domain.UserId;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Las normas vigentes y su aceptación (spec 061, FR-030 y FR-031). El texto, la versión y el correo salen de la configuración y de recursos: cambian sin migración. */
@Service
class NormasDeLaComunidadService implements NormasDeLaComunidadUseCase {

    private final NormasAceptadasPort aceptadas;
    private final RecursosDeModeracionPort recursos;
    private final Interruptores interruptores;
    private final ParametrosDeModeracion parametros;
    private final Clock clock;

    NormasDeLaComunidadService(NormasAceptadasPort aceptadas, RecursosDeModeracionPort recursos, Interruptores interruptores,
                               ParametrosDeModeracion parametros, Clock clock) {
        this.aceptadas = aceptadas;
        this.recursos = recursos;
        this.interruptores = interruptores;
        this.parametros = parametros;
        this.clock = clock;
    }

    @Override
    @Transactional(readOnly = true)
    public NormasVigentes vigentes(UserId persona) {
        int version = parametros.versionDeLasNormas();
        return new NormasVigentes(version, recursos.textoDeLasNormas(), parametros.correoDeContacto(),
                (int) parametros.plazoNormal().toHours(), !parametros.normasAprobadas(),
                interruptores.prendida(ModeracionDeParticipacionService.CLAVE_NORMAS_EXIGIDAS), aceptadas.aceptada(persona, version));
    }

    @Override
    @Transactional
    public void aceptar(UserId persona, int version) {
        if (version != parametros.versionDeLasNormas()) {
            throw RechazoConCodigoException.conflicto("VERSION_DE_NORMAS_VIEJA", "Las normas cambiaron. Léelas de nuevo y acéptalas.");
        }
        aceptadas.aceptar(persona, version, clock.now());
    }
}
