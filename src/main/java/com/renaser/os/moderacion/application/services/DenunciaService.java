package com.renaser.os.moderacion.application.services;

import com.renaser.os.chat.api.MensajesDeChatDenunciables;
import com.renaser.os.chat.api.MensajesDeChatDenunciables.MensajeDeChat;
import com.renaser.os.community.api.ContenidoDelMuroFinder;
import com.renaser.os.community.api.ContenidoDelMuroFinder.ContenidoDelMuro;
import com.renaser.os.community.api.OcultadorDelMuro;
import com.renaser.os.moderacion.api.ContenidoOcultadoPorModeracionEvent;
import com.renaser.os.moderacion.api.DenunciaPorAtenderEvent;
import com.renaser.os.moderacion.application.ports.in.DenunciarUseCase;
import com.renaser.os.moderacion.application.ports.out.DenunciasPort;
import com.renaser.os.moderacion.domain.model.ContextoDeMensaje;
import com.renaser.os.moderacion.application.ports.out.DenunciasPort.NuevaDenuncia;
import com.renaser.os.moderacion.application.ports.out.DenunciasPort.ResultadoDelRegistro;
import com.renaser.os.moderacion.domain.model.MotivoDeDenuncia;
import com.renaser.os.moderacion.domain.model.PlazosDeDenuncia;
import com.renaser.os.moderacion.domain.model.TipoDeObjetoDenunciado;
import com.renaser.os.shared.domain.Clock;
import com.renaser.os.shared.domain.Formacion;
import com.renaser.os.shared.domain.IdGenerator;
import com.renaser.os.shared.domain.NotAuthorizedException;
import com.renaser.os.shared.domain.RechazoConCodigoException;
import com.renaser.os.shared.domain.UserId;
import com.renaser.os.users.api.AlcanceDeFormacionFinder;
import com.renaser.os.users.api.UserRole;
import com.renaser.os.users.api.UserStatus;
import com.renaser.os.users.api.UserSummary;
import com.renaser.os.users.api.UserSummaryFinder;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.UUID;

/**
 * Recibe una denuncia (spec 061, FR-001 a FR-010): valida que se pueda ver lo denunciado (si no, 404 como si no existiera), guarda una copia, suma a quien
 * denuncia al caso del objeto y, al llegar a tres personas distintas con peso, oculta el contenido sin esperar a Administración.
 *
 * <p><b>Quien denuncia no se expone nunca:</b> ni la respuesta, ni los avisos, ni los registros dicen si había otras denuncias ni quién las hizo. Esta clase no
 * escribe ningún dato de quien denuncia en un log.
 */
@Service
class DenunciaService implements DenunciarUseCase {

    private static final int LARGO_DE_LA_COPIA = 1_000;
    private static final int LARGO_DEL_DETALLE = 500;
    private static final Duration UN_DIA = Duration.ofDays(1);

    private final DenunciasPort denuncias;
    private final ContenidoDelMuroFinder muro;
    private final MensajesDeChatDenunciables chat;
    private final OcultadorDelMuro ocultadorDelMuro;
    private final UserSummaryFinder usuarios;
    private final AlcanceDeFormacionFinder formaciones;
    private final DestinatariosDeModeracion destinatarios;
    private final ApplicationEventPublisher eventos;
    private final IdGenerator ids;
    private final Clock clock;
    private final ParametrosDeModeracion parametros;
    private final PlazosDeDenuncia plazos;

    DenunciaService(DenunciasPort denuncias, ContenidoDelMuroFinder muro, MensajesDeChatDenunciables chat,
                    OcultadorDelMuro ocultadorDelMuro, UserSummaryFinder usuarios,
                    AlcanceDeFormacionFinder formaciones, DestinatariosDeModeracion destinatarios, ApplicationEventPublisher eventos,
                    IdGenerator ids, Clock clock, ParametrosDeModeracion parametros) {
        this.denuncias = denuncias;
        this.muro = muro;
        this.chat = chat;
        this.ocultadorDelMuro = ocultadorDelMuro;
        this.usuarios = usuarios;
        this.formaciones = formaciones;
        this.destinatarios = destinatarios;
        this.eventos = eventos;
        this.ids = ids;
        this.clock = clock;
        this.parametros = parametros;
        this.plazos = new PlazosDeDenuncia(parametros.plazoNormal(), parametros.plazoCorto());
    }

