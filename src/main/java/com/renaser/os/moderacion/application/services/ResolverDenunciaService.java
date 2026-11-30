package com.renaser.os.moderacion.application.services;

import com.renaser.os.chat.api.MensajesDeChatDenunciables;
import com.renaser.os.community.api.OcultadorDelMuro;
import com.renaser.os.moderacion.api.ContenidoOcultadoPorModeracionEvent;
import com.renaser.os.moderacion.api.DenunciaResueltaEvent;
import com.renaser.os.moderacion.application.ports.in.ResolverDenunciaUseCase;
import com.renaser.os.moderacion.application.ports.out.DenunciasPort;
import com.renaser.os.moderacion.application.ports.out.DenunciasPort.CasoDeDenuncia;
import com.renaser.os.moderacion.domain.model.AccionDeResolucion;
import com.renaser.os.moderacion.domain.model.TipoDeObjetoDenunciado;
import com.renaser.os.shared.domain.Clock;
import com.renaser.os.shared.domain.RechazoConCodigoException;
import com.renaser.os.shared.domain.UserId;
import com.renaser.os.users.api.UserStatus;
import com.renaser.os.users.api.UserSummaryFinder;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.NoSuchElementException;
import java.util.UUID;

/**
 * Decide una denuncia (spec 061, FR-014 y FR-019): ejecuta lo que la acción pide sobre lo denunciado, cierra el caso con quién, cuándo y qué acción, y avisa a
 * quien denunció («tomamos medidas» o «no encontramos que incumpla») y, si se ocultó algo, a su autor. Si dos personas atienden a la vez, la segunda recibe 409 y
 * su cambio se deshace (el cierre es un {@code UPDATE ... WHERE estado = 'ABIERTA'}).
 */
@Service
class ResolverDenunciaService implements ResolverDenunciaUseCase {

    private final DenunciasPort denuncias;
    private final GuardiaDeDenuncias guardia;
    private final OcultadorDelMuro muro;
    private final MensajesDeChatDenunciables chat;
    private final UserSummaryFinder usuarios;
    private final ApplicationEventPublisher eventos;
    private final Clock clock;

    ResolverDenunciaService(DenunciasPort denuncias, GuardiaDeDenuncias guardia, OcultadorDelMuro muro, MensajesDeChatDenunciables chat,
                            UserSummaryFinder usuarios, ApplicationEventPublisher eventos, Clock clock) {
        this.denuncias = denuncias;
        this.guardia = guardia;
        this.muro = muro;
        this.chat = chat;
        this.usuarios = usuarios;
        this.eventos = eventos;
        this.clock = clock;
    }

    @Override
    @Transactional
    public AccionDeResolucion resolver(UserId actor, UUID denunciaId, AccionDeResolucion accion) {
        guardia.exigirQuienAtiende(actor);
        if (!accion.laEligeQuienAtiende()) {
            throw RechazoConCodigoException.invalido("ACCION_NO_VALIDA", "Esa acción no se puede elegir.");
        }
        CasoDeDenuncia caso = denuncias.porId(denunciaId).filter(c -> !guardia.esDelPropio(actor, c))
                .orElseThrow(() -> new NoSuchElementException("No existe esa denuncia."));
        if (!"ABIERTA".equals(caso.estado())) {
            throw yaResuelta();
        }
        AccionDeResolucion decidida = ejecutar(actor, caso, accion);
        if (!denuncias.resolver(denunciaId, decidida, actor, clock.now())) {
            throw yaResuelta();
        }
        eventos.publishEvent(new DenunciaResueltaEvent(denunciaId, decidida.huboMedidas(),
                denuncias.denunciantesDe(denunciaId).stream().map(UserId::value).toList()));
        return decidida;
    }

    private AccionDeResolucion ejecutar(UserId actor, CasoDeDenuncia caso, AccionDeResolucion accion) {
        return switch (accion) {
            case OCULTAR -> ocultar(caso);
            case ELIMINAR -> eliminar(actor, caso);
            case SUSPENDER -> suspender(caso);
            case DESESTIMAR -> desestimar(caso);
            case YA_OCULTO, CUENTA_SUSPENDIDA -> throw RechazoConCodigoException.invalido("ACCION_NO_VALIDA", "Esa acción no se puede elegir.");
        };
    }

