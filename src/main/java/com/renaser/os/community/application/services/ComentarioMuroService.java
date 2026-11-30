package com.renaser.os.community.application.services;

import com.renaser.os.community.application.ports.in.publicacion.ConsultarComentariosUseCase;
import com.renaser.os.community.application.ports.in.publicacion.EditarComentarioUseCase;
import com.renaser.os.community.application.ports.in.publicacion.EscribirComentarioUseCase;
import com.renaser.os.community.application.ports.in.publicacion.OcultarComentarioUseCase;
import com.renaser.os.community.application.ports.out.publicacion.LoadComentarioPort;
import com.renaser.os.community.application.ports.out.publicacion.LoadPublicacionPort;
import com.renaser.os.community.application.ports.out.publicacion.SaveComentarioPort;
import com.renaser.os.community.application.ports.out.usuario.ConsultarPerfilUsuarioPort;
import com.renaser.os.community.application.ports.out.usuario.ConsultarPerfilUsuarioPort.PerfilUsuario;
import com.renaser.os.community.domain.model.publicacion.Comentario;
import com.renaser.os.community.domain.model.publicacion.ComentarioId;
import com.renaser.os.community.domain.model.publicacion.Publicacion;
import com.renaser.os.community.domain.model.publicacion.PublicacionId;
import com.renaser.os.shared.application.ports.out.ModeracionDeParticipacionPort;
import com.renaser.os.shared.domain.Clock;
import com.renaser.os.shared.domain.IdGenerator;
import com.renaser.os.shared.domain.NotAuthorizedException;
import com.renaser.os.shared.domain.UserId;
import com.renaser.os.users.api.AlcanceDeFormacionFinder;
import com.renaser.os.users.api.CuentasCerradasFinder;
import com.renaser.os.users.api.UserRole;
import com.renaser.os.users.api.UserStatus;
import com.renaser.os.users.api.UserSummaryFinder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.stream.Collectors;

