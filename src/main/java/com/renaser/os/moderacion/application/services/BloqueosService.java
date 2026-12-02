package com.renaser.os.moderacion.application.services;

import com.renaser.os.moderacion.application.ports.in.AdministrarBloqueosUseCase;
import com.renaser.os.moderacion.application.ports.out.BloqueosPort;
import com.renaser.os.moderacion.application.ports.out.BloqueosPort.Bloqueo;
import com.renaser.os.moderacion.domain.model.TipoDeBloqueo;
import com.renaser.os.shared.domain.Clock;
import com.renaser.os.shared.domain.NotAuthorizedException;
import com.renaser.os.shared.domain.RechazoConCodigoException;
import com.renaser.os.shared.domain.UserId;
import com.renaser.os.users.api.AlcanceDeFormacionFinder;
import com.renaser.os.users.api.UserStatus;
import com.renaser.os.users.api.UserSummary;
import com.renaser.os.users.api.UserSummaryFinder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Bloquear, silenciar y deshacerlo (spec 061, FR-021 a FR-027). Solo guarda la relación; que quien bloquea ya no vea lo de la otra persona lo resuelven el Muro
 * y el chat al leer (con {@link ModeracionDeParticipacionService}), así vale también para la web y las apps viejas. La otra persona no se entera de nada.
 */
@Service
class BloqueosService implements AdministrarBloqueosUseCase {

    private static final String ESTADO_ACTIVO = "ACTIVO";
    private static final String ESTADO_EN_PAUSA = "EN_PAUSA";
    private static final String ESTADO_SILENCIADA = "SILENCIADA";

    private final BloqueosPort bloqueos;
    private final RelacionProtegida relacionProtegida;
    private final UserSummaryFinder usuarios;
    private final AlcanceDeFormacionFinder formaciones;
    private final Clock clock;

    BloqueosService(BloqueosPort bloqueos, RelacionProtegida relacionProtegida, UserSummaryFinder usuarios, AlcanceDeFormacionFinder formaciones,
                    Clock clock) {
        this.bloqueos = bloqueos;
        this.relacionProtegida = relacionProtegida;
        this.usuarios = usuarios;
        this.formaciones = formaciones;
        this.clock = clock;
    }

    @Override
    @Transactional
    public void bloquear(UserId actor, UserId aQuien, TipoDeBloqueo tipo) {
        requireActivo(actor);
        if (actor.equals(aQuien)) {
            throw RechazoConCodigoException.invalido("NO_PUEDES_BLOQUEARTE", "No puedes bloquearte a ti misma.");
        }
        // 404 igual que «no existe»: no se enumeran cuentas de otra formación (IDOR).
        usuarios.findById(aQuien).orElseThrow(() -> new NoSuchElementException("No existe esa persona."));
        formaciones.exigirQueLaVea(actor, aQuien);
        if (tipo == TipoDeBloqueo.BLOQUEO && relacionProtegida.entre(actor, aQuien)) {
            throw RechazoConCodigoException.conflicto("RELACION_PROTEGIDA",
                    "Esta persona te acompaña en el programa, por eso no se puede bloquear del todo. Puedes silenciar sus publicaciones o denunciarla.");
        }
        bloqueos.guardar(actor, aQuien, tipo, clock.now());
    }

    @Override
    @Transactional
    public void deshacer(UserId actor, UserId aQuien, TipoDeBloqueo tipo) {
        requireActivo(actor);
        bloqueos.quitar(actor, aQuien, tipo);
    }

    @Override
    @Transactional(readOnly = true)
    public List<PersonaBloqueada> listar(UserId actor) {
        requireActivo(actor);
        List<Bloqueo> suyos = bloqueos.deQuien(actor);
        if (suyos.isEmpty()) {
            return List.of();
        }
        Set<UserId> ids = suyos.stream().map(Bloqueo::aQuien).collect(Collectors.toSet());
        Map<UserId, UserSummary> perfiles = usuarios.findByIds(ids);
        Set<UserId> enPausa = relacionProtegida.deQuienConQuienLoEs(actor, ids);
        return suyos.stream().filter(b -> perfiles.containsKey(b.aQuien()))
                .map(b -> new PersonaBloqueada(b.aQuien(), perfiles.get(b.aQuien()).fullName(), perfiles.get(b.aQuien()).avatarUrl(),
                        estadoDe(b, enPausa), b.creadoEn()))
                .toList();
    }

    private static String estadoDe(Bloqueo bloqueo, Set<UserId> enPausa) {
        if (bloqueo.tipo() == TipoDeBloqueo.SILENCIO) {
            return ESTADO_SILENCIADA;
        }
        return enPausa.contains(bloqueo.aQuien()) ? ESTADO_EN_PAUSA : ESTADO_ACTIVO;
    }

    private void requireActivo(UserId actor) {
        UserSummary quien = usuarios.findById(actor).orElseThrow(() -> new NotAuthorizedException("Cuenta inexistente o suspendida"));
        if (quien.status() != UserStatus.ACTIVE) {
            throw new NotAuthorizedException("La cuenta está suspendida");
        }
    }
}
