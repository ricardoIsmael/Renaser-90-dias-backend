package com.renaser.os.chat.application.services;

import com.renaser.os.chat.application.ports.in.bienvenida.ConsultarImagenDeLaFormacionUseCase;
import com.renaser.os.chat.application.ports.in.conversacion.CrearConversacionCelulaUseCase;
import com.renaser.os.chat.application.ports.in.conversacion.CrearConversacionDirectaUseCase;
import com.renaser.os.chat.application.ports.in.conversacion.ListarConversacionesUseCase;
import com.renaser.os.chat.application.ports.in.conversacion.MarcarLeidoUseCase;
import com.renaser.os.chat.application.ports.in.conversacion.RenombrarConversacionGlobalUseCase;
import com.renaser.os.chat.application.ports.in.conversacion.UnirseAConversacionGlobalUseCase;
import com.renaser.os.chat.application.ports.in.lectura.AnunciarLecturaUseCase;
import com.renaser.os.chat.application.ports.out.conversacion.LoadConversacionPort;
import com.renaser.os.chat.application.ports.out.conversacion.SaveConversacionPort;
import com.renaser.os.chat.application.ports.out.mensaje.LoadMensajePort;
import com.renaser.os.chat.application.ports.out.participante.AgregarParticipantePort;
import com.renaser.os.chat.application.ports.out.participante.ContarNoLeidosPort;
import com.renaser.os.chat.application.ports.out.participante.EsParticipantePort;
import com.renaser.os.chat.application.ports.out.participante.ListarUsuariosDeConversacionPort;
import com.renaser.os.chat.application.ports.out.participante.MarcarLeidoPort;
import com.renaser.os.chat.domain.model.conversacion.Conversacion;
import com.renaser.os.chat.domain.model.conversacion.TipoConversacion;
import com.renaser.os.chat.domain.model.conversacion.ConversacionId;
import com.renaser.os.chat.domain.model.conversacion.NombreDelChat;
import com.renaser.os.chat.domain.model.conversacion.Participante;
import com.renaser.os.chat.domain.model.mensaje.Mensaje;
import com.renaser.os.community.api.FotoPropiaDelGrupoFinder;
import com.renaser.os.shared.domain.AlcanceDeFormacion;
import com.renaser.os.shared.application.ports.out.ModeracionDeParticipacionPort;
import com.renaser.os.shared.domain.Clock;
import com.renaser.os.shared.domain.Formacion;
import com.renaser.os.shared.domain.ObjetoDeOtraFormacionException;
import com.renaser.os.shared.domain.TipoDeComunidad;
import com.renaser.os.shared.domain.IdGenerator;
import com.renaser.os.shared.domain.NotAuthorizedException;
import com.renaser.os.shared.domain.UserId;
import com.renaser.os.users.api.AlcanceDeFormacionFinder;
import com.renaser.os.users.api.CuentasCerradasFinder;
import com.renaser.os.users.api.FormacionesFinder;
import com.renaser.os.users.api.UserStatus;
import com.renaser.os.users.api.UserSummary;
import com.renaser.os.users.api.UserSummaryFinder;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.UUID;

