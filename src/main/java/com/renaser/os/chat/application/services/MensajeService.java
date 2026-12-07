package com.renaser.os.chat.application.services;

import com.renaser.os.chat.application.ports.in.lectura.ConsultarLecturaUseCase;
import com.renaser.os.chat.application.ports.in.mensaje.EnviarMensajeUseCase;
import com.renaser.os.chat.application.ports.in.mensaje.EnviarMensajeUseCase.OrigenMedia;
import com.renaser.os.chat.application.ports.in.mensaje.ListarMensajesUseCase;
import com.renaser.os.chat.application.ports.in.mensaje.MensajeEnriquecido;
import com.renaser.os.chat.application.ports.in.mensaje.SolicitarUrlSubidaMediaChatUseCase;
import com.renaser.os.chat.application.ports.out.conversacion.LoadConversacionPort;
import com.renaser.os.chat.application.ports.out.mensaje.LoadMensajePort;
import com.renaser.os.chat.application.ports.out.mensaje.PublicarMensajeFanoutPort;
import com.renaser.os.chat.application.ports.out.mensaje.SaveMensajePort;
import com.renaser.os.chat.application.ports.out.metricas.RegistrarMetricaDelChatPort;
import com.renaser.os.chat.application.ports.out.participante.EsParticipantePort;
import com.renaser.os.chat.application.ports.out.participante.MarcarLeidoPort;
import com.renaser.os.chat.domain.model.conversacion.Conversacion;
import com.renaser.os.chat.domain.model.conversacion.NombreDelChat;
import com.renaser.os.chat.domain.model.conversacion.ConversacionId;
import com.renaser.os.chat.domain.model.conversacion.TipoConversacion;
import com.renaser.os.chat.domain.model.mensaje.Cita;
import com.renaser.os.chat.domain.model.mensaje.ConfirmacionDeLectura;
import com.renaser.os.chat.domain.model.mensaje.Mensaje;
import com.renaser.os.chat.domain.model.mensaje.MensajeId;
import com.renaser.os.chat.domain.model.mensaje.TipoMensaje;
import com.renaser.os.shared.application.ports.out.AlmacenamientoPort;
import com.renaser.os.shared.application.ports.out.ModeracionDeParticipacionPort;
import com.renaser.os.shared.domain.Clock;
import com.renaser.os.shared.domain.IdGenerator;
import com.renaser.os.shared.domain.NotAuthorizedException;
import com.renaser.os.shared.domain.UserId;
import com.renaser.os.users.api.UserStatus;
import com.renaser.os.users.api.UserSummary;
import com.renaser.os.users.api.UserSummaryFinder;
import com.renaser.os.chat.api.MensajeDeChatGuardadoEvent;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.UUID;

