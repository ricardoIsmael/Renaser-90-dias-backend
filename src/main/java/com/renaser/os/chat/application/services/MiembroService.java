package com.renaser.os.chat.application.services;

import com.renaser.os.chat.application.ports.in.miembro.ListarDirectorioMiembrosUseCase;
import com.renaser.os.chat.application.ports.in.miembro.ListarMiembrosGlobalUseCase;
import com.renaser.os.chat.application.ports.in.miembro.MiembroResumen;
import com.renaser.os.chat.application.ports.in.miembro.PaginaMiembros;
import com.renaser.os.chat.application.ports.out.conversacion.LoadConversacionPort;
import com.renaser.os.chat.application.ports.out.participante.EsParticipantePort;
import com.renaser.os.chat.application.ports.out.participante.ListarUsuariosDeConversacionPort;
import com.renaser.os.chat.domain.model.conversacion.Conversacion;
import com.renaser.os.shared.domain.Formacion;
import com.renaser.os.shared.domain.NotAuthorizedException;
import com.renaser.os.shared.application.ports.out.ModeracionDeParticipacionPort;
import com.renaser.os.shared.domain.UserId;
import com.renaser.os.users.api.AlcanceDeFormacionFinder;
import com.renaser.os.users.api.UserRole;
import com.renaser.os.users.api.UserStatus;
import com.renaser.os.users.api.UserSummary;
import com.renaser.os.users.api.UserSummaryFinder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.NoSuchElementException;
import java.util.Set;

/**
 * Directorio de usuarios (#27) y roster del grupo GLOBAL (#28). Ambos casos de uso se
 * apoyan en {@link ListarUsuariosDeConversacionPort} sobre la conversacion GLOBAL — todo
 * usuario activo es participante ahi por auto-join (V1__baseline_renaser.sql:1293-1295) —
 * y resuelven nombre/avatar/rol via {@code UserSummaryFinder} EN LOTE, nunca una consulta
 * por miembro.
 *
 * <p>La paginacion y el filtro por nombre se resuelven en memoria sobre la lista ya
 * resuelta: no hay forma de empujar el filtro a SQL sin cruzar el limite del modulo hacia
 * la tabla `usuarios` de `users` (CLAUDE.MD sec. 5.1 — solo `users.api` es visible desde
 * aca). Para el tamano de comunidad de este producto es aceptable; si la base de usuarios
 * activos crece a un punto donde esto pese, la solucion es una nueva capacidad de
 * busqueda en `users.api` (`users` es otro modulo, fuera de este encargo).
 */
@Service
public class MiembroService implements ListarDirectorioMiembrosUseCase, ListarMiembrosGlobalUseCase {

    private static final int LIMITE_POR_DEFECTO = 30;
    private static final int LIMITE_MAXIMO = 100;

    private static final Comparator<MiembroResumen> POR_NOMBRE = Comparator
            .comparing((MiembroResumen m) -> m.nombreCompleto() == null ? "" : m.nombreCompleto().toLowerCase(Locale.ROOT))
            .thenComparing(m -> m.id().value());

    private final LoadConversacionPort loadConversacionPort;
    private final ListarUsuariosDeConversacionPort listarUsuariosDeConversacionPort;
    private final EsParticipantePort esParticipantePort;
    private final UserSummaryFinder userSummaryFinder;
    private final AlcanceDeFormacionFinder formaciones;

    /** Spec 061 (FR-021): el directorio para escribir un 1 a 1 nuevo no muestra a quien quien mira bloqueó. */
    private final ModeracionDeParticipacionPort moderacion;

    /** Sin moderación de Comunidad: el comportamiento de antes de la spec 061. */
    public MiembroService(LoadConversacionPort loadConversacionPort,
                           ListarUsuariosDeConversacionPort listarUsuariosDeConversacionPort,
                           EsParticipantePort esParticipantePort, UserSummaryFinder userSummaryFinder,
                           AlcanceDeFormacionFinder formaciones) {
        this(loadConversacionPort, listarUsuariosDeConversacionPort, esParticipantePort, userSummaryFinder, formaciones,
                ModeracionDeParticipacionPort.SIN_MODERACION);
    }