    /** Si ya estaba oculto (se ocultó solo, o lo ocultó su autor) no hay nada que hacer: el caso queda como «ya estaba oculto». */
    private AccionDeResolucion ocultar(CasoDeDenuncia caso) {
        exigirContenido(caso);
        if (!ocultarContenido(caso)) {
            return AccionDeResolucion.YA_OCULTO;
        }
        avisarAlAutor(caso);
        return AccionDeResolucion.OCULTAR;
    }

    /** Solo una publicación (y ya oculta, como el borrado de «Publicaciones ocultas»): FR-013. */
    private AccionDeResolucion eliminar(UserId actor, CasoDeDenuncia caso) {
        if (caso.tipo() != TipoDeObjetoDenunciado.PUBLICACION) {
            throw RechazoConCodigoException.invalido("ACCION_NO_VALIDA", "Solo se pueden eliminar para siempre las publicaciones.");
        }
        ocultarContenido(caso);
        muro.eliminarPublicacionOculta(caso.objetivoId(), actor);
        if (!caso.ocultadaSola()) {
            avisarAlAutor(caso);
        }
        return AccionDeResolucion.ELIMINAR;
    }

    /**
     * La suspensión de la cuenta es la que ya existe en Personas: acá solo se deja el rastro de que la denuncia terminó en eso. Si la cuenta sigue activa,
     * 409: primero se suspende, después se cierra (si la suspensión se hizo antes, el caso ya se cerró solo como «cuenta suspendida»).
     */
    private AccionDeResolucion suspender(CasoDeDenuncia caso) {
        UserId autor = caso.autorDelObjetivo();
        boolean activa = autor != null && usuarios.findById(autor).map(u -> u.status() == UserStatus.ACTIVE).orElse(false);
        if (activa) {
            throw RechazoConCodigoException.conflicto("PERSONA_SIGUE_ACTIVA", "Primero suspende la cuenta desde Personas y luego cierra la denuncia.");
        }
        return AccionDeResolucion.SUSPENDER;
    }

    /** Si el contenido se había ocultado solo, desestimar lo devuelve a la vista: las tres denuncias no eran razón suficiente. */
    private AccionDeResolucion desestimar(CasoDeDenuncia caso) {
        if (caso.ocultadaSola()) {
            restaurarContenido(caso);
        }
        return AccionDeResolucion.DESESTIMAR;
    }

    private boolean ocultarContenido(CasoDeDenuncia caso) {
        return switch (caso.tipo()) {
            case PUBLICACION -> muro.ocultarPublicacion(caso.objetivoId());
            case COMENTARIO -> muro.ocultarComentario(caso.objetivoId());
            case MENSAJE -> chat.ocultarMensaje(caso.objetivoId());
            case PERSONA -> false;
        };
    }

    private void restaurarContenido(CasoDeDenuncia caso) {
        switch (caso.tipo()) {
            case PUBLICACION -> muro.restaurarPublicacion(caso.objetivoId());
            case COMENTARIO -> muro.restaurarComentario(caso.objetivoId());
            case MENSAJE -> chat.restaurarMensaje(caso.objetivoId());
            case PERSONA -> { }
        }
    }

    private static void exigirContenido(CasoDeDenuncia caso) {
        if (!caso.tipo().esContenido()) {
            throw RechazoConCodigoException.invalido("ACCION_NO_VALIDA", "A una persona no se le oculta nada: suspende su cuenta o desestima la denuncia.");
        }
    }

    private void avisarAlAutor(CasoDeDenuncia caso) {
        if (caso.autorDelObjetivo() != null) {
            eventos.publishEvent(new ContenidoOcultadoPorModeracionEvent(caso.id(), caso.autorDelObjetivo().value(), caso.tipo().name()));
        }
    }

    private static RechazoConCodigoException yaResuelta() {
        return RechazoConCodigoException.conflicto("DENUNCIA_YA_RESUELTA", "Esta denuncia ya la resolvió otra persona.");
    }
}