    @Override
    @Transactional
    public ResultadoDeDenunciar denunciar(DenunciarCommand comando) {
        requireActivo(comando.actor());
        exigirDetalleValido(comando.detalle());
        Objetivo objetivo = objetivoDe(comando);
        if (denuncias.yaDenuncio(comando.actor(), comando.tipo(), comando.objetivoId())) {
            return new ResultadoDeDenunciar(true);
        }
        Instant ahora = clock.now();
        exigirTopeDiario(comando.actor(), ahora);
        ResultadoDelRegistro registro = denuncias.registrar(nuevaDenuncia(comando, objetivo, ahora));
        if (!registro.denunciaNueva()) {
            return new ResultadoDeDenunciar(true);
        }
        if (registro.casoNuevo()) {
            avisarCasoNuevo(registro.denunciaId(), objetivo);
        }
        ocultarSolaSiLlegoAlUmbral(registro.denunciaId(), comando, objetivo);
        return new ResultadoDeDenunciar(false);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean yaDenuncio(UserId persona, TipoDeObjetoDenunciado tipo, UUID objetivoId) {
        return denuncias.yaDenuncio(persona, tipo, objetivoId);
    }

    private NuevaDenuncia nuevaDenuncia(DenunciarCommand comando, Objetivo objetivo, Instant ahora) {
        MotivoDeDenuncia motivo = comando.motivo();
        return new NuevaDenuncia(ids.newId(), ids.newId(), comando.actor(), comando.tipo(), comando.objetivoId(), objetivo.conversacionId(),
                objetivo.autor(), objetivo.formacion(), recortada(objetivo.texto()), objetivo.mediaRuta(), objetivo.contexto(), motivo,
                detalleLimpio(comando.detalle()), pesoDe(comando.actor(), ahora), PlazosDeDenuncia.prioridadDe(motivo), ahora,
                plazos.venceEn(ahora, motivo));
    }

    /** FR-009: quien acumula muchas denuncias desestimadas sigue denunciando, pero ya no suma para ocultar sola (peso 0). */
    private int pesoDe(UserId denunciante, Instant ahora) {
        Instant desde = ahora.minus(Duration.ofDays(parametros.diasDeLasDesestimadas()));
        return denuncias.desestimadasDesde(denunciante, desde) >= parametros.desestimadasParaPerderPeso() ? 0 : 1;
    }

    private void exigirTopeDiario(UserId actor, Instant ahora) {
        if (denuncias.denunciasDesde(actor, ahora.minus(UN_DIA)) >= parametros.topeDeDenunciasPorDia()) {
            throw RechazoConCodigoException.demasiadosPedidos("TOPE_DE_DENUNCIAS",
                    "Hoy ya enviaste muchas denuncias. Si es urgente, escribe a " + parametros.correoDeContacto() + ".");
        }
    }

    private void avisarCasoNuevo(UUID denunciaId, Objetivo objetivo) {
        List<UUID> moderadores = destinatarios.de(denunciaId, objetivo.autor());
        if (!moderadores.isEmpty()) {
            eventos.publishEvent(new DenunciaPorAtenderEvent(denunciaId, objetivo.formacion(), moderadores));
        }
    }

    /** FR-010 (apagado por omisión): al llegar a las personas configuradas, con peso válido, se oculta sola una publicación, un comentario o un mensaje de grupo; nunca lo de personal ni «menor de edad». */
    private void ocultarSolaSiLlegoAlUmbral(UUID denunciaId, DenunciarCommand comando, Objetivo objetivo) {
        // 0 = apagado (decisión del dueño, 30/11): nada se oculta solo por cantidad de denuncias; más denunciantes solo suben el caso en la bandeja.
        if (parametros.personasParaOcultarSola() <= 0 || !objetivo.sePuedeOcultarSola()
                || denuncias.personasConPeso(denunciaId) < parametros.personasParaOcultarSola()
                || denuncias.motivosDe(denunciaId).stream().anyMatch(MotivoDeDenuncia::impideOcultarSola)
                || denuncias.porId(denunciaId).map(caso -> caso.ocultadaSola()).orElse(true)) {
            return;
        }
        if (ocultar(comando.tipo(), comando.objetivoId())) {
            denuncias.marcarOcultadaSola(denunciaId);
            eventos.publishEvent(new ContenidoOcultadoPorModeracionEvent(denunciaId, objetivo.autor().value(), comando.tipo().name()));
        }
    }

    private boolean ocultar(TipoDeObjetoDenunciado tipo, UUID objetivoId) {
        return switch (tipo) {
            case PUBLICACION -> ocultadorDelMuro.ocultarPublicacion(objetivoId);
            case COMENTARIO -> ocultadorDelMuro.ocultarComentario(objetivoId);
            case MENSAJE -> chat.ocultarMensaje(objetivoId);
            case PERSONA -> false;
        };
    }

    // ---- Lo denunciado: se resuelve con la misma puerta de visibilidad del Muro y del chat ----

    private Objetivo objetivoDe(DenunciarCommand comando) {
        Objetivo objetivo = switch (comando.tipo()) {
            case PUBLICACION -> deMuro(muro.publicacionVisiblePara(comando.objetivoId(), comando.actor()));
            case COMENTARIO -> deMuro(muro.comentarioVisiblePara(comando.objetivoId(), comando.actor()));
            case MENSAJE -> deChat(chat.mensajeVisiblePara(comando.objetivoId(), comando.actor()));
            case PERSONA -> dePersona(comando);
        };
        if (objetivo.autor().equals(comando.actor())) {
            throw RechazoConCodigoException.invalido("NO_PUEDES_DENUNCIARTE", "No puedes denunciar algo tuyo.");
        }
        return objetivo;
    }

    private Objetivo deMuro(java.util.Optional<ContenidoDelMuro> contenido) {
        ContenidoDelMuro visto = contenido.orElseThrow(() -> new NoSuchElementException("No existe lo que quieres denunciar."));
        return new Objetivo(visto.autorId(), visto.formacion(), visto.texto(), visto.mediaRuta(), null, List.of(), sePuedeOcultarSola(visto.autorId()));
    }

    private Objetivo deChat(java.util.Optional<MensajeDeChat> mensaje) {
        MensajeDeChat visto = mensaje.orElseThrow(() -> new NoSuchElementException("No existe lo que quieres denunciar."));
        List<ContextoDeMensaje> contexto = visto.anteriores().stream()
                .map(m -> new ContextoDeMensaje(recortada(m.texto()), m.tipo(), m.delDenunciado(), m.creadoEn())).toList();
        return new Objetivo(visto.emisorId(), visto.formacion(), visto.texto(), visto.mediaRuta(), visto.conversacionId(), contexto,
                visto.deGrupo() && sePuedeOcultarSola(visto.emisorId()));
    }

    /** A una persona solo se la puede denunciar si es de una formación que quien denuncia ve (si no, 404: no se enumeran cuentas ajenas). */
    private Objetivo dePersona(DenunciarCommand comando) {
        UserId persona = UserId.of(comando.objetivoId());
        usuarios.findById(persona).orElseThrow(() -> new NoSuchElementException("No existe lo que quieres denunciar."));
        formaciones.exigirQueLaVea(comando.actor(), persona);
        String formacion = formaciones.formacionDe(persona).orElse(Formacion.POR_DEFECTO).codigo();
        return new Objetivo(persona, formacion, null, null, null, List.of(), false);
    }

    /** Nunca se oculta sola lo del personal: Administración, Alquimista, Soporte TI, mentor, guía ni líder (FR-010). */
    private boolean sePuedeOcultarSola(UserId autor) {
        return usuarios.findById(autor).map(UserSummary::role).map(rol -> rol == UserRole.TRAINEE).orElse(false);
    }

    private void requireActivo(UserId actor) {
        UserSummary quien = usuarios.findById(actor).orElseThrow(() -> new NotAuthorizedException("Cuenta inexistente o suspendida"));
        if (quien.status() != UserStatus.ACTIVE) {
            throw new NotAuthorizedException("La cuenta está suspendida");
        }
    }

    private static void exigirDetalleValido(String detalle) {
        if (detalle != null && detalle.strip().length() > LARGO_DEL_DETALLE) {
            throw RechazoConCodigoException.invalido("DETALLE_MUY_LARGO", "El detalle no puede pasar de " + LARGO_DEL_DETALLE + " caracteres.");
        }
    }

    private static String detalleLimpio(String detalle) {
        return detalle == null || detalle.isBlank() ? null : detalle.strip();
    }

    private static String recortada(String texto) {
        if (texto == null) {
            return null;
        }
        return texto.length() <= LARGO_DE_LA_COPIA ? texto : texto.substring(0, LARGO_DE_LA_COPIA);
    }

    /** Lo que importa de lo denunciado, ya resuelto y copiado. */
    private record Objetivo(UserId autor, String formacion, String texto, String mediaRuta, UUID conversacionId,
                            List<ContextoDeMensaje> contexto, boolean sePuedeOcultarSola) {
    }
}
