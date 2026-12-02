package com.renaser.os.community.application.services;

import com.renaser.os.community.api.ContenidoDelMuroFinder;
import com.renaser.os.community.api.OcultadorDelMuro;
import com.renaser.os.community.application.ports.in.publicacion.EliminarPublicacionUseCase;
import com.renaser.os.community.application.ports.in.publicacion.EliminarPublicacionUseCase.EliminarPublicacionCommand;
import com.renaser.os.community.application.ports.out.publicacion.LoadComentarioPort;
import com.renaser.os.community.application.ports.out.publicacion.LoadPublicacionPort;
import com.renaser.os.community.application.ports.out.publicacion.SaveComentarioPort;
import com.renaser.os.community.application.ports.out.publicacion.SavePublicacionPort;
import com.renaser.os.community.domain.model.publicacion.Comentario;
import com.renaser.os.community.domain.model.publicacion.ComentarioId;
import com.renaser.os.community.domain.model.publicacion.MediaPublicacion;
import com.renaser.os.community.domain.model.publicacion.Publicacion;
import com.renaser.os.community.domain.model.publicacion.PublicacionId;
import com.renaser.os.shared.domain.Clock;
import com.renaser.os.shared.domain.UserId;
import com.renaser.os.users.api.AlcanceDeFormacionFinder;
import com.renaser.os.users.api.CuentasCerradasFinder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Las dos caras de la spec 061 que el Muro le da a `moderacion`: leer lo denunciado con la misma puerta de visibilidad del Muro y ocultarlo (o borrarlo) cuando una
 * denuncia lo decide. No cambia ninguna regla del Muro: reutiliza {@code Publicacion.ocultar}, {@code Comentario.ocultar} y el borrado permanente que ya existen.
 */
@Service
class ModeracionDelMuroService implements ContenidoDelMuroFinder, OcultadorDelMuro {

    private final LoadPublicacionPort loadPublicacionPort;
    private final SavePublicacionPort savePublicacionPort;
    private final LoadComentarioPort loadComentarioPort;
    private final SaveComentarioPort saveComentarioPort;
    private final EliminarPublicacionUseCase eliminarPublicacionUseCase;
    private final AlcanceDeFormacionFinder formaciones;
    private final CuentasCerradasFinder cuentasCerradas;
    private final Clock clock;

    ModeracionDelMuroService(LoadPublicacionPort loadPublicacionPort, SavePublicacionPort savePublicacionPort,
                             LoadComentarioPort loadComentarioPort, SaveComentarioPort saveComentarioPort,
                             EliminarPublicacionUseCase eliminarPublicacionUseCase, AlcanceDeFormacionFinder formaciones,
                             CuentasCerradasFinder cuentasCerradas, Clock clock) {
        this.loadPublicacionPort = loadPublicacionPort;
        this.savePublicacionPort = savePublicacionPort;
        this.loadComentarioPort = loadComentarioPort;
        this.saveComentarioPort = saveComentarioPort;
        this.eliminarPublicacionUseCase = eliminarPublicacionUseCase;
        this.formaciones = formaciones;
        this.cuentasCerradas = cuentasCerradas;
        this.clock = clock;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<ContenidoDelMuro> publicacionVisiblePara(UUID publicacionId, UserId quienMira) {
        return visible(loadPublicacionPort.porId(PublicacionId.of(publicacionId)), quienMira)
                .map(publicacion -> new ContenidoDelMuro(publicacionId, publicacion.autorId(),
                        publicacion.formacion().codigo(), publicacion.texto(), primeraFoto(publicacion.media())));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<ContenidoDelMuro> comentarioVisiblePara(UUID comentarioId, UserId quienMira) {
        Optional<Comentario> comentario = loadComentarioPort.porId(ComentarioId.of(comentarioId)).filter(c -> !c.oculto());
        Optional<Publicacion> publicacion = comentario
                .flatMap(c -> visible(loadPublicacionPort.porId(c.publicacionId()), quienMira));
        if (publicacion.isEmpty() || sinCuenta(comentario.get().autorId())) {
            return Optional.empty();
        }
        Comentario visto = comentario.get();
        return Optional.of(new ContenidoDelMuro(comentarioId, visto.autorId(), publicacion.get().formacion().codigo(),
                visto.texto(), null));
    }

    @Override
    @Transactional
    public boolean ocultarPublicacion(UUID publicacionId) {
        Optional<Publicacion> publicacion = loadPublicacionPort.porId(PublicacionId.of(publicacionId)).filter(p -> !p.oculta());
        publicacion.ifPresent(p -> {
            p.ocultar(clock.now());
            savePublicacionPort.save(p);
        });
        return publicacion.isPresent();
    }

    @Override
    @Transactional
    public boolean ocultarComentario(UUID comentarioId) {
        Optional<Comentario> comentario = loadComentarioPort.porId(ComentarioId.of(comentarioId)).filter(c -> !c.oculto());
        comentario.ifPresent(c -> {
            c.ocultar(clock.now());
            saveComentarioPort.save(c);
        });
        return comentario.isPresent();
    }

    @Override
    @Transactional
    public boolean restaurarPublicacion(UUID publicacionId) {
        Optional<Publicacion> publicacion = loadPublicacionPort.porId(PublicacionId.of(publicacionId)).filter(Publicacion::oculta);
        publicacion.ifPresent(p -> {
            p.restaurar(clock.now());
            savePublicacionPort.save(p);
        });
        return publicacion.isPresent();
    }

    @Override
    @Transactional
    public boolean restaurarComentario(UUID comentarioId) {
        Optional<Comentario> comentario = loadComentarioPort.porId(ComentarioId.of(comentarioId)).filter(Comentario::oculto);
        comentario.ifPresent(c -> {
            c.restaurar(clock.now());
            saveComentarioPort.save(c);
        });
        return comentario.isPresent();
    }

    @Override
    public void eliminarPublicacionOculta(UUID publicacionId, UserId quienModera) {
        eliminarPublicacionUseCase.eliminarPermanente(new EliminarPublicacionCommand(quienModera, PublicacionId.of(publicacionId)));
    }

    /** La misma puerta del Muro: de la formación de quien mira, sin ocultar y con el autor sin cuenta cerrada. */
    private Optional<Publicacion> visible(Optional<Publicacion> publicacion, UserId quienMira) {
        return publicacion
                .filter(p -> !p.oculta())
                .filter(p -> formaciones.de(quienMira).incluye(p.formacion()))
                .filter(p -> !sinCuenta(p.autorId()));
    }

    private boolean sinCuenta(UserId autor) {
        return !cuentasCerradas.cerradasEntre(List.of(autor)).isEmpty();
    }

    private static String primeraFoto(List<MediaPublicacion> media) {
        return media.isEmpty() ? null : media.get(0).ruta();
    }
}