    @Autowired
    public MiembroService(LoadConversacionPort loadConversacionPort,
                           ListarUsuariosDeConversacionPort listarUsuariosDeConversacionPort,
                           EsParticipantePort esParticipantePort, UserSummaryFinder userSummaryFinder,
                           AlcanceDeFormacionFinder formaciones, ModeracionDeParticipacionPort moderacion) {
        this.moderacion = moderacion;
        this.formaciones = formaciones;
        this.loadConversacionPort = loadConversacionPort;
        this.listarUsuariosDeConversacionPort = listarUsuariosDeConversacionPort;
        this.esParticipantePort = esParticipantePort;
        this.userSummaryFinder = userSummaryFinder;
    }

    @Override
    public PaginaMiembros listar(UserId actorId, String query, UserId cursor, int limite) {
        requireActivo(actorId);
        List<Conversacion> globales = requireGlobales(actorId, null);

        List<MiembroResumen> candidatos = destinatariosPosiblesDeUnDmNuevo(globales, actorId).stream()
                .filter(m -> coincideConLaBusqueda(m, query))
                .sorted(POR_NOMBRE)
                .toList();
        return paginar(candidatos, cursor, limite);
    }

    @Override
    public PaginaMiembros listar(UserId actorId, UserId cursor, int limite, Formacion formacion) {
        requireActivo(actorId);
        List<Conversacion> globales = requireGlobales(actorId, formacion);
        requireParticipante(globales, actorId);

        // Roster informativo ("quien es miembro"), no un directorio para escribir:
        // a proposito NO filtra por UserStatus (a diferencia de la sobrecarga de arriba).
        List<MiembroResumen> miembros = resolverParticipantesDe(globales, actorId).stream()
                .map(MiembroService::aResumen)
                .sorted(POR_NOMBRE)
                .toList();
        return paginar(miembros, cursor, limite);
    }

    /** Quienes pueden ser el otro lado de un DM que {@code actorId} abre hoy: miembros de
     * GLOBAL que siguen habilitados para recibirlo, ya proyectados a {@link MiembroResumen}.
     * Es la regla de "a quien se le puede escribir" y nada mas — la busqueda por nombre, el
     * orden y la paginacion son del caso de uso, no de esta regla. */
    private List<MiembroResumen> destinatariosPosiblesDeUnDmNuevo(List<Conversacion> globales, UserId actorId) {
        Set<UserId> bloqueadas = moderacion.bloqueadasPor(actorId);
        return resolverParticipantesDe(globales, actorId).stream()
                .filter(u -> !bloqueadas.contains(u.id()))      // spec 061: a quien bloqueaste no lo ves ni lo buscas
                .filter(u -> u.status() == UserStatus.ACTIVE)  // SUSPENDED no sirve como destino de un DM nuevo
                .filter(u -> !u.id().equals(actorId))           // nunca mandarse un DM a uno mismo
                .map(MiembroService::aResumen)
                .toList();
    }

    /** Todos los participantes de GLOBAL, resueltos en, como mucho, dos consultas EN
     * LOTE (participantes + `users.api`) — nunca una por miembro. Devuelve
     * {@code UserSummary} crudo (no {@link MiembroResumen}) para que cada caller decida
     * si filtra por {@code UserStatus} antes de proyectar. */
    /**
     * Las personas que {@code actorId} puede ver en el directorio (spec 022, FR-019): solo las de SU formación — para el personal con varias, la
     * activa —. Administración, Alquimista y Soporte TI se ven desde todas las formaciones (no pertenecen a una): se les puede escribir siempre.
     */
    private Collection<UserSummary> resolverParticipantesDe(List<Conversacion> globales, UserId actorId) {
        // Spec 024: la comunidad general es una por formación; el directorio junta las de las formaciones que la persona ve (la suya, o las tres).
        List<UserId> ids = globales.stream()
                .flatMap(global -> listarUsuariosDeConversacionPort.usuariosDe(global.id()).stream())
                .distinct()
                .toList();
        if (ids.isEmpty()) {
            return List.of();
        }
        var alcance = formaciones.de(actorId);
        Set<UserId> deMiFormacion = formaciones.dentroDelAlcance(ids, alcance);
        return userSummaryFinder.findByIds(ids).values().stream()
                .filter(u -> alcance.esTodas() || deMiFormacion.contains(u.id()) || veTodasLasFormaciones(u))
                .toList();
    }