@Service
public class MensajeService implements EnviarMensajeUseCase, ListarMensajesUseCase,
        SolicitarUrlSubidaMediaChatUseCase {

    private static final int LIMITE_POR_DEFECTO = 30;
    private static final int LIMITE_MAXIMO = 100;
    private static final Duration VALIDEZ_URL_SUBIDA = Duration.ofMinutes(10);

    private final LoadConversacionPort loadConversacionPort;
    private final EsParticipantePort esParticipantePort;
    private final AccesoAChatsDeGrupo accesoAChatsDeGrupo;
    private final MarcarLeidoPort marcarLeidoPort;
    private final SaveMensajePort saveMensajePort;
    private final LoadMensajePort loadMensajePort;
    private final PublicarMensajeFanoutPort publicarMensajeFanoutPort;
    private final UserSummaryFinder userSummaryFinder;
    private final AlmacenamientoPort almacenamientoPort;
    private final ConsultarLecturaUseCase consultarLectura;
    private final Clock clock;
    private final IdGenerator idGenerator;
    /** D-221: el aviso de mensaje nuevo sale por el outbox de Modulith (se publica dentro de la transacción). */
    private final ApplicationEventPublisher eventos;
    /** D-237: cuanta media se sube al chat, por tipo. */
    private final RegistrarMetricaDelChatPort metricas;
    /** Nombre, foto, URL firmada y el resumen de la cita, en lote (#29, D-251). */
    private final MensajesParaMostrar paraMostrar;
    /** Spec 002: la funcionalidad de cada tipo de conversación y la de la media (notas de voz, fotos). */
    private final InterruptoresDelChat interruptoresDelChat;

    /** Spec 024: la regla única de quién ve cada conversación por formación. */
    private final VisibilidadPorFormacion visibilidad;
    /** Spec 061: normas aceptadas, filtro de lenguaje y bloqueos (lo de una persona bloqueada no se entrega ni se muestra). */
    private final ModeracionDeParticipacionPort moderacion;

    /** Sin moderación de Comunidad: el comportamiento de antes de la spec 061 (así siguen compilando las pruebas que arman el servicio a mano). */
    public MensajeService(LoadConversacionPort loadConversacionPort, EsParticipantePort esParticipantePort,
                           AccesoAChatsDeGrupo accesoAChatsDeGrupo,
                           MarcarLeidoPort marcarLeidoPort, SaveMensajePort saveMensajePort,
                           LoadMensajePort loadMensajePort, PublicarMensajeFanoutPort publicarMensajeFanoutPort,
                           UserSummaryFinder userSummaryFinder, AlmacenamientoPort almacenamientoPort,
                           ConsultarLecturaUseCase consultarLectura, Clock clock, IdGenerator idGenerator,
                           ApplicationEventPublisher eventos, RegistrarMetricaDelChatPort metricas,
                           InterruptoresDelChat interruptoresDelChat, VisibilidadPorFormacion visibilidad) {
        this(loadConversacionPort, esParticipantePort, accesoAChatsDeGrupo, marcarLeidoPort, saveMensajePort, loadMensajePort,
                publicarMensajeFanoutPort, userSummaryFinder, almacenamientoPort, consultarLectura, clock, idGenerator, eventos,
                metricas, interruptoresDelChat, visibilidad, ModeracionDeParticipacionPort.SIN_MODERACION);
    }

    @Autowired
    public MensajeService(LoadConversacionPort loadConversacionPort, EsParticipantePort esParticipantePort,
                           AccesoAChatsDeGrupo accesoAChatsDeGrupo,
                           MarcarLeidoPort marcarLeidoPort, SaveMensajePort saveMensajePort,
                           LoadMensajePort loadMensajePort, PublicarMensajeFanoutPort publicarMensajeFanoutPort,
                           UserSummaryFinder userSummaryFinder, AlmacenamientoPort almacenamientoPort,
                           ConsultarLecturaUseCase consultarLectura, Clock clock, IdGenerator idGenerator,
                           ApplicationEventPublisher eventos, RegistrarMetricaDelChatPort metricas,
                           InterruptoresDelChat interruptoresDelChat, VisibilidadPorFormacion visibilidad,
                           ModeracionDeParticipacionPort moderacion) {
        this.moderacion = moderacion;
        this.visibilidad = visibilidad;
        this.metricas = metricas;
        this.interruptoresDelChat = interruptoresDelChat;
        this.loadConversacionPort = loadConversacionPort;
        this.esParticipantePort = esParticipantePort;
        this.accesoAChatsDeGrupo = accesoAChatsDeGrupo;
        this.marcarLeidoPort = marcarLeidoPort;
        this.saveMensajePort = saveMensajePort;
        this.loadMensajePort = loadMensajePort;
        this.publicarMensajeFanoutPort = publicarMensajeFanoutPort;
        this.userSummaryFinder = userSummaryFinder;
        this.almacenamientoPort = almacenamientoPort;
        this.consultarLectura = consultarLectura;
        this.clock = clock;
        this.idGenerator = idGenerator;
        this.eventos = eventos;
        this.paraMostrar = new MensajesParaMostrar(loadMensajePort, userSummaryFinder, almacenamientoPort);
    }

    /**
     * Devuelve el mensaje guardado con el resumen de lo que cita (D-251), para que la app dibuje la cita en
     * la burbuja que acaba de agregar sin pedir el historial. El resto de lo enriquecido (nombre, foto, URL
     * firmada, ✓) sigue viajando {@code null}, como antes: la app lo toma de lo que mandó.
     */
    @Override
    @Transactional
    public MensajeEnriquecido enviar(EnviarMensajeCommand command) {
        requireActivo(command.actorId());
        Conversacion conversacion = requireConversacion(command.conversacionId());
        requireParticipante(conversacion, command.actorId());
        // Spec 002: después de la pertenencia, como el 403, y antes de escribir nada.
        interruptoresDelChat.exigir(conversacion, command.actorId());
        if (command.origenMedia() != OrigenMedia.MURO_COMPARTIDO) {
            interruptoresDelChat.exigirMedia(command.mediaMime(), command.actorId());
        }
        exigirNormasYLenguaje(conversacion, command);
        // Después de la participación, a propósito: a quien no está en la conversación se le dice 403 antes
        // de contarle nada sobre el mensaje que quiso citar.
        Cita cita = citaPedida(command);

        /* En microsegundos, que es lo que guarda `timestamptz` (E-344). `Instant.now()` trae
           nanosegundos: la respuesta de este POST decía un `createdAt` que no era el guardado, y la
           app, que compara ese instante con la marca de lectura (D-208), dejaba en ✓ un mensaje que
           todos habían leído cada vez que la base redondeaba hacia abajo. */
        Instant ahora = clock.now().truncatedTo(ChronoUnit.MICROS);
        // La identidad entra por el puerto IdGenerator, no la sortea el agregado (CLAUDE.MD §5.4.7).
        exigirMediaDeEstaConversacion(command.mediaRuta(), command.origenMedia(),
                command.conversacionId());
        Mensaje mensaje = Mensaje.escribir(MensajeId.of(idGenerator.newId()), command.conversacionId(),
                command.actorId(), command.tipo(), command.texto(), command.mediaBucket(), command.mediaRuta(),
                command.mediaMime(), command.mediaBytes(), command.mediaDuracionS(), cita, ahora);
        Mensaje guardado = saveMensajePort.guardarNuevo(mensaje);
        // El emisor "ya leyo" hasta el mensaje que acaba de escribir.
        marcarLeidoPort.marcarLeido(command.conversacionId(), command.actorId(), ahora);
        // Spec 061 (FR-022): el mensaje se guarda igual (quien lo escribió no nota nada), pero si el otro de un 1 a 1 lo bloqueó, ni se empuja en vivo ni se avisa.
        if (!loBloqueoElOtro(conversacion, command.actorId())) {
            publicarDespuesDelCommit(guardado);
            avisarQueSeGuardo(guardado);
        }
        if (guardado.mediaRuta() != null && command.origenMedia() != OrigenMedia.MURO_COMPARTIDO) {
            metricas.mediaEnviada(guardado.tipo());
        }
        return paraMostrar.recienEnviado(guardado, cita, command.actorId(), firmaDelProgramaEn(conversacion));
    }

    /**
     * Spec 061 (FR-030, FR-033): para escribirle a personas (grupo, comunidad y 1 a 1; no el soporte) hay que haber aceptado las normas —si el interruptor
     * {@code muro.normas} está prendido— y el texto pasa por el filtro de lenguaje. Se pide antes de guardar nada.
     */
    private void exigirNormasYLenguaje(Conversacion conversacion, EnviarMensajeCommand command) {
        if (conversacion.tipo() == TipoConversacion.SOPORTE || command.origenMedia() == OrigenMedia.MURO_COMPARTIDO) {
            return;
        }
        moderacion.exigirNormasAceptadas(command.actorId());
        moderacion.exigirTextoPermitido(command.texto());
    }

    /*
     * Spec 061: el empuje en vivo de un GRUPO no cambia con los bloqueos (decisión del 30/11): las apps instaladas no conocen ningún campo nuevo y un empuje
     * distinto dejaría ver que alguien bloqueó a alguien. La app nueva tapa en vivo lo de quien la persona bloqueó, con su lista de bloqueos; al leer por REST
     * sigue la leyenda. En un 1 a 1 con bloqueo sí se corta el empuje (ver loBloqueoElOtro).
     */

    /** Si en este chat 1 a 1 el otro bloqueó a quien escribe. Los grupos y la comunidad no se cortan: ahí cada quien esconde lo suyo al leer. */
    private boolean loBloqueoElOtro(Conversacion conversacion, UserId autor) {
        return conversacion.tipo() == TipoConversacion.DIRECTA
                && moderacion.queBloquearonA(autor).stream().anyMatch(quien -> esParticipantePort.esParticipante(conversacion.id(), quien));
    }

    /** Con qué nombre firma el programa en esta conversación (spec 035): el de su formación. */
    private static String firmaDelProgramaEn(Conversacion conversacion) {
        return NombreDelChat.delPrograma(conversacion.formacion());
    }

    /** {@code null} si la app no pidió responder (la app vieja nunca lo pide). Las reglas, en {@link Cita}. */
    private Cita citaPedida(EnviarMensajeCommand command) {
        if (command.respuestaAId() == null) {
            return null;
        }
        return Cita.aResponder(command.respuestaAId(), loadMensajePort.porId(command.respuestaAId()),
                command.conversacionId());
    }

    /**
     * D-221: el aviso push a los demás. Dentro de la transacción A PROPÓSITO, al revés que el empuje de
     * Redis de abajo: {@code ApplicationEventPublisher} con Spring Modulith guarda la publicación en el
     * outbox junto con el mensaje, y el listener de {@code notifications} corre después del commit y en
     * su propio hilo. Si el mensaje se deshace, el aviso también; si el push falla, se reintenta.
     */
    private void avisarQueSeGuardo(Mensaje mensaje) {
        eventos.publishEvent(new MensajeDeChatGuardadoEvent(mensaje.id().value(), mensaje.conversacionId().value()));
    }

    /**
     * Redis Pub/Sub solo empuja: el mensaje YA esta durable en Postgres antes de esta
     * llamada. Publicar antes del commit arriesgaria mostrar en vivo un mensaje que un
     * rollback despues borra (CLAUDE.MD del encargo: "SIEMPRE primero en Postgres").
     */
    private void publicarDespuesDelCommit(Mensaje mensaje) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            publicarMensajeFanoutPort.publicar(mensaje);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                publicarMensajeFanoutPort.publicar(mensaje);
            }
        });
    }

    /**
     * Se firma la subida ANTES de que el mensaje exista, asi que la autorizacion se repite aca
     * entera — activo, conversacion existente y participante — y no se delega a {@link #enviar}.
     * Sin esto, cualquiera con sesion podria firmar subidas contra el prefijo de una conversacion
     * de la que no forma parte, aunque despues no lograra enviar el mensaje.
     *
     * <p>Sin {@code @Transactional} a proposito: firmar es trabajo del adaptador de
     * almacenamiento y no debe correr con una conexion de Hikari retenida. Las tres
     * comprobaciones son lecturas y cada una va en la transaccion implicita de su repositorio.
     */
    @Override
    public UrlSubidaMediaChat solicitarUrl(SolicitarUrlSubidaMediaChatCommand command) {
        requireActivo(command.actorId());
        Conversacion conversacion = requireConversacion(command.conversacionId());
        requireParticipante(conversacion, command.actorId());
        interruptoresDelChat.exigir(conversacion, command.actorId());
        interruptoresDelChat.exigirMedia(command.tipoContenido(), command.actorId());
        String ruta = rutaDeMedia(command.conversacionId(), command.tipoContenido());
        URI url = almacenamientoPort.firmarSubida(ruta, command.tipoContenido(), VALIDEZ_URL_SUBIDA);
        metricas.subidaDeMediaSolicitada(tipoDeLaSubida(command.tipoContenido()));
        return new UrlSubidaMediaChat(url, Mensaje.BUCKET_DEFAULT, ruta);
    }

    /**
     * Un prefijo por conversacion y, dentro, uno por tipo de archivo. El de la conversacion es lo
     * que permite borrar o caducar todo el material de un chat sin recorrer objeto por objeto; el
     * del tipo es el mismo criterio que ya usa el Muro (en S3 el prefijo es lo unico sobre lo que
     * se pueden aplicar reglas distintas de ciclo de vida o de lectura).
     *
     * <p>El tipo se rechaza aca porque el objeto se sube antes de que exista el mensaje: firmar
     * una subida que {@code Mensaje} despues va a rechazar deja el archivo huerfano en el bucket.
     */
    /** Ya validado por {@link #rutaDeMedia}: empieza con image/, audio/ o video/. */
    private static TipoMensaje tipoDeLaSubida(String tipoContenido) {
        if (tipoContenido.startsWith("image/")) {
            return TipoMensaje.IMAGEN;
        }
        return tipoContenido.startsWith("audio/") ? TipoMensaje.AUDIO : TipoMensaje.VIDEO;
    }

    private static String rutaDeMedia(ConversacionId conversacionId, String tipoContenido) {
        String carpeta;
        if (tipoContenido.startsWith("image/")) {
            carpeta = "fotos";
        } else if (tipoContenido.startsWith("audio/")) {
            carpeta = "audios";
        } else if (tipoContenido.startsWith("video/")) {
            carpeta = "videos";
        } else {
            throw new IllegalArgumentException(
                    "tipoContenido debe empezar con image/, audio/ o video/: " + tipoContenido);
        }
        return "chat/" + conversacionId.value() + "/" + carpeta + "/" + UUID.randomUUID();
    }

    @Override
    public PaginaMensajes listar(UserId actorId, ConversacionId conversacionId, Instant cursor, int limite) {
        requireActivo(actorId);
        Conversacion conversacion = requireConversacion(conversacionId);
        requireParticipante(conversacion, actorId);
        interruptoresDelChat.exigir(conversacion, actorId);

        int limiteEfectivo = limite <= 0 ? LIMITE_POR_DEFECTO : Math.min(limite, LIMITE_MAXIMO);
        List<Mensaje> pagina = loadMensajePort.pagina(conversacionId, cursor, limiteEfectivo + 1);
        boolean hayMas = pagina.size() > limiteEfectivo;
        List<Mensaje> resultado = hayMas ? pagina.subList(0, limiteEfectivo) : pagina;
        Instant siguienteCursor = hayMas ? resultado.get(resultado.size() - 1).creadoEn() : null;

        List<MensajeEnriquecido> enriquecidos = conMarcaDeEntrega(
                LeyendasDeModeracion.deLaPagina(paraMostrar.deLaPagina(resultado, actorId, firmaDelProgramaEn(conversacion)),
                        actorId, moderacion.bloqueadasPor(actorId), moderacion.denunciadosPor(actorId)),
                conversacion, actorId);
        return new PaginaMensajes(enriquecidos, siguienteCursor, hayMas);
    }

    /**
     * ✓ o ✓✓ en los mensajes propios de quien mira (D-208). Una sola lectura de los participantes por
     * página, y ninguna si en la página no hay nada suyo: no hay marca que poner.
     */
    private List<MensajeEnriquecido> conMarcaDeEntrega(List<MensajeEnriquecido> pagina, Conversacion conversacion,
                                                       UserId quienMira) {
        if (pagina.stream().noneMatch(enriquecido -> enriquecido.mensaje().escritoPor(quienMira))) {
            return pagina;
        }
        ConfirmacionDeLectura confirmacion = consultarLectura.confirmacionDe(conversacion);
        return pagina.stream()
                .map(enriquecido -> enriquecido.conEstadoDeEntrega(
                        confirmacion.estadoPara(enriquecido.mensaje(), quienMira).orElse(null)))
                .toList();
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
        // Spec 024: una conversacion de otra formacion (o de un tipo apagado) es como si no existiera.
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

    /** Devuelve la conversacion cargada: el guard de participacion la necesita para saber si es
     * de grupo, y volver a pedirla seria una consulta de mas por cada mensaje. */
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

    /**
     * La media de un mensaje tiene que ser de ESTA conversacion, salvo que la ruta la haya
     * derivado el SERVIDOR al compartir una publicacion del Muro.
     *
     * <p><b>El agujero que cierra (2026-09-18).</b> `mediaPath` llegaba del cuerpo y se guardaba sin
     * mirarlo; `urlDeLectura` lo firma despues para quien lea la conversacion. Con UN SOLO bucket
     * fisico —`firmarLectura(ruta, validez)` ni recibe bucket— y claves predecibles en los demas
     * modulos, bastaba abrir un mensaje propio apuntando a `firmas/&lt;victimaId&gt;/fase_2.svg` y leerlo
     * para recibir esa firma prefirmada. `Mensaje.escribir` solo comprobaba que bucket y ruta
     * viajaran juntos.
     *
     * <p><b>El segundo agujero, el que dejo abierto ese mismo arreglo (2026-09-21).</b> Aquel guard
     * admitia el prefijo `muro/` de forma INCONDICIONAL para no romper compartir. Pero un prefijo
     * es la FORMA de la clave, no su procedencia: `GET /api/v1/wall` le entrega a toda cuenta
     * activa la URL prefirmada de cada media, y la clave viaja en su camino. Cualquier participante
     * podia copiar esa clave, pegarla en un `POST .../messages` armado a mano, y quedarse con un
     * asa permanente sobre la foto de otro — incluso despues de que el autor usara "borrar mi
     * publicacion" (que solo pone `oculta`) o de que un moderador la retirara, porque la fila de
     * `mensajes` no se revisa nunca mas y {@link #urlDeLectura} la vuelve a firmar en cada listado.
     * Era la misma puerta que {@code PublicacionMuroService.paraCompartir} habia cerrado el
     * 2026-09-18 en el camino de compartir, abierta al lado.
     *
     * <p><b>Por que se mira el ORIGEN y no el prefijo.</b> Compartir y pegar a mano llegan aca con
     * la misma forma de clave, asi que la clave no alcanza para separarlas: lo que las separa es
     * quien la eligio. Con {@link OrigenMedia#MURO_COMPARTIDO} la ruta la derivo el servidor de una
     * publicacion que ya paso por {@code paraCompartir} —que filtra las ocultas—, asi que la puerta
     * de visibilidad se cruza UNA sola vez y en un solo lugar, sin duplicar la regla ni agregar una
     * consulta al camino de enviar. Con {@link OrigenMedia#CLIENTE} no queda ningun prefijo ajeno
     * aceptado: ni `muro/`, ni `firmas/`, ni `rocas/`.
     */
    private static void exigirMediaDeEstaConversacion(String mediaRuta, OrigenMedia origenMedia,
                                                       ConversacionId conversacionId) {
        if (mediaRuta == null || origenMedia == OrigenMedia.MURO_COMPARTIDO) {
            return;
        }
        String propia = "chat/" + conversacionId.value() + "/";
        if (!mediaRuta.startsWith(propia)) {
            throw new IllegalArgumentException(
                    "La media del mensaje tiene que ser de esta conversacion (" + propia + ")");
        }
    }
}