@Service
public class ConversacionService implements CrearConversacionDirectaUseCase, ListarConversacionesUseCase,
        MarcarLeidoUseCase, UnirseAConversacionGlobalUseCase, CrearConversacionCelulaUseCase,
        RenombrarConversacionGlobalUseCase {

    private final LoadConversacionPort loadConversacionPort;
    private final SaveConversacionPort saveConversacionPort;
    private final AgregarParticipantePort agregarParticipantePort;
    private final EsParticipantePort esParticipantePort;
    private final AccesoAChatsDeGrupo accesoAChatsDeGrupo;
    private final MarcarLeidoPort marcarLeidoPort;
    private final AnunciarLecturaUseCase anunciarLectura;
    private final ContarNoLeidosPort contarNoLeidosPort;
    private final LoadMensajePort loadMensajePort;
    private final ListarUsuariosDeConversacionPort listarUsuariosPort;
    private final UserSummaryFinder userSummaryFinder;
    /** D-212: cuándo cambió la foto propia de cada grupo, para la ruta de su foto en la lista. */
    private final FotoPropiaDelGrupoFinder fotosDeGrupos;
    /** D-221: el nombre que se muestra de cada chat, derivado al leer. */
    private final NombresDeLosChatsService nombresDeLosChats;
    private final Clock clock;
    private final IdGenerator idGenerator;
    /**
     * Transaccion PROPIA (REQUIRES_NEW) para {@link #crearDirectaConAmbosParticipantes} — C-10
     * (docs/historial/informes/auditoria-seguridad-concurrencia-2026-09-01.html). Mismo criterio que
     * {@code EspirituService}/{@code RegistroService}: crea una fila nueva (nunca toca una ya
     * bloqueada por la transaccion en curso), asi que aislarla no arriesga un auto-interbloqueo.
     */
    private final TransactionTemplate transaccionPropia;
    /** D-243: un chat directo con una cuenta cerrada esperando su borrado no se lista. */
    private final CuentasCerradasFinder cuentasCerradas;
    /** Spec 024: la formación de cada persona, el catálogo (nombres) y la regla única de quién ve cada conversación. */
    private final AlcanceDeFormacionFinder formaciones;
    private final FormacionesFinder catalogo;
    private final VisibilidadPorFormacion visibilidad;
    /** Spec 035: la imagen de cada formación, para la comunidad general y los grupos sin foto propia. */
    private final ConsultarImagenDeLaFormacionUseCase imagenesDeFormacion;
    /** Spec 061: los chats 1 a 1 con alguien bloqueado no se listan, y su último mensaje no se lee en la bandeja. */
    private final ModeracionDeParticipacionPort moderacion;

    /** Sin moderación de Comunidad: el comportamiento de antes de la spec 061 (así siguen compilando las pruebas que arman el servicio a mano). */
    public ConversacionService(LoadConversacionPort loadConversacionPort, SaveConversacionPort saveConversacionPort,
                                AgregarParticipantePort agregarParticipantePort,
                                EsParticipantePort esParticipantePort,
                                AccesoAChatsDeGrupo accesoAChatsDeGrupo, MarcarLeidoPort marcarLeidoPort,
                                AnunciarLecturaUseCase anunciarLectura,
                                ContarNoLeidosPort contarNoLeidosPort, LoadMensajePort loadMensajePort,
                                ListarUsuariosDeConversacionPort listarUsuariosPort,
                                UserSummaryFinder userSummaryFinder, FotoPropiaDelGrupoFinder fotosDeGrupos,
                                NombresDeLosChatsService nombresDeLosChats, Clock clock, IdGenerator idGenerator, PlatformTransactionManager transactionManager,
                                CuentasCerradasFinder cuentasCerradas, AlcanceDeFormacionFinder formaciones,
                                FormacionesFinder catalogo, VisibilidadPorFormacion visibilidad,
                                ConsultarImagenDeLaFormacionUseCase imagenesDeFormacion) {
        this(loadConversacionPort, saveConversacionPort, agregarParticipantePort, esParticipantePort, accesoAChatsDeGrupo,
                marcarLeidoPort, anunciarLectura, contarNoLeidosPort, loadMensajePort, listarUsuariosPort, userSummaryFinder,
                fotosDeGrupos, nombresDeLosChats, clock, idGenerator, transactionManager, cuentasCerradas, formaciones,
                catalogo, visibilidad, imagenesDeFormacion, ModeracionDeParticipacionPort.SIN_MODERACION);
    }

    @Autowired
    public ConversacionService(LoadConversacionPort loadConversacionPort, SaveConversacionPort saveConversacionPort,
                                AgregarParticipantePort agregarParticipantePort,
                                EsParticipantePort esParticipantePort,
                                AccesoAChatsDeGrupo accesoAChatsDeGrupo, MarcarLeidoPort marcarLeidoPort,
                                AnunciarLecturaUseCase anunciarLectura,
                                ContarNoLeidosPort contarNoLeidosPort, LoadMensajePort loadMensajePort,
                                ListarUsuariosDeConversacionPort listarUsuariosPort,
                                UserSummaryFinder userSummaryFinder, FotoPropiaDelGrupoFinder fotosDeGrupos,
                                NombresDeLosChatsService nombresDeLosChats, Clock clock, IdGenerator idGenerator, PlatformTransactionManager transactionManager,
                                CuentasCerradasFinder cuentasCerradas, AlcanceDeFormacionFinder formaciones,
                                FormacionesFinder catalogo, VisibilidadPorFormacion visibilidad,
                                ConsultarImagenDeLaFormacionUseCase imagenesDeFormacion,
                                ModeracionDeParticipacionPort moderacion) {
        this.moderacion = moderacion;
        this.imagenesDeFormacion = imagenesDeFormacion;
        this.formaciones = formaciones;
        this.catalogo = catalogo;
        this.visibilidad = visibilidad;
        this.cuentasCerradas = cuentasCerradas;
        this.loadConversacionPort = loadConversacionPort;
        this.saveConversacionPort = saveConversacionPort;
        this.agregarParticipantePort = agregarParticipantePort;
        this.esParticipantePort = esParticipantePort;
        this.accesoAChatsDeGrupo = accesoAChatsDeGrupo;
        this.marcarLeidoPort = marcarLeidoPort;
        this.anunciarLectura = anunciarLectura;
        this.contarNoLeidosPort = contarNoLeidosPort;
        this.loadMensajePort = loadMensajePort;
        this.listarUsuariosPort = listarUsuariosPort;
        this.userSummaryFinder = userSummaryFinder;
        this.fotosDeGrupos = fotosDeGrupos;
        this.nombresDeLosChats = nombresDeLosChats;
        this.clock = clock;
        this.idGenerator = idGenerator;
        this.transaccionPropia = new TransactionTemplate(transactionManager);
        this.transaccionPropia.setPropagationBehavior(Propagation.REQUIRES_NEW.value());
    }

    @Override
    @Transactional
    public Conversacion obtenerOCrear(CrearConversacionDirectaCommand command) {
        requireActivo(command.actorId());
        if (command.actorId().equals(command.otroUsuarioId())) {
            throw new IllegalArgumentException("No se puede iniciar una conversacion directa con uno mismo");
        }
        requireActivo(command.otroUsuarioId());

        Formacion donde = formacionDelDirecto(command);
        if (!visibilidad.tipoPrendido(donde, TipoDeComunidad.DIRECTO)) {
            throw new NotAuthorizedException("Los chats directos no están disponibles en esta formación");
        }
        String clave = Conversacion.claveDirectaDe(command.actorId(), command.otroUsuarioId(), donde);
        return loadConversacionPort.porClaveDirecta(clave)
                .orElseGet(() -> crearDirectaConAmbosParticipantes(clave, command.actorId(),
                        command.otroUsuarioId(), donde));
    }

    /**
     * En qué formación se abre el directo (spec 024, FR-029): una que las DOS personas comparten. Con una sola en común es esa (el caso de
     * siempre: aprendiz con aprendiz, mentor con su aprendiz, Administración con cualquiera); con varias (dos administradores) la que se elija, o la
     * Escuela; con ninguna, la otra persona es como si no existiera (404).
     */
    private Formacion formacionDelDirecto(CrearConversacionDirectaCommand command) {
        Set<Formacion> comunes = EnumSet.noneOf(Formacion.class);
        comunes.addAll(formaciones.de(command.actorId()).formaciones());
        comunes.retainAll(formaciones.de(command.otroUsuarioId()).formaciones());
        if (comunes.isEmpty()) {
            /* El directorio del chat ofrece al personal en TODAS las formaciones que tiene asignadas, no solo en la activa (por pertenencia); si la
               activa de la otra persona no coincide pero comparten otra, el directo se abre en esa (E2E P3-H: aparecía en el directorio y daba 404). */
            comunes.addAll(formaciones.de(command.actorId()).formaciones());
            comunes.retainAll(pertenenciasDe(command.otroUsuarioId()));
        }
        if (comunes.isEmpty()) {
            throw new ObjetoDeOtraFormacionException();
        }
        if (comunes.size() == 1) {
            return comunes.iterator().next();
        }
        if (command.formacion() != null && comunes.contains(command.formacion())) {
            return command.formacion();
        }
        return comunes.contains(Formacion.POR_DEFECTO) ? Formacion.POR_DEFECTO : comunes.stream().sorted().findFirst().orElseThrow();
    }

    /** A qué formaciones pertenece la persona: las que ve, si ve todas; si no, las que tiene (el personal, todas las asignadas, no solo la activa). */
    private Set<Formacion> pertenenciasDe(UserId persona) {
        AlcanceDeFormacion alcance = formaciones.de(persona);
        return alcance.esTodas() ? alcance.formaciones() : formaciones.formacionesDe(persona);
    }

    /**
     * C-10 (docs/historial/informes/auditoria-seguridad-concurrencia-2026-09-01.html): {@code obtenerOCrear}
     * es un check-then-act clasico ("traeme la conversacion directa, y si no existe creala").
     * Dos llamadas casi simultaneas del mismo par de usuarios (la app movil reintenta) pueden
     * ver las dos {@code porClaveDirecta(clave)} vacio y las dos intentar el INSERT — la
     * segunda pierde contra el {@code UNIQUE(clave_directa)} y sin este arreglo el 409 de
     * {@code GlobalExceptionHandler} llega a una operacion que el cliente percibe como abrir
     * un chat, no un conflicto real.
     *
     * <p>La creacion (conversacion + sus 2 participantes, atomico) corre en su propia
     * transaccion ({@link #transaccionPropia}, REQUIRES_NEW) a proposito: si se atrapara la
     * violacion de unicidad dentro de la MISMA transaccion de {@code obtenerOCrear} (que es
     * {@code @Transactional}), Postgres ya dejo esa transaccion abortada en cuanto el INSERT
     * fallo, y el releer {@code porClaveDirecta} a continuacion explotaria con "current
     * transaction is aborted" en vez de devolver la conversacion ganadora. Aislando la
     * creacion, si pierde la carrera solo se deshace ESA transaccion chica — la de
     * {@code obtenerOCrear} sigue sana y puede releer con normalidad la fila que gano,
     * ya comprometida (Postgres bloquea el segundo INSERT hasta que el primero termina).
     */
    private Conversacion crearDirectaConAmbosParticipantes(String clave, UserId a, UserId b, Formacion formacion) {
        try {
            return transaccionPropia.execute(status -> {
                // La identidad entra por el puerto IdGenerator, no la sortea el agregado (CLAUDE.MD §5.4.7).
                Conversacion guardada = saveConversacionPort.save(
                        Conversacion.crearDirecta(ConversacionId.of(idGenerator.newId()), clave, clock.now(), formacion));
                agregarParticipantePort.agregar(Participante.unirse(guardada.id(), a, clock.now()));
                agregarParticipantePort.agregar(Participante.unirse(guardada.id(), b, clock.now()));
                return guardada;
            });
        } catch (DataIntegrityViolationException carreraDeCreacionConcurrente) {
            return loadConversacionPort.porClaveDirecta(clave).orElseThrow(() -> carreraDeCreacionConcurrente);
        }
    }

    @Override
    public List<ConversacionResumen> listar(UserId actorId, Formacion formacion) {
        requireActivo(actorId);
        AlcanceDeFormacion alcance = visibilidad.alcanceDe(actorId, formacion);
        List<Conversacion> abribles = visibilidad.visiblesPara(lasQuePuedeAbrir(actorId), actorId, alcance);
        /* Con quien habla en cada DIRECTA, en UNA consulta. Se pide para todas y se usa solo en
           las DIRECTAS: filtrar antes obligaria a recorrer dos veces para ahorrar nada. */
        Map<ConversacionId, UserId> otros = listarUsuariosPort.otroParticipanteDeDirectas(
                abribles.stream().map(Conversacion::id).toList(), actorId);
        Set<UserId> bloqueadas = moderacion.bloqueadasPor(actorId);
        Set<java.util.UUID> denunciados = moderacion.denunciadosPor(actorId);
        List<Conversacion> conversaciones = sinDirectosConBloqueados(sinDirectosConCuentasCerradas(abribles, otros), otros, bloqueadas);
        List<ConversacionId> ids = conversaciones.stream().map(Conversacion::id).toList();
        Map<ConversacionId, Mensaje> ultimos = loadMensajePort.ultimosPorConversacion(ids);
        Map<ConversacionId, Long> noLeidos = contarNoLeidosPort.contarNoLeidos(actorId, ids);
        /* Los nombres, EN LOTE y aca. Dejarselos al cliente contra el directorio de miembros fue
           el primer intento y no servia: ese directorio exige que exista la conversacion GLOBAL y
           donde no existe responde 404, con lo que la bandeja de DMs se quedaba sin nombres por
           culpa de otra conversacion. Una bandeja de mensajes directos tiene que nombrarse sola. */
        Map<UserId, UserSummary> perfiles = userSummaryFinder.findByIds(otros.values().stream().distinct().toList());
        Map<UUID, Instant> fotosPropias = fotosPropiasDeLosGrupos(conversaciones);
        Map<ConversacionId, String> nombres = nombresDeLosChats.nombresDe(conversaciones);
        Map<Formacion, Instant> imagenes = imagenesDeLasFormaciones(conversaciones);
        return conversaciones.stream()
                .map(c -> {
                    UserId otro = c.tipo() == TipoConversacion.DIRECTA ? otros.get(c.id()) : null;
                    UserSummary perfil = otro != null ? perfiles.get(otro) : null;
                    return new ConversacionResumen(c, LeyendasDeModeracion.ultimoParaMostrar(ultimos.get(c.id()), actorId, bloqueadas, denunciados),
                            noLeidos.getOrDefault(c.id(), 0L),
                            otro, perfil != null ? perfil.fullName() : null,
                            perfil != null ? perfil.avatarUrl() : null,
                            c.celulaId() != null ? fotosPropias.get(c.celulaId()) : null, nombres.get(c.id()),
                            conImagenDeLaFormacion(c) ? imagenes.get(c.formacion()) : null);
                })
                .sorted(Comparator.comparing(ConversacionService::actividadDe).reversed())
                .toList();
    }

    /**
     * Spec 061 (FR-021): saca de la lista el chat 1 a 1 con una persona que quien mira bloqueó. La conversación y sus mensajes siguen en la base; si
     * desbloquea, vuelve a verse todo. Los grupos no cambian: ahí lo que se esconde es el mensaje, no el chat.
     */
    private static List<Conversacion> sinDirectosConBloqueados(List<Conversacion> conversaciones,
                                                               Map<ConversacionId, UserId> otros, Set<UserId> bloqueadas) {
        if (bloqueadas.isEmpty()) {
            return conversaciones;
        }
        return conversaciones.stream()
                .filter(c -> c.tipo() != TipoConversacion.DIRECTA || !bloqueadas.contains(otros.get(c.id())))
                .toList();
    }

    /**
     * Saca de la lista los chats DIRECTOS cuya contraparte cerró su cuenta y espera el borrado (D-243): ya
     * no hay con quién hablar, y a los 30 días el chat se borra entero. Una consulta para toda la lista. Los
     * de grupo, el global y el soporte no cambian; una suspensión a secas tampoco.
     */
    private List<Conversacion> sinDirectosConCuentasCerradas(List<Conversacion> conversaciones,
                                                             Map<ConversacionId, UserId> otros) {
        if (otros.isEmpty()) {
            return conversaciones;
        }
        Set<UserId> cerradas = cuentasCerradas.cerradasEntre(otros.values().stream().distinct().toList());
        if (cerradas.isEmpty()) {
            return conversaciones;
        }
        return conversaciones.stream()
                .filter(c -> c.tipo() != TipoConversacion.DIRECTA || !cerradas.contains(otros.get(c.id())))
                .toList();
    }

    /**
     * Las conversaciones de la lista: las suyas (la proyección {@code participantes_conversacion}) más,
     * para el Admin, los chats de TODOS los grupos en curso (D-225), y de esas solo las que se pueden
     * abrir.
     *
     * <p><b>E-470.</b> La proyección sirve para listar rápido, pero no se entera de que el período de un
     * grupo terminó: el chat del grupo anterior se seguía listando y al abrirlo respondía 403 «Tu
     * asignacion cambio: ya no perteneces a ese grupo». Ahora cada chat de grupo pasa por la MISMA
     * regla que da ese 403 ({@link AccesoAChatsDeGrupo}), así que lo que se lista se puede abrir. No
     * se borra nada: los mensajes quedan en la base. Los DIRECTA, GLOBAL y SOPORTE no cambian.
     *
     * <p>El Admin no tiene fila en la proyección de los grupos ajenos, así que su contador de no
     * leídos de esos grupos es 0: los ve, pero no le reclaman atención como los suyos.
     */
    private List<Conversacion> lasQuePuedeAbrir(UserId actorId) {
        AccesoAChatsDeGrupo.VistaDeGrupos vista = accesoAChatsDeGrupo.vistaDe(actorId);
        Map<ConversacionId, Conversacion> todas = new LinkedHashMap<>();
        List<Conversacion> mias = loadConversacionPort.misConversaciones(actorId);
        if (unirseALasComunidadesQueFaltan(actorId, mias)) {
            mias = loadConversacionPort.misConversaciones(actorId);
        }
        mias.forEach(c -> todas.put(c.id(), c));
        if (!vista.gruposPorSuRol().isEmpty()) {
            loadConversacionPort.porCelulaIds(vista.gruposPorSuRol()).forEach(c -> todas.putIfAbsent(c.id(), c));
        }
        return todas.values().stream()
                .filter(c -> c.tipo() != TipoConversacion.CELULA || vista.puedeVer(c.celulaId()))
                .toList();
    }

    /**
     * D-212: cuándo cambió la foto propia de cada grupo de la lista, en UNA consulta a community (sin
     * grupos, ninguna). Los que usan la foto de Renaser no figuran.
     */
    private Map<UUID, Instant> fotosPropiasDeLosGrupos(List<Conversacion> conversaciones) {
        List<UUID> grupos = conversaciones.stream()
                .filter(c -> c.tipo() == TipoConversacion.CELULA && c.celulaId() != null)
                .map(Conversacion::celulaId)
                .distinct()
                .toList();
        return grupos.isEmpty() ? Map.of() : fotosDeGrupos.cambiadasEn(grupos);
    }

    /**
     * Spec 035: desde cuándo es la imagen de cada formación cuya comunidad general o cuyos grupos están en la lista, en UNA lectura indexada para
     * todas (E-708; antes, una o dos por formación). Las que no tienen imagen no figuran: esos chats usan la de la app.
     */
    private Map<Formacion, Instant> imagenesDeLasFormaciones(List<Conversacion> conversaciones) {
        Map<Formacion, Instant> desde = new EnumMap<>(Formacion.class);
        // Foco 6b (E-708): todas las formaciones de la lista en una lectura de la bitácora, no una o dos por formación.
        imagenesDeFormacion.vigentes(conversaciones.stream().filter(ConversacionService::conImagenDeLaFormacion)
                        .map(Conversacion::formacion).distinct().toList())
                .forEach((formacion, imagen) -> desde.put(formacion, imagen.desde()));
        return desde;
    }

    /** La comunidad general y los grupos llevan la imagen de su formación (el grupo, solo si no tiene foto propia: eso lo resuelve la respuesta). */
    private static boolean conImagenDeLaFormacion(Conversacion c) {
        return c.tipo() == TipoConversacion.GLOBAL || c.tipo() == TipoConversacion.CELULA;
    }

    /** Conversacion sin mensajes: ordena por su fecha de creacion. */
    private static Instant actividadDe(ConversacionResumen resumen) {
        return resumen.ultimoMensaje() != null ? resumen.ultimoMensaje().creadoEn() : resumen.conversacion().creadoEn();
    }

    /**
     * Marca leída la conversación y avisa en vivo hasta dónde leyeron todos (D-208), para que quien
     * escribió vea pasar ✓ a ✓✓.
     *
     * <p><b>Sin {@code @Transactional}, a propósito.</b> El aviso tiene que salir con la lectura YA
     * guardada, y tiene que calcular la marca de todos con lo que los demás ya guardaron: si esto fuera
     * una sola transacción, dos lecturas simultáneas calcularían cada una sin ver la otra y la última en
     * avisar podría anunciar una marca vieja para siempre. Así, la escritura se confirma en la
     * transacción del adaptador y recién después se lee y se avisa. Lo demás son lecturas.
     */
    @Override
    public void marcarLeido(MarcarLeidoCommand command) {
        requireActivo(command.actorId());
        Conversacion conversacion = requireConversacion(command.conversacionId());
        requireParticipante(conversacion, command.actorId());
        marcarLeidoPort.marcarLeido(command.conversacionId(), command.actorId(), clock.now());
        anunciarLectura.anunciar(conversacion);
    }

    @Override
    @Transactional
    public void unirse(UserId usuarioId) {
        for (Formacion formacion : comunidadesDe(usuarioId)) {
            unirseA(formacion, usuarioId);
        }
    }

    /**
     * Las comunidades generales a las que pertenece la persona (spec 024, FR-026): la de su formación; el personal, la de cada formación que
     * tiene asignada (aunque no sea la activa, para que le lleguen los avisos); Administración y Alquimista, las tres. Sin ninguna todavía
     * (una cuenta recién creada a la que aún no se le asignó formación) cae en la Escuela, como siempre.
     */
    private Set<Formacion> comunidadesDe(UserId usuarioId) {
        AlcanceDeFormacion alcance = formaciones.de(usuarioId);
        if (alcance.esTodas()) {
            return alcance.formaciones();
        }
        Set<Formacion> suyas = formaciones.formacionesDe(usuarioId);
        return suyas.isEmpty() ? Set.of(Formacion.POR_DEFECTO) : suyas;
    }

    private void unirseA(Formacion formacion, UserId usuarioId) {
        Conversacion global = loadConversacionPort.global(formacion).orElseGet(() -> crearComunidadSinCarrera(formacion));
        if (!esParticipantePort.esParticipante(global.id(), usuarioId)) {
            agregarParticipantePort.agregar(Participante.unirse(global.id(), usuarioId, clock.now()));
        }
    }

    /**
     * Crea la comunidad general de la formación SIN romperse si otro pedido la crea al mismo tiempo (issue #55). «Si no existe, créala» es un
     * check-then-act: el oyente asíncrono de un traslado y otro camino (abrir la Tribu, un alta) pueden ver los dos que falta e intentar el INSERT, y el
     * segundo choca con el índice único parcial {@code conversacion_global_unica_uk} (una por formación, V138). Igual que {@link #crearDirectaConAmbosParticipantes}
     * (C-10): la creación va en su propia transacción —si pierde, solo se deshace ESA— y quien pierde relee la que ganó, ya comprometida (Postgres
     * hace esperar al segundo INSERT hasta que el primero termina).
     */
    private Conversacion crearComunidadSinCarrera(Formacion formacion) {
        try {
            return transaccionPropia.execute(status -> crearComunidad(formacion));
        } catch (DataIntegrityViolationException carreraDeCreacionConcurrente) {
            return loadConversacionPort.global(formacion).orElseThrow(() -> carreraDeCreacionConcurrente);
        }
    }

    /** La Escuela conserva el nombre de siempre; las demás llevan el de su formación («Diplomado Renaser Global»). */
    private Conversacion crearComunidad(Formacion formacion) {
        String nombre = formacion == Formacion.POR_DEFECTO ? NombreDelChat.DE_LA_COMUNIDAD
                : NombreDelChat.deLaComunidad(catalogo.de(formacion).nombre());
        return saveConversacionPort.save(Conversacion.crearGlobal(ConversacionId.of(idGenerator.newId()), nombre, clock.now(), formacion));
    }

    /**
     * Quien pasó a una formación nueva, o a quien Administración le asignó otra, no tiene todavía la comunidad general de ella: se lo une al abrir la
     * Tribu (idempotente). En el caso de siempre —ya está en la suya— no cuesta nada más que la comparación.
     */
    private boolean unirseALasComunidadesQueFaltan(UserId actorId, List<Conversacion> mias) {
        Set<Formacion> conComunidad = EnumSet.noneOf(Formacion.class);
        mias.stream().filter(c -> c.tipo() == TipoConversacion.GLOBAL).forEach(c -> conComunidad.add(c.formacion()));
        boolean unio = false;
        for (Formacion formacion : comunidadesDe(actorId)) {
            if (!conComunidad.contains(formacion)) {
                unirseA(formacion, actorId);
                unio = true;
            }
        }
        return unio;
    }

    @Override
    @Transactional
    public void crearParaCelula(UUID celulaId) {
        if (loadConversacionPort.porCelulaId(celulaId).isPresent()) {
            return;
        }
        Formacion formacion = nombresDeLosChats.formacionDelGrupo(celulaId);
        saveConversacionPort.save(
                Conversacion.crearCelula(ConversacionId.of(idGenerator.newId()), celulaId, clock.now(), formacion));
    }

    @Override
    @Transactional
    public Conversacion renombrar(RenombrarConversacionGlobalCommand command) {
        requireActivoAdmin(command.actorId());
        Formacion formacion = command.formacion() == null ? Formacion.POR_DEFECTO : command.formacion();
        Conversacion global = loadConversacionPort.global(formacion)
                .orElseThrow(() -> new NoSuchElementException("La conversación GLOBAL todavía no existe"));
        return saveConversacionPort.save(global.renombrada(command.nuevoNombre()));
    }

    /**
     * Autorizacion de una conversacion.
     *
     * <p>Para un grupo NO alcanza con {@code participantes_conversacion}: esa tabla es una
     * proyeccion, y una proyeccion vieja no se limita a mostrar de menos — concede acceso de
     * mas. Un mentor que roto el mes pasado conservaria su fila y con ella la puerta abierta al
     * chat de gente que ya no acompana. Por eso el grupo se revalida contra la pertenencia
     * vigente y la proyeccion queda para listar rapido (plan.md §6).
     *
     * <p>Los directos y el GLOBAL siguen con su politica de siempre: nadie pierde un DM porque
     * alguien roto.
     *
     * <p><b>Un SOPORTE tampoco se resuelve con la proyeccion</b> (auditoria de seguridad). Se gana
     * por ROL —el aprendiz y los ADMIN/ALCHEMIST activos, nadie mas—, no por ser una de las dos
     * partes como una DIRECTA, asi que le cabe el mismo argumento: la fila que dejo la etapa de
     * staff le sobrevivia a la baja de rol y mantenia a un ex administrador dentro del chat privado
     * de cada aprendiz. Esto es el cinturon: vale aunque la revocacion del listener todavia no haya
     * corrido, se haya perdido o se reentregue tarde. <b>La misma condicion, en el mismo orden,
     * esta en {@code MensajeService}, {@code ConversacionService}, {@code PresenciaService} y
     * {@code AutorizacionDeConversacionService}; si se toca una, se tocan las cuatro.</b>
     */
    private void requireParticipante(Conversacion conversacion, UserId usuarioId) {
        visibilidad.exigirQueLaVea(conversacion, usuarioId);
        if (conversacion.tipo() == TipoConversacion.CELULA) {
            if (!accesoAChatsDeGrupo.puedeVer(conversacion.celulaId(), usuarioId)) {
                throw new NotAuthorizedException("Tu asignacion cambio: ya no perteneces a ese grupo");
            }
            return;
        }
        if (!esParticipantePort.esParticipante(conversacion.id(), usuarioId)) {
            throw new NotAuthorizedException("No eres participante de esta conversación");
        }
        if (conversacion.seGanaPorRolDeStaff(usuarioId) && !esStaffAdministrativo(usuarioId)) {
            throw new NotAuthorizedException(
                    "Tu rol cambio: ya no formas parte del staff que acompana ese chat de soporte");
        }
    }

    /**
     * El rol de AHORA, no el que dejo escrita la proyeccion. {@code canManageRoles()} es
     * exactamente {ADMIN, ALCHEMIST}, el mismo conjunto que
     * {@code ConversacionSoporteService.STAFF_ADMINISTRATIVO}. Un usuario que ya no existe no es
     * staff: falla cerrado.
     */
    private boolean esStaffAdministrativo(UserId usuarioId) {
        // Spec 044: también el líder de mentores; su formación ya la exigió VisibilidadPorFormacion antes de esta pregunta.
        return userSummaryFinder.findById(usuarioId)
                .map(usuario -> StaffDelSoporte.acompana(usuario.role()))
                .orElse(false);
    }

    private Conversacion requireConversacion(ConversacionId id) {
        return loadConversacionPort.porId(id)
                .orElseThrow(() -> new NoSuchElementException("Conversacion no encontrada: " + id));
    }

    private void requireActivo(UserId usuarioId) {
        UserSummary usuario = userSummaryFinder.findById(usuarioId)
                .orElseThrow(() -> new NoSuchElementException("Usuario no encontrado: " + usuarioId));
        if (usuario.status() != UserStatus.ACTIVE) {
            throw new NotAuthorizedException("La cuenta esta suspendida");
        }
    }

    /** Igual que {@link #requireActivo} + exige ademas ADMIN/ALCHEMIST
     * ({@code UserRole.canManageRoles()}) — solo lo usa {@link #renombrar}. */
    private void requireActivoAdmin(UserId usuarioId) {
        UserSummary usuario = userSummaryFinder.findById(usuarioId)
                .orElseThrow(() -> new NoSuchElementException("Usuario no encontrado: " + usuarioId));
        if (usuario.status() != UserStatus.ACTIVE) {
            throw new NotAuthorizedException("La cuenta esta suspendida");
        }
        if (!usuario.role().canManageRoles()) {
            throw new NotAuthorizedException("Solo ADMIN/ALCHEMIST puede renombrar el chat global");
        }
    }
}