    private static boolean veTodasLasFormaciones(UserSummary u) {
        return u.role() == UserRole.ADMIN || u.role() == UserRole.ALCHEMIST || u.role() == UserRole.IT_SUPPORT;
    }

    private static MiembroResumen aResumen(UserSummary u) {
        return new MiembroResumen(u.id(), u.fullName(), u.avatarUrl(), u.role());
    }

    private static boolean coincideConLaBusqueda(MiembroResumen m, String query) {
        if (query == null || query.isBlank()) {
            return true;
        }
        String nombre = m.nombreCompleto() == null ? "" : m.nombreCompleto().toLowerCase(Locale.ROOT);
        return nombre.contains(query.strip().toLowerCase(Locale.ROOT));
    }

    private PaginaMiembros paginar(List<MiembroResumen> ordenados, UserId cursor, int limite) {
        int limiteEfectivo = limite <= 0 ? LIMITE_POR_DEFECTO : Math.min(limite, LIMITE_MAXIMO);
        int desde = cursor == null ? 0 : indiceSiguienteA(ordenados, cursor);
        List<MiembroResumen> resto = ordenados.subList(Math.min(desde, ordenados.size()), ordenados.size());
        boolean hayMas = resto.size() > limiteEfectivo;
        List<MiembroResumen> pagina = hayMas ? resto.subList(0, limiteEfectivo) : resto;
        UserId siguienteCursor = hayMas ? pagina.get(pagina.size() - 1).id() : null;
        return new PaginaMiembros(pagina, siguienteCursor, hayMas);
    }

    /** Si el cursor de una pagina anterior ya no aparece (dato cambio entre llamadas,
     * o la busqueda cambio), se retoma desde el principio — nunca se rompe con un error
     * por un cursor "stale" (comentario del propio frontend: una busqueda nueva no
     * combina con el cursor de una anterior). */
    private static int indiceSiguienteA(List<MiembroResumen> ordenados, UserId cursor) {
        for (int i = 0; i < ordenados.size(); i++) {
            if (ordenados.get(i).id().equals(cursor)) {
                return i + 1;
            }
        }
        return 0;
    }

    private void requireParticipante(List<Conversacion> globales, UserId usuarioId) {
        if (globales.stream().noneMatch(global -> esParticipantePort.esParticipante(global.id(), usuarioId))) {
            throw new NotAuthorizedException("No eres participante de esta conversación");
        }
    }

    /** Las comunidades generales de las formaciones que {@code actorId} ve (o la que pidió, si es Administración). */
    private List<Conversacion> requireGlobales(UserId actorId, Formacion pedida) {
        List<Conversacion> globales = loadConversacionPort.globales(formaciones.de(actorId).acotadoA(pedida).formaciones());
        if (globales.isEmpty()) {
            throw new NoSuchElementException("La conversación GLOBAL todavía no existe");
        }
        return globales;
    }

    private void requireActivo(UserId usuarioId) {
        UserSummary usuario = userSummaryFinder.findById(usuarioId)
                .orElseThrow(() -> new NoSuchElementException("Usuario no encontrado: " + usuarioId));
        if (usuario.status() != UserStatus.ACTIVE) {
            throw new NotAuthorizedException("La cuenta esta suspendida");
        }
    }
}
