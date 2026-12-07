package com.renaser.os.notifications.application.services;

import com.renaser.os.notifications.application.ports.in.notificacion.EmitirNotificacionUseCase;
import com.renaser.os.notifications.application.ports.in.notificacion.ListarNotificacionesUseCase;
import com.renaser.os.notifications.application.ports.in.notificacion.MarcarLeidaUseCase;
import com.renaser.os.notifications.application.ports.in.notificacion.MarcarTodasLeidasUseCase;
import com.renaser.os.notifications.application.ports.in.notificacion.SuperarNotificacionesUseCase;
import com.renaser.os.notifications.domain.model.notificacion.TipoNotificacion;
import com.renaser.os.notifications.application.ports.out.notificacion.LoadNotificacionPort;
import com.renaser.os.notifications.application.ports.out.notificacion.SaveNotificacionPort;
import com.renaser.os.notifications.application.ports.out.preferencia.LoadPreferenciasPort;
import com.renaser.os.notifications.application.ports.out.push.DesactivarTokenPushPort;
import com.renaser.os.notifications.application.ports.out.push.MensajePush;
import com.renaser.os.notifications.application.ports.out.push.PushPort;
import com.renaser.os.notifications.application.ports.out.push.ResultadoEnvioPush;
import com.renaser.os.notifications.application.ports.out.tokenpush.LoadTokenPushPort;
import com.renaser.os.notifications.domain.model.notificacion.EntregaPush;
import com.renaser.os.notifications.domain.model.notificacion.Notificacion;
import com.renaser.os.notifications.domain.model.preferencia.PreferenciaNotificacion;
import com.renaser.os.notifications.domain.model.tokenpush.TokenPush;
import com.renaser.os.shared.application.Interruptores;
import com.renaser.os.shared.application.ProcesosConInterruptor;
import com.renaser.os.shared.domain.Clock;
import com.renaser.os.shared.domain.UserId;
import com.renaser.os.users.api.UserSummary;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Service
public class NotificacionService implements EmitirNotificacionUseCase, ListarNotificacionesUseCase,
        MarcarLeidaUseCase, MarcarTodasLeidasUseCase, SuperarNotificacionesUseCase {

    private static final Logger log = LoggerFactory.getLogger(NotificacionService.class);
    static final String CLAVE_NOTIFICACIONES = "notificaciones";
    /** Foco 6a: de cuántos destinatarios se lee, guarda y empuja cada vez en {@link #emitirEnLote}. */
    static final int TAMANO_LOTE = 500;

    private final LoadNotificacionPort loadNotificacionPort;
    private final SaveNotificacionPort saveNotificacionPort;
    private final LoadPreferenciasPort loadPreferenciasPort;
    private final LoadTokenPushPort loadTokenPushPort;
    private final PushPort pushPort;
    private final DesactivarTokenPushPort desactivarTokenPushPort;
    private final ActorNotificacionesGuard actorGuard;
    private final Clock clock;
    /**
     * C-7: transaccion PROPIA (REQUIRES_NEW) para el {@code guardar} de {@link #emitir}. Mismo
     * criterio que {@code ConversacionService.crearDirectaConAmbosParticipantes} (C-10): si la
     * violacion del indice unico {@code notificaciones_origen_evento_uk} (V16, redelivery del
     * MISMO evento) se atrapara dentro de la transaccion de {@code emitir} (que es
     * {@code @Transactional}), Postgres ya la dejo abortada en cuanto el INSERT fallo, y
     * cualquier operacion posterior en esa misma transaccion explotaria con "current
     * transaction is aborted". Aislando el guardado, si pierde la carrera de deduplicacion solo
     * se deshace ESA transaccion chica.
     */
    private final TransactionTemplate transaccionPropia;
    /** Spec 002: con {@code notificaciones} apagada, el despacho se pospone (catálogo). */
    private final Interruptores interruptores;

    public NotificacionService(LoadNotificacionPort loadNotificacionPort, SaveNotificacionPort saveNotificacionPort,
                                LoadPreferenciasPort loadPreferenciasPort, LoadTokenPushPort loadTokenPushPort,
                                PushPort pushPort, DesactivarTokenPushPort desactivarTokenPushPort,
                                ActorNotificacionesGuard actorGuard, Clock clock,
                                PlatformTransactionManager transactionManager, Interruptores interruptores) {
        this.interruptores = interruptores;
        this.loadNotificacionPort = loadNotificacionPort;
        this.saveNotificacionPort = saveNotificacionPort;
        this.loadPreferenciasPort = loadPreferenciasPort;
        this.loadTokenPushPort = loadTokenPushPort;
        this.pushPort = pushPort;
        this.desactivarTokenPushPort = desactivarTokenPushPort;
        this.actorGuard = actorGuard;
        this.clock = clock;
        this.transaccionPropia = new TransactionTemplate(transactionManager);
        this.transaccionPropia.setPropagationBehavior(Propagation.REQUIRES_NEW.value());
    }

    /**
     * SIN guard de actor a proposito (a diferencia de {@link #listar}/{@link #marcarLeida}/
     * {@link #marcarTodas}): no lo invoca un usuario, lo invocan los listeners de eventos de
     * OTROS modulos sobre un destinatario. Bloquear aca por cuenta suspendida rompería el
     * flujo del outbox de Modulith — un suspendido igual debe acumular su bandeja, lo que no
     * puede es leerla ni operarla (E-38).
     *
     * <p><b>Eso vale para la FILA, no para el push.</b> Las dos decisiones viajaban pegadas en
     * esta misma llamada y no son la misma: acumular es guardar algo que el suspendido no puede
     * leer, entregar es ponerselo en la pantalla del telefono con la cuenta ya revocada. El
     * estado del destinatario se consulta en {@link #intentarPush}, no aca.
     */
    /** Se sobreescribe el {@code default} del puerto solo para que lleve {@code @Transactional}: el
     * default de la interfaz llamaria al metodo de abajo desde adentro del objeto, sin pasar por el
     * proxy, y la emision de los veintitantos llamadores de siempre perderia su transaccion. */
    @Override
    @Transactional
    public Optional<Notificacion> emitir(EmitirNotificacionCommand command) {
        return emitir(command, EntregaPush.TODOS);
    }

    @Override
    @Transactional
    public Optional<Notificacion> emitir(EmitirNotificacionCommand command, EntregaPush entregaPush) {
        return emitir(command, entregaPush, null);
    }

    @Override
    @Transactional
    public Optional<Notificacion> emitir(EmitirNotificacionCommand command, EntregaPush entregaPush,
                                         String etiquetaDelPush) {
        return emitir(command, entregaPush, etiquetaDelPush, null);
    }

    @Override
    @Transactional
    public Optional<Notificacion> emitir(EmitirNotificacionCommand command, EntregaPush entregaPush,
                                         String etiquetaDelPush, Instant venceEn) {
        return emitir(command, entregaPush, etiquetaDelPush, venceEn, ExtrasDelPush.NINGUNO);
    }

    @Override
    @Transactional
    public Optional<Notificacion> emitir(EmitirNotificacionCommand command, EntregaPush entregaPush,
                                         String etiquetaDelPush, Instant venceEn, ExtrasDelPush extras) {
        // Spec 002: lo llaman solo los oyentes de eventos de otros modulos. Con las notificaciones apagadas, el oyente
        // falla a proposito y el outbox lo reentrega cada 5 min hasta que se prendan; la fila es idempotente (C-7).
        // El aviso de operacion de la plataforma sale igual: es el que cuenta que se apagaron (D-267).
        if (!command.tipo().seEntregaConLasNotificacionesApagadas()) {
            ProcesosConInterruptor.posponerSiEstaApagada(interruptores, CLAVE_NOTIFICACIONES, "notifications.emitir");
        }
        if (actorGuard.esCuentaDePrueba(command.usuarioId())) {
            // «Ver como» (D-273): una cuenta de prueba no recibe avisos. Como una preferencia apagada: sin fila, sin
            // push y sin reintento del outbox. Cubre a los veintitantos oyentes de una vez.
            return Optional.empty();
        }
        boolean habilitada = loadPreferenciasPort.habilitadaPara(command.usuarioId(), command.tipo())
                .orElse(PreferenciaNotificacion.DEFAULT_HABILITADA);
        if (!habilitada) {
            return Optional.empty();
        }
        Notificacion notificacion = Notificacion.emitir(command.usuarioId(), command.tipo(), command.titulo(),
                command.cuerpo(), command.rutaApp(), command.origenEventoId(), clock);
        Optional<Notificacion> guardada = guardarIdempotente(notificacion);
        if (guardada.isEmpty()) {
            // C-7: ya existia una notificacion para el mismo (usuario, tipo, origenEventoId) --
            // el outbox reentrego un evento que ya procesamos. Ni la fila ni el push se repiten.
            log.debug("[notifications.NotificacionService] emision duplicada ignorada (origenEventoId={}, tipo={})",
                    command.origenEventoId(), command.tipo());
            return Optional.empty();
        }
        MensajePush mensaje = new MensajePush(command.tipo(), command.titulo(), command.cuerpo(), command.rutaApp(),
                etiquetaDelPush, venceEn, extras.categoriaId(), extras.datos());
        pushDespuesDelCommit(command, entregaPush, mensaje);
        return guardada;
    }

    /**
     * El mismo aviso para muchos destinatarios, con las MISMAS reglas que {@link #emitir} para cada uno, pero leyendo y guardando por lotes de
     * {@link #TAMANO_LOTE} (plan de escala, foco 6a, E-706). De a uno eran ≈ 8 sentencias por persona; un mensaje en la comunidad general con
     * 10.000 inscritos eran ~80.000. Por lote: las cuentas (cuenta de prueba, D-273; quien no existe no recibe, como antes, cuando su INSERT
     * fallaba por la llave foránea), las preferencias, un solo INSERT idempotente (C-7) y, después del commit, los tokens y el estado de quien
     * tiene tokens (E-38): ≈ 5 sentencias por lote.
     *
     * <p>Igual que {@link #emitir}: entrega a todas las plataformas ({@link EntregaPush#TODOS}), sin etiqueta ni vencimiento propios, y la fila
     * se guarda en su propia transacción. Un lote que falla no deja sin aviso a nadie: se vuelve a emitir de a uno por el camino de siempre (el
     * índice de C-7 evita repetir a quien ya quedó guardado). Si llegan dos comandos para la misma persona, vale el primero (con origen, el
     * segundo era un duplicado que {@code emitir} ignoraba).
     */
    @Override
    @Transactional
    public Set<UserId> emitirEnLote(List<EmitirNotificacionCommand> comandos) {
        Set<UserId> avisados = new LinkedHashSet<>();
        if (comandos.isEmpty()) {
            return avisados;
        }
        TipoNotificacion tipo = comandos.getFirst().tipo();
        UUID origen = comandos.getFirst().origenEventoId();
        Map<UserId, EmitirNotificacionCommand> porPersona = new LinkedHashMap<>();
        for (EmitirNotificacionCommand comando : comandos) {
            if (comando.tipo() != tipo || !Objects.equals(comando.origenEventoId(), origen)) {
                throw new IllegalArgumentException("Un aviso en lote lleva un solo tipo y un solo origen");
            }
            porPersona.putIfAbsent(comando.usuarioId(), comando);
        }
        if (!tipo.seEntregaConLasNotificacionesApagadas()) {
            ProcesosConInterruptor.posponerSiEstaApagada(interruptores, CLAVE_NOTIFICACIONES, "notifications.emitirEnLote");
        }
        List<EmitirNotificacionCommand> unicos = List.copyOf(porPersona.values());
        for (int desde = 0; desde < unicos.size(); desde += TAMANO_LOTE) {
            List<EmitirNotificacionCommand> lote = unicos.subList(desde, Math.min(desde + TAMANO_LOTE, unicos.size()));
            try {
                List<EmitirNotificacionCommand> guardados = guardarLote(lote, tipo);
                guardados.forEach(comando -> avisados.add(comando.usuarioId()));
                pushDelLoteDespuesDelCommit(guardados);
            } catch (RuntimeException e) {
                log.warn("[notifications.NotificacionService] el lote de {} avisos {} fallo ({}): se emite de a uno",
                        lote.size(), tipo, e.getMessage());
                avisados.addAll(deAUno(lote));
            }
        }
        return avisados;
    }

    /** Cuentas, preferencias y el INSERT del lote, en su propia transacción (como {@link #guardarIdempotente}). Devuelve los guardados. */
    private List<EmitirNotificacionCommand> guardarLote(List<EmitirNotificacionCommand> lote, TipoNotificacion tipo) {
        List<UserId> destinatarios = lote.stream().map(EmitirNotificacionCommand::usuarioId).toList();
        return transaccionPropia.execute(status -> {
            Map<UserId, UserSummary> cuentas = actorGuard.cuentas(destinatarios);
            Map<UserId, Boolean> preferencias = loadPreferenciasPort.habilitadasPara(destinatarios, tipo);
            List<Notificacion> nuevas = new ArrayList<>();
            for (EmitirNotificacionCommand comando : lote) {
                UserSummary cuenta = cuentas.get(comando.usuarioId());
                if (cuenta == null || cuenta.esCuentaDePrueba()
                        || !preferencias.getOrDefault(comando.usuarioId(), PreferenciaNotificacion.DEFAULT_HABILITADA)) {
                    continue;
                }
                nuevas.add(Notificacion.emitir(comando.usuarioId(), comando.tipo(), comando.titulo(), comando.cuerpo(),
                        comando.rutaApp(), comando.origenEventoId(), clock));
            }
            if (nuevas.isEmpty()) {
                return List.of();
            }
            Set<UserId> guardadas = saveNotificacionPort.guardarEnLote(nuevas);
            return lote.stream().filter(comando -> guardadas.contains(comando.usuarioId())).toList();
        });
    }

    /** El camino de antes para un lote que falló: cada destinatario por su cuenta, y uno que falla no deja sin aviso a los demás. */
    private Set<UserId> deAUno(List<EmitirNotificacionCommand> lote) {
        Set<UserId> avisados = new LinkedHashSet<>();
        for (EmitirNotificacionCommand comando : lote) {
            try {
                emitir(comando, EntregaPush.TODOS, null, null, ExtrasDelPush.NINGUNO)
                        .ifPresent(guardada -> avisados.add(comando.usuarioId()));
            } catch (RuntimeException e) {
                log.warn("[notifications.NotificacionService] no se pudo avisar a {} ({}): {}", comando.usuarioId(), comando.tipo(),
                        e.getMessage());
            }
        }
        return avisados;
    }

    /** {@link #pushDespuesDelCommit} de un lote: el push sale cuando cierra la transacción de quien llama, nunca dentro. */
    private void pushDelLoteDespuesDelCommit(List<EmitirNotificacionCommand> guardados) {
        if (guardados.isEmpty()) {
            return;
        }
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            intentarPushDelLote(guardados);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                intentarPushDelLote(guardados);
            }
        });
    }

    /**
     * {@link #intentarPush} de un lote: los tokens de todos en una lectura y, solo de quienes tienen alguno, el estado de la cuenta en otra
     * (E-38: la fila se acumula para cualquiera; la entrega, solo a una cuenta vigente). El envío sigue siendo uno por persona (cada una lleva
     * su título y su cuerpo), y uno que falla no corta a los demás.
     */
    private void intentarPushDelLote(List<EmitirNotificacionCommand> guardados) {
        try {
            Instant ahora = clock.now();
            Map<UserId, List<TokenPush>> tokensDeTodos = loadTokenPushPort.tokensDeVarios(
                    guardados.stream().map(EmitirNotificacionCommand::usuarioId).toList());
            Map<UserId, List<TokenPush>> conTokens = new LinkedHashMap<>();
            for (EmitirNotificacionCommand comando : guardados) {
                List<TokenPush> tokens = EntregaPush.TODOS.filtrar(tokensDeTodos.getOrDefault(comando.usuarioId(), List.of()), ahora);
                if (!tokens.isEmpty()) {
                    conTokens.put(comando.usuarioId(), tokens);
                }
            }
            if (conTokens.isEmpty()) {
                return;
            }
            Map<UserId, UserSummary> cuentas = actorGuard.cuentas(conTokens.keySet());
            for (EmitirNotificacionCommand comando : guardados) {
                List<TokenPush> tokens = conTokens.get(comando.usuarioId());
                if (tokens == null) {
                    continue;
                }
                UserSummary cuenta = cuentas.get(comando.usuarioId());
                if (cuenta == null || !cuenta.status().allowsAccess()) {
                    log.info("[notifications.NotificacionService] destinatario {} sin cuenta vigente: "
                            + "la notificacion {} queda en su bandeja, el push no sale", comando.usuarioId(), comando.tipo());
                    continue;
                }
                enviarPush(comando, tokens);
            }
        } catch (RuntimeException e) {
            log.warn("[notifications.NotificacionService] push best-effort del lote fallo para tipo {}: {}",
                    guardados.getFirst().tipo(), e.getMessage());
        }
    }

    private void enviarPush(EmitirNotificacionCommand comando, List<TokenPush> tokens) {
        try {
            MensajePush mensaje = new MensajePush(comando.tipo(), comando.titulo(), comando.cuerpo(), comando.rutaApp(),
                    null, null, ExtrasDelPush.NINGUNO.categoriaId(), ExtrasDelPush.NINGUNO.datos());
            procesarResultados(comando, pushPort.enviar(tokens, mensaje));
        } catch (RuntimeException e) {
            log.warn("[notifications.NotificacionService] push best-effort fallo para tipo {}: {}", comando.tipo(), e.getMessage());
        }
    }

    /**
     * Aisla el INSERT en su propia transaccion (ver javadoc de {@link #transaccionPropia}) para
     * poder atrapar la violacion de {@code notificaciones_origen_evento_uk} sin abortar la
     * transaccion de {@link #emitir}. Solo puede chocar cuando {@code origenEventoId} no es
     * null -- el indice es parcial (C-7/V16).
     *
     * <p><b>Se PREGUNTA antes de insertar (2026-09-14), y no solo se atrapa el choque.</b> El
     * resultado funcional era correcto -- nunca se duplico una fila -- pero el camino normal era
     * el ruidoso: Hibernate registra el error de SQL en WARN <i>antes</i> de que Spring lo
     * traduzca a {@link DataIntegrityViolationException} y este {@code catch} lo absorba. Con
     * {@code DespacharAvisosHabitoScheduler} corriendo cada 5 minutos sobre una ventana de aviso
     * que dura mas que eso, el mismo aviso se reintenta en cada vuelta y el log de produccion se
     * llenaba de
     * {@code duplicate key value violates unique constraint "notificaciones_origen_evento_uk"}
     * cada cinco minutos, por participante y por habito.
     *
     * <p>Se agrava con las antelaciones escritas a mano: una de "1 dia antes" mantiene esa ventana
     * abierta 24 h, o sea 288 vueltas del barrido con su WARN cada una.
     *
     * <p><b>La comprobacion no reemplaza al indice ni a este {@code catch}</b>: entre el SELECT y
     * el INSERT cabe otra transaccion. El indice sigue siendo la garantia real; esto solo saca el
     * caso normal del camino de la excepcion. Cuesta un SELECT por indice unico, que es lo mismo
     * que ya hacia el INSERT para descubrir el choque.
     */
    private Optional<Notificacion> guardarIdempotente(Notificacion notificacion) {
        if (loadNotificacionPort.existePorOrigen(notificacion.usuarioId(), notificacion.tipo(),
                notificacion.origenEventoId())) {
            return Optional.empty();
        }
        try {
            return Optional.of(transaccionPropia.execute(status -> saveNotificacionPort.guardar(notificacion)));
        } catch (DataIntegrityViolationException carreraConOtraInstancia) {
            // Ahora SI es una carrera de verdad y no el camino de todos los dias: dos instancias
            // procesando el mismo evento a la vez. Sigue sin duplicar nada.
            return Optional.empty();
        }
    }

    /** Best-effort, nunca tumba la emision: el registro en la bandeja (arriba) es el contrato
     * real, el push es un empujon adicional (mismo criterio "fire-and-forget" que el repo viejo
     * aplicaba a Expo — `chat/repository.ts:sendExpoPushNotifications` no propaga sus fallos).
     *
     * <p>Lo que SI cambia respecto de "fire and forget": ahora se mira el resultado. Un token que
     * el proveedor declara muerto se desactiva —reintentarlo es tirar trabajo para siempre— y un
     * fallo temporal queda registrado para que soporte pueda verlo. La entrega sigue sin
     * garantizarse; lo que ya no se acepta es no enterarse (plan.md §9). */
    /**
     * El push sale DESPUÉS de que esta transacción cierre, no dentro.
     *
     * <p>El envío es una llamada HTTP a un proveedor externo, con su timeout y ahora también con
     * reintentos ({@code DespachadorPush}). Hacerla dentro de la transacción retiene una conexión
     * del pool todo ese rato — y bajo un pico del proveedor, tantas conexiones como avisos haya
     * en vuelo. El pool se agota por una notificación, que es lo menos crítico del sistema.
     *
     * <p>La fila no depende de esto: {@link #guardarIdempotente} ya la confirmó en su propia
     * transacción, así que mover el push más tarde no puede dejar una notificación sin guardar.
     *
     * <p>Si no hay transacción activa —una llamada directa en una prueba— se envía en el momento.
     * Registrar la sincronización sin transacción lanza, y perder el push por eso sería peor.
     */
    private void pushDespuesDelCommit(EmitirNotificacionCommand command, EntregaPush entregaPush,
                                      MensajePush mensaje) {
        if (entregaPush == EntregaPush.NINGUNO) {
            // D-184: solo bandeja. Ni se consultan los tokens.
            return;
        }
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            intentarPush(command, entregaPush, mensaje);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                intentarPush(command, entregaPush, mensaje);
            }
        });
    }

    /**
     * <b>La fila se acumula para cualquiera; la ENTREGA no.</b> Es la mitad de E-38 que faltaba
     * separar: guardar la notificacion de un suspendido es correcto (la junta hasta que vuelva),
     * pero empujarla a su telefono es entregarle contenido con la cuenta ya revocada. Suspender
     * corta TODAS las sesiones en el acto (docs/MODULO_AUTH.md §7.4) y {@link #listar} le devuelve
     * 403 a esa misma fila; el push salia igual, y el aviso de acompañamiento lleva el nombre del
     * aprendiz y su incumplimiento — datos de OTRA persona.
     *
     * <p>Este es el unico punto del sistema por donde sale un push ({@code PushPort.enviar} tiene
     * un solo llamador), asi que la regla puesta aca cubre tambien a los listeners que se escriban
     * despues, y a las cuentas que ya estaban suspendidas cuando esto se desplego.
     *
     * <p>El orden importa: si no hay tokens no hay nada que entregar, y preguntar por el estado de
     * un destinatario al que igual no le ibamos a mandar nada seria una consulta por emision para
     * nada — la enorme mayoria de las emisiones son de gente sin push registrado.
     * {@code DespachadorPush.enviar} ya devolvia lista vacia para una lista vacia, asi que cortar
     * antes no cambia el resultado.
     */
    private void intentarPush(EmitirNotificacionCommand command, EntregaPush entregaPush, MensajePush mensaje) {
        try {
            var tokens = entregaPush.filtrar(loadTokenPushPort.tokensDe(command.usuarioId()), clock.now());
            if (tokens.isEmpty()) {
                return;
            }
            if (!actorGuard.puedeRecibirEntregas(command.usuarioId())) {
                log.info("[notifications.NotificacionService] destinatario {} sin cuenta vigente: "
                        + "la notificacion {} queda en su bandeja, el push no sale",
                        command.usuarioId(), command.tipo());
                return;
            }
            List<ResultadoEnvioPush> resultados = pushPort.enviar(tokens, mensaje);
            procesarResultados(command, resultados);
        } catch (RuntimeException e) {
            log.warn("[notifications.NotificacionService] push best-effort fallo para tipo {}: {}", command.tipo(),
                    e.getMessage());
        }
    }

    private void procesarResultados(EmitirNotificacionCommand command, List<ResultadoEnvioPush> resultados) {
        for (ResultadoEnvioPush resultado : resultados) {
            switch (resultado.estado()) {
                case TOKEN_INVALIDO -> {
                    log.info("[notifications.NotificacionService] token {} desactivado: {}",
                            resultado.tokenId(), resultado.detalle());
                    desactivarTokenPushPort.desactivar(resultado.tokenId());
                }
                case FALLO_TEMPORAL -> log.warn(
                        "[notifications.NotificacionService] fallo temporal enviando {} al token {}: {}",
                        command.tipo(), resultado.tokenId(), resultado.detalle());
                case SIN_TRANSPORTE -> log.warn(
                        "[notifications.NotificacionService] sin transporte para el token {}: {}",
                        resultado.tokenId(), resultado.detalle());
                case ENTREGADO -> { }
            }
        }
    }

    @Override
    public List<Notificacion> listar(UserId actorId) {
        actorGuard.requireActivo(actorId);
        Instant desde = clock.now().minus(Notificacion.RETENCION_DIAS, ChronoUnit.DAYS);
        return loadNotificacionPort.bandeja(actorId, desde, Notificacion.LIMITE_BANDEJA);
    }

    @Override
    @Transactional
    public ResultadoLectura marcarLeida(UserId actorId, Long notificacionId) {
        actorGuard.requireActivo(actorId);
        Instant ahora = clock.now();
        int actualizadas = saveNotificacionPort.marcarLeida(notificacionId, actorId, ahora);
        if (actualizadas == 0 && !loadNotificacionPort.existeDe(notificacionId, actorId)) {
            throw new NoSuchElementException("Notificación no encontrada");
        }
        // O bien se actualizo ahora, o ya estaba leida (idempotente) — en ambos casos, exito.
        return new ResultadoLectura(notificacionId, ahora);
    }

    @Override
    @Transactional
    public int marcarTodas(UserId actorId) {
        actorGuard.requireActivo(actorId);
        return saveNotificacionPort.marcarTodasLeidas(actorId, clock.now());
    }

    /** Sin guard de actor, como {@link #emitir}: lo llama un oyente de eventos sobre un destinatario. */
    @Override
    @Transactional
    public int superarAnteriores(UserId usuarioId, TipoNotificacion tipo, String rutaApp, String cuerpoComo,
                                 Long idVigente) {
        return saveNotificacionPort.marcarSuperadas(usuarioId, tipo, rutaApp, cuerpoComo, idVigente, clock.now());
    }
}
