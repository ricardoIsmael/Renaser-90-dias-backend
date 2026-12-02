package com.renaser.os.moderacion.application.services;

import com.renaser.os.moderacion.application.ports.out.BloqueosPort;
import com.renaser.os.moderacion.application.ports.out.BloqueosPort.Bloqueo;
import com.renaser.os.moderacion.domain.model.TipoDeBloqueo;
import com.renaser.os.moderacion.application.ports.out.NormasAceptadasPort;
import com.renaser.os.shared.application.Interruptores;
import com.renaser.os.shared.application.ports.out.ModeracionDeParticipacionPort;
import com.renaser.os.shared.domain.RechazoConCodigoException;
import com.renaser.os.shared.domain.UserId;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * La implementación de {@link ModeracionDeParticipacionPort} (spec 061): lo que el Muro y el chat le preguntan a la moderación antes de mostrar o guardar algo.
 *
 * <p>Un bloqueo cuenta solo mientras no esté en pausa por una relación protegida (FR-026); un silencio cuenta siempre. Todo se calcula al leer, en una consulta
 * por lectura (no por fila). {@code muro.normas} apagado = no se exige nada: las apps instaladas no tienen cómo aceptar las normas.
 */
@Service
class ModeracionDeParticipacionService implements ModeracionDeParticipacionPort {

    static final String CLAVE_NORMAS_EXIGIDAS = "muro.normas";

    private final BloqueosPort bloqueos;
    private final com.renaser.os.moderacion.application.ports.out.DenunciasPort denuncias;
    private final NormasAceptadasPort normas;
    private final RelacionProtegida relacionProtegida;
    private final FiltroDeLenguaje filtroDeLenguaje;
    private final Interruptores interruptores;
    private final ParametrosDeModeracion parametros;

    ModeracionDeParticipacionService(BloqueosPort bloqueos, com.renaser.os.moderacion.application.ports.out.DenunciasPort denuncias, NormasAceptadasPort normas, RelacionProtegida relacionProtegida,
                                     FiltroDeLenguaje filtroDeLenguaje, Interruptores interruptores, ParametrosDeModeracion parametros) {
        this.bloqueos = bloqueos;
        this.denuncias = denuncias;
        this.normas = normas;
        this.relacionProtegida = relacionProtegida;
        this.filtroDeLenguaje = filtroDeLenguaje;
        this.interruptores = interruptores;
        this.parametros = parametros;
    }

    @Override
    @Transactional(readOnly = true)
    public Set<UserId> ocultasEnElMuro(UserId quienMira) {
        List<Bloqueo> suyos = bloqueos.deQuien(quienMira);
        if (suyos.isEmpty()) {
            return Set.of();
        }
        Set<UserId> ocultas = suyos.stream().filter(b -> b.tipo() == TipoDeBloqueo.SILENCIO).map(Bloqueo::aQuien).collect(Collectors.toCollection(HashSet::new));
        ocultas.addAll(bloqueosVigentes(quienMira, suyos));
        return ocultas;
    }

    @Override
    @Transactional(readOnly = true)
    public Set<java.util.UUID> denunciadosPor(UserId quien) {
        return denuncias.contenidoDenunciadoPor(quien);
    }

    @Override
    @Transactional(readOnly = true)
    public Set<UserId> bloqueadasPor(UserId quien) {
        List<Bloqueo> suyos = bloqueos.deQuien(quien);
        return suyos.isEmpty() ? Set.of() : bloqueosVigentes(quien, suyos);
    }

    @Override
    @Transactional(readOnly = true)
    public Set<UserId> queBloquearonA(UserId persona) {
        List<UserId> quienes = bloqueos.quienesBloquearonA(persona);
        if (quienes.isEmpty()) {
            return Set.of();
        }
        return quienes.stream().filter(quien -> !relacionProtegida.entre(quien, persona)).collect(Collectors.toSet());
    }

    @Override
    public void exigirTextoPermitido(String... textos) {
        filtroDeLenguaje.exigirPermitido(textos);
    }

    @Override
    @Transactional(readOnly = true)
    public void exigirNormasAceptadas(UserId persona) {
        if (interruptores.prendida(CLAVE_NORMAS_EXIGIDAS) && !normas.aceptada(persona, parametros.versionDeLasNormas())) {
            throw RechazoConCodigoException.conflicto("NORMAS_SIN_ACEPTAR",
                    "Para participar en la comunidad primero debes aceptar las normas.");
        }
    }

    /** Los bloqueos (no silencios) de {@code quien} que no están en pausa por una relación protegida. */
    private Set<UserId> bloqueosVigentes(UserId quien, List<Bloqueo> suyos) {
        Set<UserId> bloqueadas = suyos.stream().filter(b -> b.tipo() == TipoDeBloqueo.BLOQUEO).map(Bloqueo::aQuien).collect(Collectors.toSet());
        Set<UserId> enPausa = relacionProtegida.deQuienConQuienLoEs(quien, bloqueadas);
        return bloqueadas.stream().filter(persona -> !enPausa.contains(persona)).collect(Collectors.toSet());
    }
}