@Service
public class ComentarioMuroService implements EscribirComentarioUseCase, EditarComentarioUseCase,
        OcultarComentarioUseCase, ConsultarComentariosUseCase {

    private static final int TAMANO_PAGINA = 30;

    private final LoadPublicacionPort loadPublicacionPort;
    private final LoadComentarioPort loadComentarioPort;
    private final SaveComentarioPort saveComentarioPort;
    private final ConsultarPerfilUsuarioPort consultarPerfilUsuarioPort;
    private final UserSummaryFinder userSummaryFinder;
    private final Clock clock;
    private final IdGenerator idGenerator;
    /** D-243: los comentarios de cuentas cerradas esperando su borrado no se muestran ni cuentan. */
    private final SinCuentasCerradas sinCerradas;
    /** Spec 024: el comentario es de la formación de su publicación; quien no la ve no la lee, ni comenta, ni reacciona. */
    private final AlcanceDeFormacionFinder formaciones;
    /** Spec 061: bloqueos y silencios, normas aceptadas y filtro de lenguaje. */
    private final ModeracionDeParticipacionPort moderacion;

    /** Sin moderación de Comunidad: el comportamiento de antes de la spec 061 (así siguen compilando las pruebas que arman el servicio a mano). */
    public ComentarioMuroService(LoadPublicacionPort loadPublicacionPort, LoadComentarioPort loadComentarioPort,
                                  SaveComentarioPort saveComentarioPort,
                                  ConsultarPerfilUsuarioPort consultarPerfilUsuarioPort,
                                  UserSummaryFinder userSummaryFinder, Clock clock, IdGenerator idGenerator,
                                  CuentasCerradasFinder cuentasCerradas, AlcanceDeFormacionFinder formaciones) {
        this(loadPublicacionPort, loadComentarioPort, saveComentarioPort, consultarPerfilUsuarioPort, userSummaryFinder,
                clock, idGenerator, cuentasCerradas, formaciones, ModeracionDeParticipacionPort.SIN_MODERACION);
    }

    @Autowired
    public ComentarioMuroService(LoadPublicacionPort loadPublicacionPort, LoadComentarioPort loadComentarioPort,
                                  SaveComentarioPort saveComentarioPort,
                                  ConsultarPerfilUsuarioPort consultarPerfilUsuarioPort,
                                  UserSummaryFinder userSummaryFinder, Clock clock, IdGenerator idGenerator,
                                  CuentasCerradasFinder cuentasCerradas, AlcanceDeFormacionFinder formaciones,
                                  ModeracionDeParticipacionPort moderacion) {
        this.moderacion = moderacion;
        this.formaciones = formaciones;
        this.sinCerradas = new SinCuentasCerradas(cuentasCerradas);
        this.loadPublicacionPort = loadPublicacionPort;
        this.loadComentarioPort = loadComentarioPort;
        this.saveComentarioPort = saveComentarioPort;
        this.consultarPerfilUsuarioPort = consultarPerfilUsuarioPort;
        this.userSummaryFinder = userSummaryFinder;
        this.clock = clock;
        this.idGenerator = idGenerator;
    }

    @Override
    @Transactional
    public EscribirComentarioUseCase.Resultado escribir(EscribirComentarioCommand command) {
        requireVisible(command.publicacionId(), command.autorId());
        requireActorHabilitado(command.autorId());
        // Spec 061 (FR-030, FR-033): las normas aceptadas (si el interruptor está prendido) y el filtro de lenguaje.
        moderacion.exigirNormasAceptadas(command.autorId());
        moderacion.exigirTextoPermitido(command.texto());
        // La identidad entra por el puerto IdGenerator, no la sortea el agregado (CLAUDE.MD sec. 5.4.7).
        Comentario comentario = Comentario.escribir(ComentarioId.of(idGenerator.newId()), command.publicacionId(),
                command.autorId(), command.texto(), clock.now());
        Comentario guardado = saveComentarioPort.save(comentario);
        int cantidad = totalVisible(command.publicacionId(), moderacion.ocultasEnElMuro(command.autorId()));
        return new EscribirComentarioUseCase.Resultado(aVista(guardado), cantidad);
    }

    @Override
    @Transactional
    public ComentarioVista editar(EditarComentarioCommand command) {
        Comentario comentario = requireComentarioVisible(command.comentarioId(), command.actorId());
        requireActorHabilitado(command.actorId());
        if (!comentario.autorId().equals(command.actorId())) {
            throw new NotAuthorizedException("No autorizado");
        }
        moderacion.exigirTextoPermitido(command.texto());
        comentario.editar(command.texto(), clock.now());
        return aVista(saveComentarioPort.save(comentario));
    }

    @Override
    @Transactional
    public OcultarComentarioUseCase.Resultado ocultar(OcultarComentarioCommand command) {
        Comentario comentario = requireComentarioVisible(command.comentarioId(), command.actorId());
        requireActorHabilitado(command.actorId());
        boolean puedeModerar = esModerador(command.actorId());
        if (!comentario.autorId().equals(command.actorId()) && !puedeModerar) {
            throw new NotAuthorizedException("No autorizado");
        }
        comentario.ocultar(clock.now());
        saveComentarioPort.save(comentario);
        return new OcultarComentarioUseCase.Resultado(totalVisible(comentario.publicacionId(), moderacion.ocultasEnElMuro(command.actorId())));
    }

    @Override
    public PaginaComentarios pagina(UserId actorId, PublicacionId publicacionId, Instant cursor) {
        requireVisible(publicacionId, actorId);
        List<Comentario> filas = loadComentarioPort.pagina(publicacionId, cursor, TAMANO_PAGINA);
        boolean hayMas = filas.size() > TAMANO_PAGINA;
        List<Comentario> cruda = hayMas ? filas.subList(0, TAMANO_PAGINA) : filas;
        int total = totalVisible(publicacionId, moderacion.ocultasEnElMuro(actorId));
        // El cursor sale de la página CRUDA (D-243): la siguiente arranca donde terminó esta aunque su
        // último comentario sea de una cuenta cerrada y no se muestre. Ver `PublicacionMuroService.feed`.
        Instant siguiente = hayMas ? cruda.get(cruda.size() - 1).creadoEn() : null;
        // Spec 061 (FR-021): sin los comentarios de quienes quien mira bloqueó o silenció; el cursor ya salió de la página cruda.
        Set<UserId> ocultas = moderacion.ocultasEnElMuro(actorId);
        Set<java.util.UUID> denunciados = moderacion.denunciadosPor(actorId);
        List<Comentario> pagina = sinCerradas.de(cruda, Comentario::autorId).stream()
                .filter(comentario -> !ocultas.contains(comentario.autorId()) && !denunciados.contains(comentario.id().value())).toList();
        // Los autores de toda la pagina en UNA consulta (V-6, D-180). Antes era una por comentario:
        // 30 comentarios, 30 consultas a `usuarios`.
        Map<UserId, PerfilUsuario> autores = consultarPerfilUsuarioPort.porIds(
                pagina.stream().map(Comentario::autorId).collect(Collectors.toSet()));
        boolean veNombreReal = new QuienVeElNombreReal(userSummaryFinder).ve(actorId);
        return new PaginaComentarios(pagina.stream().map(c -> aVista(c, autores.get(c.autorId()), veNombreReal)).toList(),
                siguiente, total);
    }

    /** Comentarios visibles sin los de cuentas cerradas (D-243) ni los de quienes quien mira bloqueó o silenció (spec 061): el número y la lista dicen lo mismo. */
    private int totalVisible(PublicacionId publicacionId, Set<UserId> ocultasParaQuienMira) {
        Map<UserId, Integer> porAutor = loadComentarioPort.contarPorAutor(publicacionId);
        Set<UserId> cerradas = sinCerradas.cerradasEntre(List.copyOf(porAutor.keySet()), autor -> autor);
        return porAutor.entrySet().stream()
                .filter(e -> !cerradas.contains(e.getKey()) && !ocultasParaQuienMira.contains(e.getKey()))
                .mapToInt(Map.Entry::getValue)
                .sum();
    }

    private ComentarioVista aVista(Comentario comentario) {
        return aVista(comentario, consultarPerfilUsuarioPort.porId(comentario.autorId()).orElse(null), false);
    }

    /** Spec 046 (D3): en el Muro se le nombra por su sobrenombre; el nombre real, solo para el equipo y si tiene sobrenombre. */
    private static ComentarioVista aVista(Comentario comentario, PerfilUsuario autor, boolean veNombreReal) {
        return new ComentarioVista(comentario, autor != null ? autor.nombreEnElMuro() : null,
                autor != null ? autor.avatarUrl() : null,
                veNombreReal && autor != null && autor.sobrenombre() != null ? autor.nombreCompleto() : null);
    }

    private Publicacion requireVisible(PublicacionId publicacionId, UserId actorId) {
        Publicacion publicacion = loadPublicacionPort.porId(publicacionId)
                .filter(p -> formaciones.de(actorId).incluye(p.formacion()))
                .orElseThrow(() -> new NoSuchElementException("Publicacion no encontrada: " + publicacionId));
        if (publicacion.oculta()) {
            throw new NoSuchElementException("Publicacion no encontrada: " + publicacionId);
        }
        return publicacion;
    }

    /** El comentario cuenta como inexistente si está oculto o si su publicación es de una formación que {@code actorId} no ve (spec 024). */
    private Comentario requireComentarioVisible(ComentarioId id, UserId actorId) {
        Comentario comentario = loadComentarioPort.porId(id)
                .orElseThrow(() -> new NoSuchElementException("Comentario no encontrado: " + id));
        if (comentario.oculto() || !deSuFormacion(comentario, actorId)) {
            throw new NoSuchElementException("Comentario no encontrado: " + id);
        }
        return comentario;
    }

    private boolean deSuFormacion(Comentario comentario, UserId actorId) {
        return loadPublicacionPort.porId(comentario.publicacionId())
                .map(p -> formaciones.de(actorId).incluye(p.formacion()))
                .orElse(false);
    }

    /** Predicado puro — un actor que no existe (X-Actor-Id manipulado, sin JWT real
     * todavia) NO es moderador; no es un error 404. Lanzar aca dejaba distinguir, por el
     * mensaje del 404, "comentario ausente" de "actor ausente" — las dos unicas formas de
     * llegar a esta linea sin haber fallado antes — filtrando si el comentario existia.
     * Fail-closed a "no autorizado" (403) en vez de "no encontrado" (404), ver
     * docs/MODULO_COMMUNITY.md sec. 5 (hallazgo de seguridad). */
    private boolean esModerador(UserId actorId) {
        return userSummaryFinder.findById(actorId)
                .map(actor -> actor.status() == UserStatus.ACTIVE
                        && (actor.role() == UserRole.ADMIN || actor.role() == UserRole.ALCHEMIST))
                .orElse(false);
    }

    /** Fail-closed, mismo criterio que {@code esModerador}: actor inexistente o suspendido
     * -> false, nunca una excepcion de tipo distinto — se llama siempre DESPUES de
     * confirmar visibilidad, para que cualquier fallo de actor caiga a 403 y no a un 404
     * con mensaje distinto que delataria que el recurso SI existe (auditoria E2E
     * adversarial: escribir/editar/ocultar un comentario no chequeaban el estado del actor
     * en absoluto). */
    private boolean actorActivo(UserId actorId) {
        return userSummaryFinder.findById(actorId)
                .map(actor -> actor.status() == UserStatus.ACTIVE)
                .orElse(false);
    }

    private void requireActorHabilitado(UserId actorId) {
        if (!actorActivo(actorId)) {
            throw new NotAuthorizedException("Cuenta inexistente o suspendida");
        }
    }
}
