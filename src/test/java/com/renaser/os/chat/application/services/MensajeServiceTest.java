package com.renaser.os.chat.application.services;

import com.renaser.os.chat.application.ports.in.mensaje.EnviarMensajeUseCase.EnviarMensajeCommand;
import com.renaser.os.chat.application.ports.in.mensaje.EnviarMensajeUseCase.OrigenMedia;
import com.renaser.os.chat.application.ports.in.mensaje.SolicitarUrlSubidaMediaChatUseCase.SolicitarUrlSubidaMediaChatCommand;
import com.renaser.os.chat.application.ports.out.conversacion.LoadConversacionPort;
import com.renaser.os.chat.application.ports.out.mensaje.LoadMensajePort;
import com.renaser.os.chat.application.ports.out.mensaje.PublicarMensajeFanoutPort;
import com.renaser.os.chat.application.ports.out.mensaje.SaveMensajePort;
import com.renaser.os.chat.application.ports.out.participante.EsParticipantePort;
import com.renaser.os.chat.application.ports.out.participante.PertenenciaVigentePort;
import com.renaser.os.chat.application.ports.out.participante.MarcarLeidoPort;
import com.renaser.os.chat.domain.model.conversacion.Conversacion;
import com.renaser.os.chat.domain.model.conversacion.ConversacionId;
import com.renaser.os.chat.domain.model.mensaje.Cita;
import com.renaser.os.chat.domain.model.mensaje.ConfirmacionDeLectura;
import com.renaser.os.chat.domain.model.mensaje.ContenidoDelPrograma;
import com.renaser.os.chat.domain.model.mensaje.Mensaje;
import com.renaser.os.chat.domain.model.mensaje.MensajeId;
import com.renaser.os.chat.domain.model.mensaje.TipoMensaje;
import com.renaser.os.shared.application.ports.out.AlmacenamientoPort;
import com.renaser.os.shared.domain.Clock;
import com.renaser.os.shared.domain.FixedClock;
import com.renaser.os.shared.domain.IdGenerator;
import com.renaser.os.shared.domain.NotAuthorizedException;
import com.renaser.os.shared.domain.UserId;
import com.renaser.os.users.api.UserRole;
import com.renaser.os.users.api.UserStatus;
import com.renaser.os.users.api.UserSummary;
import com.renaser.os.users.api.UserSummaryFinder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MensajeServiceTest {

    private static final FixedClock CLOCK = FixedClock.at(Instant.parse("2026-08-25T10:00:00Z"));
    /** Identidad fija: con el id entrando por el puerto IdGenerator, escribir() ya no lo sortea. */
    private static final UUID ID_GENERADO = UUID.fromString("00000000-0000-4000-8000-000000000001");

    @Mock
    private LoadConversacionPort loadConversacionPort;
    @Mock
    private EsParticipantePort esParticipantePort;

    /**
     * Las conversaciones de grupo revalidan la pertenencia contra `community` en vez de confiar en
     * la proyeccion. Estas pruebas trabajan con DIRECTAS y GLOBAL, que no pasan por ahi, asi que
     * el doble no necesita comportamiento — pero tiene que existir.
     */
    @Mock
    private PertenenciaVigentePort pertenenciaVigentePort;
    @Mock
    private MarcarLeidoPort marcarLeidoPort;
    @Mock
    private SaveMensajePort saveMensajePort;
    @Mock
    private LoadMensajePort loadMensajePort;
    @Mock
    private PublicarMensajeFanoutPort publicarMensajeFanoutPort;
    @Mock
    private UserSummaryFinder userSummaryFinder;
    @Mock
    private AlmacenamientoPort almacenamientoPort;
    @Mock
    private IdGenerator idGenerator;

    private MensajeService service;

    private final UserId activo = UserId.of(UUID.randomUUID());
    private final UserId suspendido = UserId.of(UUID.randomUUID());
    private final ConversacionId conversacionId = ConversacionId.of(UUID.randomUUID());

    /** Los mensajes de fixture llevan cada uno su id: la factoria ya no lo sortea. */
    private static MensajeId nuevoMensajeId() {
        return MensajeId.of(UUID.randomUUID());
    }

    @BeforeEach
    void setUp() {
        // Foco 10 (E-711): el alta usa guardarNuevo; su cuerpo por defecto delega en save, así que lo de abajo sigue valiendo.
        lenient().doCallRealMethod().when(saveMensajePort).guardarNuevo(any());
        service = servicioCon(CLOCK);
        lenient().when(idGenerator.newId()).thenReturn(ID_GENERADO);
        lenient().when(userSummaryFinder.findById(activo)).thenReturn(
                Optional.of(new UserSummary(activo, "Activo", null, UserRole.TRAINEE, UserStatus.ACTIVE)));
        lenient().when(userSummaryFinder.findById(suspendido)).thenReturn(
                Optional.of(new UserSummary(suspendido, "Suspendido", null, UserRole.TRAINEE, UserStatus.SUSPENDED)));
        lenient().when(loadConversacionPort.porId(conversacionId))
                .thenReturn(Optional.of(Conversacion.crearGlobal(conversacionId, CLOCK.now())));
        lenient().when(saveMensajePort.save(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    /** La lectura no se prueba acá (ver {@code MarcaDeLeidoEnElListadoTest}): la comunidad no la tiene. */
    private MensajeService servicioCon(Clock reloj) {
        return servicioCon(reloj, com.renaser.os.shared.application.ports.out.ModeracionDeParticipacionPort.SIN_MODERACION);
    }

    private MensajeService servicioCon(Clock reloj, com.renaser.os.shared.application.ports.out.ModeracionDeParticipacionPort moderacion) {
        return new MensajeService(loadConversacionPort, esParticipantePort, new AccesoAChatsDeGrupo(pertenenciaVigentePort, org.mockito.Mockito.mock(com.renaser.os.chat.application.ports.out.participante.GruposEnCursoPort.class), userSummaryFinder),
                marcarLeidoPort, saveMensajePort, loadMensajePort, publicarMensajeFanoutPort, userSummaryFinder,
                almacenamientoPort, conversacion -> ConfirmacionDeLectura.sinDobleMarca(), reloj, idGenerator, publicados::add, metricas, new com.renaser.os.chat.application.services.InterruptoresDelChat(new com.renaser.os.shared.infrastructure.interruptores.TodoPrendido(), org.mockito.Mockito.mock(com.renaser.os.chat.application.ports.out.conversacion.LoadConversacionPort.class)), new com.renaser.os.chat.application.services.VisibilidadPermisiva(), moderacion);
    }

    /** D-221: lo que se publicó para el aviso push. */
    private final java.util.List<Object> publicados = new java.util.ArrayList<>();
    /** D-237: lo que el servicio conto para los paneles de Grafana. */
    private final MetricasDelChatEnMemoria metricas = new MetricasDelChatEnMemoria();

    @Test
    @org.junit.jupiter.api.DisplayName("D-221: guardar un mensaje publica el aviso de mensaje nuevo; uno rechazado, no")
    void enviarPublicaElAviso() {
        when(esParticipantePort.esParticipante(conversacionId, activo)).thenReturn(true);

        Mensaje guardado = service.enviar(comandoDeTexto(activo)).mensaje();

        assertThat(publicados).containsExactly(new com.renaser.os.chat.api.MensajeDeChatGuardadoEvent(
                guardado.id().value(), conversacionId.value()));
        publicados.clear();
        assertThatThrownBy(() -> service.enviar(comandoDeTexto(suspendido))).isInstanceOf(NotAuthorizedException.class);
        assertThat(publicados).isEmpty();
    }

    private EnviarMensajeCommand comandoDeTexto(UserId actorId) {
        return new EnviarMensajeCommand(actorId, conversacionId, TipoMensaje.TEXTO, "hola", null, null, null, null,
                null, null, OrigenMedia.CLIENTE);
    }

    @Test
    void enviarRechazaAQuienNoEsParticipante() {
        when(esParticipantePort.esParticipante(conversacionId, activo)).thenReturn(false);

        assertThatThrownBy(() -> service.enviar(comandoDeTexto(activo))).isInstanceOf(NotAuthorizedException.class);

        verify(saveMensajePort, never()).save(any());
    }

    @Test
    void enviarRechazaAUnActorSuspendido() {
        assertThatThrownBy(() -> service.enviar(comandoDeTexto(suspendido)))
                .isInstanceOf(NotAuthorizedException.class);

        verify(saveMensajePort, never()).save(any());
    }

    @Test
    void enviarGuardaElMensajeYMarcaLeidoAlEmisor() {
        when(esParticipantePort.esParticipante(conversacionId, activo)).thenReturn(true);

        Mensaje enviado = service.enviar(comandoDeTexto(activo)).mensaje();

        assertThat(enviado.id()).isEqualTo(MensajeId.of(ID_GENERADO));
        assertThat(enviado.texto()).isEqualTo("hola");
        verify(saveMensajePort).save(any());
        verify(marcarLeidoPort).marcarLeido(conversacionId, activo, CLOCK.now());
    }

    /**
     * E-344: {@code Instant.now()} trae nanosegundos y {@code timestamptz} guarda microsegundos. La
     * respuesta de enviar decía un {@code createdAt} que no era el guardado, y la app lo compara con la
     * marca de lectura (D-208): si la base redondeaba hacia abajo, el mensaje quedaba en ✓ aunque todos
     * lo hubieran leído. Contra el código viejo, el mensaje y la marca del emisor salían con los
     * nanosegundos.
     */
    @Test
    @DisplayName("E-344: el mensaje y la marca de leído del emisor van en microsegundos, lo que guarda la base")
    void enviarGuardaElInstanteEnMicrosegundos() {
        Instant conNanos = Instant.parse("2026-09-27T17:00:26.869554501Z");
        Instant enMicros = Instant.parse("2026-09-27T17:00:26.869554Z");
        when(esParticipantePort.esParticipante(conversacionId, activo)).thenReturn(true);

        Mensaje enviado = servicioCon(FixedClock.at(conNanos)).enviar(comandoDeTexto(activo)).mensaje();

        assertThat(enviado.creadoEn()).isEqualTo(enMicros);
        verify(marcarLeidoPort).marcarLeido(conversacionId, activo, enMicros);
    }

    @Test
    void enviarPublicaElFanoutDespuesDeGuardar() {
        when(esParticipantePort.esParticipante(conversacionId, activo)).thenReturn(true);

        service.enviar(comandoDeTexto(activo));

        // Sin transaccion Spring activa en el test (unit puro): el fanout se dispara
        // sincrono, tras el save — nunca antes.
        verify(publicarMensajeFanoutPort).publicar(any());
    }

    // spec 061 FR-021: el empuje en vivo de un grupo no cambia con los bloqueos (las apps instaladas no conocen campos nuevos y un empuje distinto delataría el bloqueo)
    @Test
    @DisplayName("el empuje en vivo de un grupo es el mismo mensaje con y sin bloqueos: nada de texto vacío ni campos nuevos")
    void elEmpujeDeUnGrupoNoCambiaConBloqueos() {
        UserId quienBloqueo = UserId.of(UUID.randomUUID());
        when(esParticipantePort.esParticipante(any(), any())).thenReturn(true);
        var conBloqueo = new com.renaser.os.shared.application.ports.out.ModeracionDeParticipacionPort() {
            @Override
            public java.util.Set<UserId> queBloquearonA(UserId persona) {
                return java.util.Set.of(quienBloqueo);
            }
        };

        servicioCon(CLOCK, conBloqueo).enviar(comandoDeTexto(activo));
        servicioCon(CLOCK, com.renaser.os.shared.application.ports.out.ModeracionDeParticipacionPort.SIN_MODERACION).enviar(comandoDeTexto(activo));

        var empujados = org.mockito.ArgumentCaptor.forClass(Mensaje.class);
        verify(publicarMensajeFanoutPort, org.mockito.Mockito.times(2)).publicar(empujados.capture());
        Mensaje conBloqueos = empujados.getAllValues().get(0);
        Mensaje sinBloqueos = empujados.getAllValues().get(1);
        assertThat(conBloqueos.texto()).isEqualTo("hola").isEqualTo(sinBloqueos.texto());
        assertThat(conBloqueos.tipo()).isEqualTo(sinBloqueos.tipo());
        assertThat(conBloqueos.mediaRuta()).isEqualTo(sinBloqueos.mediaRuta());
    }

    // ─── De donde puede venir la media de un mensaje ──────────────────────────────────────

    /**
     * Las dos direcciones del arreglo del 2026-09-21 viven en este bloque, y la de abajo —
     * compartir SIGUE funcionando— es la que importa tanto como la de arriba: el guard viejo
     * aceptaba el prefijo `muro/` de forma incondicional justamente para no romper compartir, asi
     * que un arreglo que se limite a prohibir ese prefijo pasa las pruebas de rechazo y rompe la
     * funcion. Lo que separa un caso del otro no es la clave, que es identica, sino
     * {@link OrigenMedia}.
     */
    private EnviarMensajeCommand comandoConMedia(String ruta, OrigenMedia origen) {
        return new EnviarMensajeCommand(activo, conversacionId, TipoMensaje.IMAGEN, null,
                Mensaje.BUCKET_DEFAULT, ruta, "image/jpeg", null, null, null, origen);
    }

    /**
     * El hallazgo, tal cual: el atacante saca la clave del feed —{@code GET /api/v1/wall} devuelve
     * la URL prefirmada entera y la clave viaja en su camino— y la pega en un POST armado a mano.
     * Si esto se guarda, {@code urlDeLectura} vuelve a firmarla en CADA listado y para CADA
     * participante, tambien despues de que el autor la borre (que solo la oculta).
     */
    @Test
    void enviarRechazaLaClaveDeUnaPublicacionDelMuroPegadaAMano() {
        when(esParticipantePort.esParticipante(conversacionId, activo)).thenReturn(true);
        String claveAjena = "muro/fotos/" + UUID.randomUUID() + "/" + UUID.randomUUID();

        assertThatThrownBy(() -> service.enviar(comandoConMedia(claveAjena, OrigenMedia.CLIENTE)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("tiene que ser de esta conversacion");

        verify(saveMensajePort, never()).save(any());
    }

    /**
     * La regresion del arreglo del 2026-09-18, que hasta hoy no tenia prueba ninguna: con UN SOLO
     * bucket fisico, la firma del Pacto de Sangre de otra persona es una clave predecible.
     */
    @Test
    void enviarRechazaLaClaveDeOtroModulo() {
        when(esParticipantePort.esParticipante(conversacionId, activo)).thenReturn(true);
        String firmaAjena = "firmas/" + UUID.randomUUID() + "/fase_2.svg";

        assertThatThrownBy(() -> service.enviar(comandoConMedia(firmaAjena, OrigenMedia.CLIENTE)))
                .isInstanceOf(IllegalArgumentException.class);

        verify(saveMensajePort, never()).save(any());
    }

    @Test
    void enviarRechazaLaMediaDeOtraConversacion() {
        when(esParticipantePort.esParticipante(conversacionId, activo)).thenReturn(true);
        String deOtroChat = "chat/" + UUID.randomUUID() + "/fotos/" + UUID.randomUUID();

        assertThatThrownBy(() -> service.enviar(comandoConMedia(deOtroChat, OrigenMedia.CLIENTE)))
                .isInstanceOf(IllegalArgumentException.class);

        verify(saveMensajePort, never()).save(any());
    }

    @Test
    void enviarAceptaLaMediaSubidaAEstaConversacion() {
        when(esParticipantePort.esParticipante(conversacionId, activo)).thenReturn(true);
        String propia = "chat/" + conversacionId.value() + "/fotos/" + UUID.randomUUID();

        Mensaje enviado = service.enviar(comandoConMedia(propia, OrigenMedia.CLIENTE)).mensaje();

        assertThat(enviado.mediaRuta()).isEqualTo(propia);
        verify(saveMensajePort).save(any());
        assertThat(metricas.mediaEnviada).containsExactly(enviado.tipo());
    }

    /**
     * La direccion que evita romper la funcion: la MISMA clave que se rechaza mas arriba pasa
     * cuando la derivo el servidor. Compartir referencia el objeto del Muro en vez de copiarlo, y
     * esa referencia tiene que seguir entrando.
     */
    @Test
    void enviarAceptaLaRutaDelMuroQueDerivoElServidorAlCompartir() {
        when(esParticipantePort.esParticipante(conversacionId, activo)).thenReturn(true);
        String portada = "muro/fotos/" + UUID.randomUUID() + "/" + UUID.randomUUID();

        Mensaje enviado = service.enviar(comandoConMedia(portada, OrigenMedia.MURO_COMPARTIDO)).mensaje();

        assertThat(enviado.mediaRuta()).isEqualTo(portada);
        verify(saveMensajePort).save(any());
        // D-237: compartir del Muro no es una subida; no se cuenta como media enviada.
        assertThat(metricas.mediaEnviada).isEmpty();
    }

    /**
     * Una publicacion creada por `rocks` al completar una Roca con {@code publishedToWall=true}
     * guarda su media bajo {@code rocas/<autorId>/<rocaId>}, no bajo {@code muro/}
     * ({@code PublicacionMuroService.exigirRutaDelAutor}). Compartirla al chat estaba ROTA desde el
     * 2026-09-18, porque el guard viejo solo conocia los prefijos {@code chat/} y {@code muro/} y
     * reventaba con 400. Mirar el origen en vez del prefijo la arregla de paso, y esta prueba es
     * la que impide que alguien "endurezca" el guard volviendo a exigir {@code muro/}.
     */
    @Test
    void enviarAceptaLaPortadaDeUnaPublicacionCreadaDesdeUnaRoca() {
        when(esParticipantePort.esParticipante(conversacionId, activo)).thenReturn(true);
        String evidencia = "rocas/" + UUID.randomUUID() + "/" + UUID.randomUUID();

        Mensaje enviado = service.enviar(comandoConMedia(evidencia, OrigenMedia.MURO_COMPARTIDO)).mensaje();

        assertThat(enviado.mediaRuta()).isEqualTo(evidencia);
        verify(saveMensajePort).save(any());
    }

    // ─── URL de subida de media (fotos y audios de chat) ──────────────────────────────────

    private SolicitarUrlSubidaMediaChatCommand comandoDeSubida(UserId actorId, String tipoContenido) {
        return new SolicitarUrlSubidaMediaChatCommand(actorId, conversacionId, tipoContenido);
    }

    @Test
    void solicitarUrlDeSubidaRechazaAQuienNoEsParticipante() {
        when(esParticipantePort.esParticipante(conversacionId, activo)).thenReturn(false);

        assertThatThrownBy(() -> service.solicitarUrl(comandoDeSubida(activo, "image/jpeg")))
                .isInstanceOf(NotAuthorizedException.class);

        // Lo que se protege no es solo la respuesta: es que no se llegue a firmar nada.
        verify(almacenamientoPort, never()).firmarSubida(any(), any(), any());
    }

    @Test
    void solicitarUrlDeSubidaRechazaAUnActorSuspendido() {
        assertThatThrownBy(() -> service.solicitarUrl(comandoDeSubida(suspendido, "image/jpeg")))
                .isInstanceOf(NotAuthorizedException.class);

        verify(almacenamientoPort, never()).firmarSubida(any(), any(), any());
    }

    @Test
    void solicitarUrlDeSubidaDeFotoFirmaBajoElPrefijoDeLaConversacion() {
        when(esParticipantePort.esParticipante(conversacionId, activo)).thenReturn(true);
        when(almacenamientoPort.firmarSubida(any(), any(), any())).thenReturn(URI.create("https://s3/foto"));

        var url = service.solicitarUrl(comandoDeSubida(activo, "image/jpeg"));

        assertThat(url.bucket()).isEqualTo(Mensaje.BUCKET_DEFAULT);
        assertThat(url.ruta()).startsWith("chat/" + conversacionId.value() + "/fotos/");
        assertThat(url.url()).isEqualTo(URI.create("https://s3/foto"));
        assertThat(metricas.subidasSolicitadas).containsExactly(com.renaser.os.chat.domain.model.mensaje.TipoMensaje.IMAGEN);
    }

    @Test
    void solicitarUrlDeSubidaDeAudioUsaSuPropioPrefijo() {
        when(esParticipantePort.esParticipante(conversacionId, activo)).thenReturn(true);
        when(almacenamientoPort.firmarSubida(any(), any(), any())).thenReturn(URI.create("https://s3/audio"));

        var url = service.solicitarUrl(comandoDeSubida(activo, "audio/m4a"));

        assertThat(url.ruta()).startsWith("chat/" + conversacionId.value() + "/audios/");
        assertThat(metricas.subidasSolicitadas).containsExactly(com.renaser.os.chat.domain.model.mensaje.TipoMensaje.AUDIO);
    }

    @Test
    void solicitarUrlDeSubidaDaUnaRutaDistintaCadaVez() {
        when(esParticipantePort.esParticipante(conversacionId, activo)).thenReturn(true);
        when(almacenamientoPort.firmarSubida(any(), any(), any())).thenReturn(URI.create("https://s3/x"));

        // Dos fotos seguidas en el mismo chat no pueden pisarse la una a la otra en el bucket.
        var primera = service.solicitarUrl(comandoDeSubida(activo, "image/jpeg"));
        var segunda = service.solicitarUrl(comandoDeSubida(activo, "image/jpeg"));

        assertThat(primera.ruta()).isNotEqualTo(segunda.ruta());
    }

    @Test
    void solicitarUrlDeSubidaRechazaUnTipoDeContenidoQueElMensajeNoPodriaLlevar() {
        when(esParticipantePort.esParticipante(conversacionId, activo)).thenReturn(true);

        // Si se firmara, el archivo quedaria huerfano en el bucket: el mensaje nunca podria
        // referenciarlo porque `TipoMensaje` no tiene un valor para el.
        assertThatThrownBy(() -> service.solicitarUrl(comandoDeSubida(activo, "application/pdf")))
                .isInstanceOf(IllegalArgumentException.class);

        verify(almacenamientoPort, never()).firmarSubida(any(), any(), any());
        assertThat(metricas.subidasSolicitadas).isEmpty();
    }

    @Test
    void listarRechazaAQuienNoEsParticipante() {
        when(esParticipantePort.esParticipante(conversacionId, activo)).thenReturn(false);

        assertThatThrownBy(() -> service.listar(activo, conversacionId, null, 30))
                .isInstanceOf(NotAuthorizedException.class);
    }

    @Test
    void listarRechazaAUnActorSuspendido() {
        assertThatThrownBy(() -> service.listar(suspendido, conversacionId, null, 30))
                .isInstanceOf(NotAuthorizedException.class);
    }

    @Test
    void listarIndicaHayMasCuandoLaPaginaExcedeElLimite() {
        when(esParticipantePort.esParticipante(conversacionId, activo)).thenReturn(true);
        Mensaje m1 = Mensaje.escribir(nuevoMensajeId(), conversacionId, activo, TipoMensaje.TEXTO, "1", null, null,
                null, null, null, null, CLOCK.now());
        Mensaje m2 = Mensaje.escribir(nuevoMensajeId(), conversacionId, activo, TipoMensaje.TEXTO, "2", null, null,
                null, null, null, null, CLOCK.now());
        when(loadMensajePort.pagina(conversacionId, null, 2)).thenReturn(java.util.List.of(m1, m2));

        var pagina = service.listar(activo, conversacionId, null, 1);

        assertThat(pagina.mensajes()).hasSize(1);
        assertThat(pagina.hayMas()).isTrue();
        assertThat(pagina.siguienteCursor()).isEqualTo(m1.creadoEn());
    }

    @Test
    void listarResuelveNombreYAvatarDelEmisorEnUnaSolaConsultaALaPagina() {
        when(esParticipantePort.esParticipante(conversacionId, activo)).thenReturn(true);
        Mensaje m1 = Mensaje.escribir(nuevoMensajeId(), conversacionId, activo, TipoMensaje.TEXTO, "1", null, null,
                null, null, null, null, CLOCK.now());
        Mensaje m2 = Mensaje.escribir(nuevoMensajeId(), conversacionId, activo, TipoMensaje.TEXTO, "2", null, null,
                null, null, null, null, CLOCK.now());
        when(loadMensajePort.pagina(conversacionId, null, 31)).thenReturn(List.of(m1, m2));
        when(userSummaryFinder.findByIds(any())).thenReturn(
                Map.of(activo, new UserSummary(activo, "Activo", "http://avatar", UserRole.TRAINEE,
                        UserStatus.ACTIVE)));

        var pagina = service.listar(activo, conversacionId, null, 30);

        assertThat(pagina.mensajes()).hasSize(2);
        assertThat(pagina.mensajes().get(0).nombreEmisor()).isEqualTo("Activo");
        assertThat(pagina.mensajes().get(0).avatarEmisor()).isEqualTo("http://avatar");
        // Nunca N+1: UNA sola llamada en lote a users.api para toda la pagina, sin
        // importar cuantos mensajes tenga.
        verify(userSummaryFinder, times(1)).findByIds(any());
    }

    @Test
    void listarResuelvePreviewDeRespuestaTruncadoYNombreDelEmisorOriginal() {
        UserId otroActivo = UserId.of(UUID.randomUUID());
        lenient().when(userSummaryFinder.findById(otroActivo)).thenReturn(
                Optional.of(new UserSummary(otroActivo, "Otro", null, UserRole.TRAINEE, UserStatus.ACTIVE)));
        when(esParticipantePort.esParticipante(conversacionId, activo)).thenReturn(true);

        String textoLargo = "x".repeat(200);
        Mensaje original = Mensaje.escribir(nuevoMensajeId(), conversacionId, otroActivo, TipoMensaje.TEXTO,
                textoLargo, null, null, null, null, null, null, CLOCK.now());
        Mensaje respuesta = Mensaje.escribir(nuevoMensajeId(), conversacionId, activo, TipoMensaje.TEXTO,
                "respondo", null, null, null, null, null, Cita.aResponder(original.id(), Optional.of(original),
                        conversacionId), CLOCK.now());

        when(loadMensajePort.pagina(conversacionId, null, 31)).thenReturn(List.of(respuesta));
        when(loadMensajePort.porIds(List.of(original.id()))).thenReturn(Map.of(original.id(), original));
        when(userSummaryFinder.findByIds(any())).thenReturn(Map.of(
                activo, new UserSummary(activo, "Activo", null, UserRole.TRAINEE, UserStatus.ACTIVE),
                otroActivo, new UserSummary(otroActivo, "Otro", null, UserRole.TRAINEE, UserStatus.ACTIVE)));

        var pagina = service.listar(activo, conversacionId, null, 30);

        var preview = pagina.mensajes().get(0).respuestaPreview();
        assertThat(preview).isNotNull();
        assertThat(preview.nombreEmisor()).isEqualTo("Otro");
        assertThat(preview.previewTexto()).hasSize(81); // 80 caracteres + el "…" de corte
        assertThat(preview.previewTexto()).endsWith("…");
        // Nunca N+1: una sola consulta en lote para resolver los mensajes originales
        // citados por toda la pagina, sin importar cuantas respuestas tenga.
        verify(loadMensajePort, times(1)).porIds(any());
    }

    @Test
    void listarNoConsultaMensajesOriginalesSiNingunoResponde() {
        when(esParticipantePort.esParticipante(conversacionId, activo)).thenReturn(true);
        Mensaje m1 = Mensaje.escribir(nuevoMensajeId(), conversacionId, activo, TipoMensaje.TEXTO, "1", null, null,
                null, null, null, null, CLOCK.now());
        when(loadMensajePort.pagina(conversacionId, null, 31)).thenReturn(List.of(m1));

        var pagina = service.listar(activo, conversacionId, null, 30);

        assertThat(pagina.mensajes().get(0).respuestaPreview()).isNull();
        verify(loadMensajePort, never()).porIds(any());
    }

    /**
     * D-199: un mensaje del programa lo firma «Formación Renaser», sin avatar, aunque en emisor_id
     * esté guardada la persona a quien se refiere (acá, quien lo mira). Ni siquiera se la busca.
     */
    @Test
    void listarFirmaComoElProgramaLosMensajesDeSistemaSinBuscarALaPersonaGuardada() {
        when(esParticipantePort.esParticipante(conversacionId, activo)).thenReturn(true);
        Mensaje delPrograma = Mensaje.delPrograma(nuevoMensajeId(), conversacionId, activo,
                ContenidoDelPrograma.texto("Te damos la bienvenida"), CLOCK.now());
        when(loadMensajePort.pagina(conversacionId, null, 31)).thenReturn(List.of(delPrograma));

        var pagina = service.listar(activo, conversacionId, null, 30);

        assertThat(pagina.mensajes().get(0).nombreEmisor()).isEqualTo("Formación Renaser");
        assertThat(pagina.mensajes().get(0).avatarEmisor()).isNull();
        verify(userSummaryFinder).findByIds(java.util.Set.of());
    }

    @Test
    void listarFirmaComoElProgramaElPreviewDeUnaRespuestaAUnMensajeDeSistema() {
        when(esParticipantePort.esParticipante(conversacionId, activo)).thenReturn(true);
        Mensaje delPrograma = Mensaje.delPrograma(nuevoMensajeId(), conversacionId, activo,
                ContenidoDelPrograma.texto("Te damos la bienvenida"), CLOCK.now());
        Mensaje respuesta = Mensaje.escribir(nuevoMensajeId(), conversacionId, activo, TipoMensaje.TEXTO,
                "¡Gracias!", null, null, null, null, null, Cita.aResponder(delPrograma.id(), Optional.of(delPrograma),
                        conversacionId), CLOCK.now());
        when(loadMensajePort.pagina(conversacionId, null, 31)).thenReturn(List.of(respuesta));
        when(loadMensajePort.porIds(List.of(delPrograma.id()))).thenReturn(Map.of(delPrograma.id(), delPrograma));
        when(userSummaryFinder.findByIds(any())).thenReturn(Map.of(
                activo, new UserSummary(activo, "Activo", null, UserRole.TRAINEE, UserStatus.ACTIVE)));

        var pagina = service.listar(activo, conversacionId, null, 30);

        assertThat(pagina.mensajes().get(0).nombreEmisor()).isEqualTo("Activo");
        assertThat(pagina.mensajes().get(0).respuestaPreview().nombreEmisor()).isEqualTo("Formación Renaser");
    }
}
