package com.renaser.os.chat.application.services;

import com.renaser.os.chat.application.ports.in.conversacion.CrearConversacionDirectaUseCase.CrearConversacionDirectaCommand;
import com.renaser.os.chat.application.ports.in.conversacion.ListarConversacionesUseCase.ConversacionResumen;
import com.renaser.os.chat.application.ports.in.conversacion.MarcarLeidoUseCase.MarcarLeidoCommand;
import com.renaser.os.chat.application.ports.in.conversacion.RenombrarConversacionGlobalUseCase.RenombrarConversacionGlobalCommand;
import com.renaser.os.chat.application.ports.in.lectura.AnunciarLecturaUseCase;
import com.renaser.os.chat.application.ports.out.conversacion.LoadConversacionPort;
import com.renaser.os.chat.application.ports.out.conversacion.SaveConversacionPort;
import com.renaser.os.chat.application.ports.out.mensaje.LoadMensajePort;
import com.renaser.os.chat.application.ports.out.participante.AgregarParticipantePort;
import com.renaser.os.chat.application.ports.out.participante.ContarNoLeidosPort;
import com.renaser.os.chat.application.ports.out.participante.EsParticipantePort;
import com.renaser.os.chat.application.ports.out.participante.PertenenciaVigentePort;
import com.renaser.os.chat.application.ports.out.participante.ListarUsuariosDeConversacionPort;
import com.renaser.os.chat.application.ports.out.participante.MarcarLeidoPort;
import com.renaser.os.chat.domain.model.conversacion.Conversacion;
import com.renaser.os.community.api.FotoPropiaDelGrupoFinder;
import com.renaser.os.chat.domain.model.conversacion.ConversacionId;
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
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ConversacionServiceTest {

    private static final FixedClock CLOCK = FixedClock.at(Instant.parse("2026-08-25T10:00:00Z"));
    /** Identidad fija: con el id entrando por el puerto IdGenerator, la factoria del agregado ya no lo sortea. */
    private static final UUID ID_GENERADO = UUID.fromString("00000000-0000-4000-8000-000000000001");

    @Mock
    private com.renaser.os.users.api.CuentasCerradasFinder cuentasCerradas;
    @Mock
    private LoadConversacionPort loadConversacionPort;
    @Mock
    private SaveConversacionPort saveConversacionPort;
    @Mock
    private AgregarParticipantePort agregarParticipantePort;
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
    private AnunciarLecturaUseCase anunciarLectura;
    @Mock
    private ContarNoLeidosPort contarNoLeidosPort;
    @Mock
    private LoadMensajePort loadMensajePort;
    @Mock
    private ListarUsuariosDeConversacionPort listarUsuariosPort;
    @Mock
    private UserSummaryFinder userSummaryFinder;
    /** D-212: cuándo cambió la foto propia de cada grupo de la lista. */
    @Mock
    private FotoPropiaDelGrupoFinder fotosDeGrupos;
    /** Spec 035: la imagen de cada formación; sin stubbing no hay imagen (Optional vacío) y los chats usan la de la app. */
    @Mock
    private com.renaser.os.chat.application.ports.in.bienvenida.ConsultarImagenDeLaFormacionUseCase imagenesDeFormacion;
    @Mock
    private IdGenerator idGenerator;
    /** No necesita stubbing: TransactionTemplate.execute con getTransaction()==null solo
     * corre el callback directo, mismo criterio que PromocionCambioHorarioServiceTest. */
    @Mock
    private PlatformTransactionManager transactionManager;

    /** D-225: los grupos en curso, que el Admin ve sin estar asignado. */
    @Mock
    private com.renaser.os.chat.application.ports.out.participante.GruposEnCursoPort gruposEnCursoPort;

    private ConversacionService service;

    private final UserId activo = UserId.of(UUID.randomUUID());
    private final UserId otroActivo = UserId.of(UUID.randomUUID());
    private final UserId suspendido = UserId.of(UUID.randomUUID());
    private final UserId admin = UserId.of(UUID.randomUUID());

    @BeforeEach
    void setUp() {
        service = new ConversacionService(loadConversacionPort, saveConversacionPort, agregarParticipantePort,
                esParticipantePort, new AccesoAChatsDeGrupo(pertenenciaVigentePort, gruposEnCursoPort, userSummaryFinder), marcarLeidoPort, anunciarLectura, contarNoLeidosPort,
                loadMensajePort, listarUsuariosPort, userSummaryFinder, fotosDeGrupos,
                new NombresDeLosChatsService(grupos -> java.util.Map.of(), userSummaryFinder, org.mockito.Mockito.mock(com.renaser.os.users.api.FormacionesFinder.class)), CLOCK, idGenerator, transactionManager, cuentasCerradas, new com.renaser.os.users.api.AlcanceDeFormacionSoloEscuela(), org.mockito.Mockito.mock(com.renaser.os.users.api.FormacionesFinder.class), new com.renaser.os.chat.application.services.VisibilidadPermisiva(), imagenesDeFormacion);
        lenient().when(idGenerator.newId()).thenReturn(ID_GENERADO);
        lenient().when(userSummaryFinder.findById(activo)).thenReturn(
                Optional.of(new UserSummary(activo, "Activo", null, UserRole.TRAINEE, UserStatus.ACTIVE)));
        lenient().when(userSummaryFinder.findById(otroActivo)).thenReturn(
                Optional.of(new UserSummary(otroActivo, "Otro", null, UserRole.TRAINEE, UserStatus.ACTIVE)));
        lenient().when(userSummaryFinder.findById(suspendido)).thenReturn(
                Optional.of(new UserSummary(suspendido, "Suspendido", null, UserRole.TRAINEE, UserStatus.SUSPENDED)));
        lenient().when(userSummaryFinder.findById(admin)).thenReturn(
                Optional.of(new UserSummary(admin, "Admin", null, UserRole.ADMIN, UserStatus.ACTIVE)));
        lenient().when(saveConversacionPort.save(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    void unActorSuspendidoNoPuedeCrearUnaConversacionDirecta() {
        assertThatThrownBy(() -> service.obtenerOCrear(new CrearConversacionDirectaCommand(suspendido, otroActivo)))
                .isInstanceOf(NotAuthorizedException.class);

        verify(saveConversacionPort, never()).save(any());
    }

    @Test
    void noSePuedeCrearUnaConversacionDirectaConUnoMismo() {
        assertThatThrownBy(() -> service.obtenerOCrear(new CrearConversacionDirectaCommand(activo, activo)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void obtenerOCrearEsIdempotenteSiYaExisteLaClaveDirecta() {
        String clave = Conversacion.claveDirectaDe(activo, otroActivo);
        Conversacion existente = Conversacion.crearDirecta(ConversacionId.of(UUID.randomUUID()), clave,
                CLOCK.now());
        when(loadConversacionPort.porClaveDirecta(clave)).thenReturn(Optional.of(existente));

        Conversacion resultado = service.obtenerOCrear(new CrearConversacionDirectaCommand(activo, otroActivo));

        assertThat(resultado).isEqualTo(existente);
        verify(saveConversacionPort, never()).save(any());
    }

    @Test
    void obtenerOCrearAgregaAAmbosParticipantesCuandoLaConversacionEsNueva() {
        String clave = Conversacion.claveDirectaDe(activo, otroActivo);
        when(loadConversacionPort.porClaveDirecta(clave)).thenReturn(Optional.empty());

        service.obtenerOCrear(new CrearConversacionDirectaCommand(activo, otroActivo));

        verify(saveConversacionPort).save(any());
        verify(agregarParticipantePort, times(2)).agregar(any());
    }

    @Test
    @DisplayName("Spec 024 (E2E P3-H): la mentora que el directorio ofrece por pertenecer al Diplomado también se puede abrir, aunque su activa sea la Escuela")
    void elDirectoSeAbreEnUnaFormacionQueLaOtraPersonaTieneAsignadaAunqueNoSeaLaActiva() {
        var delDiplomado = new com.renaser.os.users.api.AlcanceDeFormacionPermisivo() {
            @Override
            public com.renaser.os.shared.domain.AlcanceDeFormacion de(UserId actor) {
                return com.renaser.os.shared.domain.AlcanceDeFormacion.de(actor.equals(activo)
                        ? com.renaser.os.shared.domain.Formacion.DIPLOMADO : com.renaser.os.shared.domain.Formacion.ESCUELA);
            }

            @Override
            public java.util.Set<com.renaser.os.shared.domain.Formacion> formacionesDe(UserId persona) {
                return persona.equals(activo) ? java.util.Set.of(com.renaser.os.shared.domain.Formacion.DIPLOMADO)
                        : java.util.Set.of(com.renaser.os.shared.domain.Formacion.ESCUELA, com.renaser.os.shared.domain.Formacion.DIPLOMADO);
            }
        };
        var servicio = new ConversacionService(loadConversacionPort, saveConversacionPort, agregarParticipantePort,
                esParticipantePort, new AccesoAChatsDeGrupo(pertenenciaVigentePort, gruposEnCursoPort, userSummaryFinder), marcarLeidoPort, anunciarLectura, contarNoLeidosPort,
                loadMensajePort, listarUsuariosPort, userSummaryFinder, fotosDeGrupos,
                new NombresDeLosChatsService(grupos -> java.util.Map.of(), userSummaryFinder, org.mockito.Mockito.mock(com.renaser.os.users.api.FormacionesFinder.class)), CLOCK, idGenerator, transactionManager, cuentasCerradas, delDiplomado, org.mockito.Mockito.mock(com.renaser.os.users.api.FormacionesFinder.class), new com.renaser.os.chat.application.services.VisibilidadPermisiva(), imagenesDeFormacion);
        String claveEnElDiplomado = Conversacion.claveDirectaDe(activo, otroActivo, com.renaser.os.shared.domain.Formacion.DIPLOMADO);
        when(loadConversacionPort.porClaveDirecta(claveEnElDiplomado)).thenReturn(Optional.empty());

        servicio.obtenerOCrear(new CrearConversacionDirectaCommand(activo, otroActivo));

        verify(saveConversacionPort).save(any());
        verify(agregarParticipantePort, times(2)).agregar(any());
    }

    @Test
    @DisplayName("C-10: si el INSERT choca con el UNIQUE(clave_directa) por una carrera, se "
            + "devuelve la conversacion ganadora en vez de explotar")
    void obtenerOCrearRecuperaLaConversacionGanadoraDeUnaCreacionConcurrente() {
        String clave = Conversacion.claveDirectaDe(activo, otroActivo);
        Conversacion ganadora = Conversacion.crearDirecta(ConversacionId.of(UUID.randomUUID()), clave, CLOCK.now());
        // La primera lectura no ve nada (todavia no gano nadie); la segunda (dentro del catch,
        // tras perder la carrera) ya ve la fila que la otra llamada concurrente comprometio.
        when(loadConversacionPort.porClaveDirecta(clave)).thenReturn(Optional.empty(), Optional.of(ganadora));
        when(saveConversacionPort.save(any())).thenThrow(new DataIntegrityViolationException("unique_violation simulado"));

        Conversacion resultado = service.obtenerOCrear(new CrearConversacionDirectaCommand(activo, otroActivo));

        assertThat(resultado).isEqualTo(ganadora);
        verify(agregarParticipantePort, never()).agregar(any());
    }

    @Test
    void listarResuelveElUltimoMensajeYElConteoDeNoLeidosEnUnaSolaLlamadaCadaUno() {
        Conversacion c1 = Conversacion.crearGlobal(ConversacionId.of(UUID.randomUUID()), CLOCK.now());
        when(loadConversacionPort.misConversaciones(activo)).thenReturn(List.of(c1));
        when(loadMensajePort.ultimosPorConversacion(any())).thenReturn(Map.of());
        when(contarNoLeidosPort.contarNoLeidos(eq(activo), any())).thenReturn(Map.of(c1.id(), 3L));

        List<ConversacionResumen> resumenes = service.listar(activo);

        assertThat(resumenes).hasSize(1);
        assertThat(resumenes.get(0).noLeidos()).isEqualTo(3L);
        // Nunca N+1: una sola llamada al puerto de conteo en lote, no una por conversacion.
        verify(contarNoLeidosPort, times(1)).contarNoLeidos(any(), any());
        verify(loadMensajePort, times(1)).ultimosPorConversacion(any());
    }

    /**
     * El listado dice CON QUIEN es cada chat directo.
     *
     * <p>Sin esto, el movil solo podia nombrar la conversacion cuando el ultimo mensaje lo habia
     * mandado el otro: si lo mandabas tu, o si el chat estaba vacio, la fila decia "Conversacion
     * directa". Con dos chats asi, la bandeja mostraba dos filas identicas.
     *
     * <p>Se comprueba tambien que un GRUPO no lo lleve: ya tiene nombre propio, y mandar el roster
     * de cada conversacion en un listado seria repartir mas datos personales de los que la
     * pantalla usa.
     */
    @Test
    void elListadoDiceConQuienEsCadaChatDirectoYNoLoInventaEnLosGrupos() {
        Conversacion directa = Conversacion.crearDirecta(ConversacionId.of(UUID.randomUUID()), "clave", CLOCK.now());
        Conversacion grupo = Conversacion.crearGlobal(ConversacionId.of(UUID.randomUUID()), CLOCK.now());
        when(loadConversacionPort.misConversaciones(activo)).thenReturn(List.of(directa, grupo));
        when(loadMensajePort.ultimosPorConversacion(any())).thenReturn(Map.of());
        when(contarNoLeidosPort.contarNoLeidos(eq(activo), any())).thenReturn(Map.of());
        when(listarUsuariosPort.otroParticipanteDeDirectas(any(), eq(activo)))
                .thenReturn(Map.of(directa.id(), otroActivo));
        when(userSummaryFinder.findByIds(any())).thenReturn(Map.of(otroActivo,
                new UserSummary(otroActivo, "Otro", null, UserRole.TRAINEE, UserStatus.ACTIVE)));

        List<ConversacionResumen> resumenes = service.listar(activo);

        assertThat(resumenes)
                .filteredOn(r -> r.conversacion().id().equals(directa.id()))
                .singleElement()
                .satisfies(r -> {
                    assertThat(r.otroParticipante())
                            .as("el chat 1 a 1 dice con quien es, aunque no haya ni un mensaje")
                            .isEqualTo(otroActivo);
                    /* Y con su NOMBRE. Mandar solo el id obligaba al cliente a resolverlo contra
                       `GET /chat/members`, que exige la conversacion GLOBAL y sin ella da 404: la
                       bandeja de DMs se quedaba sin nombres por culpa de otra conversacion. */
                    assertThat(r.otroParticipanteNombre()).isEqualTo("Otro");
                });
        assertThat(resumenes)
                .filteredOn(r -> r.conversacion().id().equals(grupo.id()))
                .singleElement()
                .satisfies(r -> assertThat(r.otroParticipante())
                        .as("un grupo no tiene 'el otro'")
                        .isNull());
        // Nunca N+1: una sola consulta en lote para todas las conversaciones del actor.
        verify(listarUsuariosPort, times(1)).otroParticipanteDeDirectas(any(), any());
    }

    /** D-243: el chat directo con alguien que cerró su cuenta para eliminarla ya no se lista; el grupo, sí. */
    @Test
    void elChatDirectoConUnaCuentaCerradaNoSeLista() {
        Conversacion conCerrada = Conversacion.crearDirecta(ConversacionId.of(UUID.randomUUID()), "a", CLOCK.now());
        Conversacion conActiva = Conversacion.crearDirecta(ConversacionId.of(UUID.randomUUID()), "b", CLOCK.now());
        Conversacion global = Conversacion.crearGlobal(ConversacionId.of(UUID.randomUUID()), CLOCK.now());
        UserId cerrada = UserId.of(UUID.randomUUID());
        when(loadConversacionPort.misConversaciones(activo)).thenReturn(List.of(conCerrada, conActiva, global));
        when(listarUsuariosPort.otroParticipanteDeDirectas(any(), eq(activo)))
                .thenReturn(Map.of(conCerrada.id(), cerrada, conActiva.id(), otroActivo));
        when(cuentasCerradas.cerradasEntre(any())).thenReturn(java.util.Set.of(cerrada));
        when(loadMensajePort.ultimosPorConversacion(any())).thenReturn(Map.of());
        when(contarNoLeidosPort.contarNoLeidos(eq(activo), any())).thenReturn(Map.of());
        when(userSummaryFinder.findByIds(any())).thenReturn(Map.of());

        assertThat(service.listar(activo)).extracting(r -> r.conversacion().id())
                .containsExactlyInAnyOrder(conActiva.id(), global.id());
    }

    /**
     * D-212: un grupo con foto propia lleva en la lista cuándo cambió (de ahí sale su {@code photoPath} con
     * {@code ?v=}); uno con la foto de Renaser, no. Una sola consulta a community para todos los grupos, y
     * ninguna si la lista no tiene grupos.
     */
    @Test
    void laListaTraeCuandoCambioLaFotoPropiaDeCadaGrupoEnUnaSolaConsulta() {
        UUID conFoto = UUID.randomUUID();
        UUID sinFoto = UUID.randomUUID();
        Conversacion fenix = Conversacion.crearCelula(ConversacionId.of(UUID.randomUUID()), conFoto, CLOCK.now());
        Conversacion aurora = Conversacion.crearCelula(ConversacionId.of(UUID.randomUUID()), sinFoto, CLOCK.now());
        Conversacion comunidad = Conversacion.crearGlobal(ConversacionId.of(UUID.randomUUID()), CLOCK.now());
        Instant cambiada = Instant.parse("2026-09-27T15:00:00Z");
        when(loadConversacionPort.misConversaciones(activo)).thenReturn(List.of(fenix, aurora, comunidad));
        when(loadMensajePort.ultimosPorConversacion(any())).thenReturn(Map.of());
        when(contarNoLeidosPort.contarNoLeidos(eq(activo), any())).thenReturn(Map.of());
        when(fotosDeGrupos.cambiadasEn(List.of(conFoto, sinFoto))).thenReturn(Map.of(conFoto, cambiada));
        // E-470: la lista solo trae los grupos a los que pertenece hoy; estos dos son suyos.
        when(pertenenciaVigentePort.perteneceAlGrupo(any(), eq(activo))).thenReturn(true);

        Map<ConversacionId, Instant> fotos = new java.util.HashMap<>();
        service.listar(activo).forEach(r -> fotos.put(r.conversacion().id(), r.fotoDelGrupoCambiadaEn()));

        assertThat(fotos.get(fenix.id())).isEqualTo(cambiada);
        assertThat(fotos.get(aurora.id())).as("usa la foto de Renaser").isNull();
        assertThat(fotos.get(comunidad.id())).isNull();
        verify(fotosDeGrupos, times(1)).cambiadasEn(any());
    }

    /**
     * Spec 035: la comunidad general y los grupos llevan desde cuándo es la imagen de SU formación, una sola consulta para todas (E-708; no por conversación); el
     * soporte y los 1 a 1 no, y una formación sin imagen no trae nada.
     */
    // spec 035 FR-008
    @Test
    void laListaTraeLaImagenDeLaFormacionDeLaComunidadYDeLosGruposUnaVezPorFormacion() {
        Conversacion global = Conversacion.crearGlobal(ConversacionId.of(UUID.randomUUID()), "Diplomado Renaser Global", CLOCK.now(),
                com.renaser.os.shared.domain.Formacion.DIPLOMADO);
        Conversacion grupo = Conversacion.crearCelula(ConversacionId.of(UUID.randomUUID()), UUID.randomUUID(), CLOCK.now(),
                com.renaser.os.shared.domain.Formacion.DIPLOMADO);
        Conversacion escuela = Conversacion.crearGlobal(ConversacionId.of(UUID.randomUUID()), CLOCK.now());
        Instant desde = Instant.parse("2026-11-02T15:00:00Z");
        when(loadConversacionPort.misConversaciones(activo)).thenReturn(List.of(global, grupo, escuela));
        when(loadMensajePort.ultimosPorConversacion(any())).thenReturn(Map.of());
        when(contarNoLeidosPort.contarNoLeidos(eq(activo), any())).thenReturn(Map.of());
        when(pertenenciaVigentePort.perteneceAlGrupo(any(), eq(activo))).thenReturn(true);
        // Foco 6b (E-708): todas las formaciones de la lista en UNA llamada; la Escuela no tiene imagen y no vuelve.
        when(imagenesDeFormacion.vigentes(any())).thenReturn(Map.of(com.renaser.os.shared.domain.Formacion.DIPLOMADO,
                new com.renaser.os.chat.application.ports.in.bienvenida.ConsultarImagenDeLaFormacionUseCase.ImagenDeLaFormacionVigente(
                        "formaciones/imagenes/d", desde)));

        Map<ConversacionId, Instant> imagenes = new java.util.HashMap<>();
        service.listar(activo).forEach(r -> imagenes.put(r.conversacion().id(), r.imagenDeLaFormacionDesde()));

        assertThat(imagenes.get(global.id())).isEqualTo(desde);
        assertThat(imagenes.get(grupo.id())).isEqualTo(desde);
        assertThat(imagenes.get(escuela.id())).as("la Escuela no tiene imagen: usa la de la app").isNull();
        org.mockito.ArgumentCaptor<java.util.Collection<com.renaser.os.shared.domain.Formacion>> pedidas =
                org.mockito.ArgumentCaptor.forClass(java.util.Collection.class);
        verify(imagenesDeFormacion, times(1)).vigentes(pedidas.capture());
        assertThat(pedidas.getValue()).as("una vez por formación, no por conversación")
                .containsExactlyInAnyOrder(com.renaser.os.shared.domain.Formacion.DIPLOMADO, com.renaser.os.shared.domain.Formacion.ESCUELA);
        verify(imagenesDeFormacion, never()).vigente(any());
    }

    /**
     * E-470: el chat del grupo de un período que ya terminó NO aparece en la lista. Antes se listaba
     * desde la proyección {@code participantes_conversacion} y al abrirlo respondía 403 «Tu asignacion
     * cambio: ya no perteneces a ese grupo». Ahora la lista aplica la MISMA regla que ese 403. El
     * grupo actual, el 1 a 1 y la comunidad siguen apareciendo, y los no leídos del grupo cerrado ni se
     * piden (el contador de la app suma los de la lista).
     */
    @Test
    @DisplayName("E-470: la lista no trae el chat de un grupo al que ya no pertenece; el actual, el 1 a 1 y la comunidad sí")
    void laListaNoTraeElGrupoDeUnPeriodoTerminado() {
        UUID anterior = UUID.randomUUID();
        UUID actual = UUID.randomUUID();
        Conversacion grupoAnterior = Conversacion.crearCelula(ConversacionId.of(UUID.randomUUID()), anterior, CLOCK.now());
        Conversacion grupoActual = Conversacion.crearCelula(ConversacionId.of(UUID.randomUUID()), actual, CLOCK.now());
        Conversacion directa = Conversacion.crearDirecta(ConversacionId.of(UUID.randomUUID()), "clave", CLOCK.now());
        Conversacion comunidad = Conversacion.crearGlobal(ConversacionId.of(UUID.randomUUID()), CLOCK.now());
        when(loadConversacionPort.misConversaciones(activo))
                .thenReturn(List.of(grupoAnterior, grupoActual, directa, comunidad));
        when(pertenenciaVigentePort.perteneceAlGrupo(anterior, activo)).thenReturn(false);
        when(pertenenciaVigentePort.perteneceAlGrupo(actual, activo)).thenReturn(true);
        when(loadMensajePort.ultimosPorConversacion(any())).thenReturn(Map.of());
        when(contarNoLeidosPort.contarNoLeidos(eq(activo), any())).thenReturn(Map.of(grupoActual.id(), 2L));

        List<ConversacionResumen> resumenes = service.listar(activo);

        assertThat(resumenes).extracting(r -> r.conversacion().id())
                .containsExactlyInAnyOrder(grupoActual.id(), directa.id(), comunidad.id());
        verify(contarNoLeidosPort).contarNoLeidos(activo, List.of(grupoActual.id(), directa.id(), comunidad.id()));
        verify(loadMensajePort).ultimosPorConversacion(List.of(grupoActual.id(), directa.id(), comunidad.id()));
    }

    @Test
    void sinGruposEnLaListaNoSeLePreguntaACommunityPorLasFotos() {
        Conversacion comunidad = Conversacion.crearGlobal(ConversacionId.of(UUID.randomUUID()), CLOCK.now());
        when(loadConversacionPort.misConversaciones(activo)).thenReturn(List.of(comunidad));
        when(loadMensajePort.ultimosPorConversacion(any())).thenReturn(Map.of());
        when(contarNoLeidosPort.contarNoLeidos(eq(activo), any())).thenReturn(Map.of());

        service.listar(activo);

        verify(fotosDeGrupos, never()).cambiadasEn(any());
    }

    @Test
    @DisplayName("D-225: al Admin la lista le suma los chats de todos los grupos en curso, sin repetir los suyos y sin no leídos")
    void elAdminVeEnSuListaTodosLosGruposEnCurso() {
        UUID suyo = UUID.randomUUID();
        UUID ajeno = UUID.randomUUID();
        Conversacion grupoSuyo = Conversacion.crearCelula(ConversacionId.of(UUID.randomUUID()), suyo, CLOCK.now());
        Conversacion grupoAjeno = Conversacion.crearCelula(ConversacionId.of(UUID.randomUUID()), ajeno, CLOCK.now());
        Conversacion comunidad = Conversacion.crearGlobal(ConversacionId.of(UUID.randomUUID()), CLOCK.now());
        when(loadConversacionPort.misConversaciones(admin)).thenReturn(List.of(comunidad, grupoSuyo));
        when(gruposEnCursoPort.gruposEnCurso()).thenReturn(List.of(suyo, ajeno));
        when(loadConversacionPort.porCelulaIds(List.of(suyo, ajeno))).thenReturn(List.of(grupoSuyo, grupoAjeno));
        when(loadMensajePort.ultimosPorConversacion(any())).thenReturn(Map.of());
        when(contarNoLeidosPort.contarNoLeidos(eq(admin), any())).thenReturn(Map.of(grupoSuyo.id(), 3L));

        List<ConversacionResumen> resumenes = service.listar(admin);

        assertThat(resumenes).extracting(r -> r.conversacion().id())
                .containsExactlyInAnyOrder(comunidad.id(), grupoSuyo.id(), grupoAjeno.id());
        assertThat(resumenes).filteredOn(r -> r.conversacion().id().equals(grupoAjeno.id()))
                .singleElement().extracting(ConversacionResumen::noLeidos).isEqualTo(0L);
    }

    @Test
    @DisplayName("D-225: a un mentor la lista NO le suma grupos ajenos")
    void aUnMentorNoSeLeSumanGruposAjenos() {
        UserId mentor = UserId.of(UUID.randomUUID());
        when(userSummaryFinder.findById(mentor)).thenReturn(
                Optional.of(new UserSummary(mentor, "Luisa", null, UserRole.MENTOR, UserStatus.ACTIVE)));
        when(loadConversacionPort.misConversaciones(mentor)).thenReturn(List.of());
        when(loadMensajePort.ultimosPorConversacion(any())).thenReturn(Map.of());
        when(contarNoLeidosPort.contarNoLeidos(eq(mentor), any())).thenReturn(Map.of());

        assertThat(service.listar(mentor)).isEmpty();
        verify(gruposEnCursoPort, never()).gruposEnCurso();
        verify(loadConversacionPort, never()).porCelulaIds(any());
    }

    @Test
    @DisplayName("D-225: el Admin puede marcar leído un grupo ajeno en curso (no deja fila: el adaptador no hace nada)")
    void elAdminMarcaLeidoUnGrupoAjeno() {
        UUID ajeno = UUID.randomUUID();
        ConversacionId conversacionId = ConversacionId.of(UUID.randomUUID());
        when(loadConversacionPort.porId(conversacionId))
                .thenReturn(Optional.of(Conversacion.crearCelula(conversacionId, ajeno, CLOCK.now())));
        when(pertenenciaVigentePort.perteneceAlGrupo(ajeno, admin)).thenReturn(false);
        when(gruposEnCursoPort.estaEnCurso(ajeno)).thenReturn(true);

        service.marcarLeido(new MarcarLeidoCommand(admin, conversacionId));

        verify(marcarLeidoPort).marcarLeido(conversacionId, admin, CLOCK.now());
    }

    @Test
    void unActorSuspendidoNoPuedeListarSusConversaciones() {
        assertThatThrownBy(() -> service.listar(suspendido)).isInstanceOf(NotAuthorizedException.class);
    }

    @Test
    void marcarLeidoRechazaAQuienNoEsParticipante() {
        ConversacionId conversacionId = ConversacionId.of(UUID.randomUUID());
        when(loadConversacionPort.porId(conversacionId))
                .thenReturn(Optional.of(Conversacion.crearGlobal(conversacionId, CLOCK.now())));
        when(esParticipantePort.esParticipante(conversacionId, activo)).thenReturn(false);

        assertThatThrownBy(() -> service.marcarLeido(new MarcarLeidoCommand(activo, conversacionId)))
                .isInstanceOf(NotAuthorizedException.class);

        verify(marcarLeidoPort, never()).marcarLeido(any(), any(), any());
        verify(anunciarLectura, never()).anunciar(any());
    }

    /**
     * D-208: quien escribió ve pasar ✓ a ✓✓ sin recargar. El aviso sale DESPUÉS de guardar la
     * lectura, que es lo que lo hace calcular con la marca nueva. Contra el código viejo no se avisaba
     * nada: marcar leído solo movía {@code ultimo_leido_en}.
     */
    @Test
    @DisplayName("D-208: marcar leído guarda la lectura y DESPUÉS avisa en vivo hasta dónde leyeron todos")
    void marcarLeidoAvisaLaLecturaDespuesDeGuardarla() {
        ConversacionId conversacionId = ConversacionId.of(UUID.randomUUID());
        Conversacion directa = Conversacion.crearDirecta(conversacionId, Conversacion.claveDirectaDe(activo, otroActivo),
                CLOCK.now());
        when(loadConversacionPort.porId(conversacionId)).thenReturn(Optional.of(directa));
        when(esParticipantePort.esParticipante(conversacionId, activo)).thenReturn(true);

        service.marcarLeido(new MarcarLeidoCommand(activo, conversacionId));

        InOrder orden = inOrder(marcarLeidoPort, anunciarLectura);
        orden.verify(marcarLeidoPort).marcarLeido(conversacionId, activo, CLOCK.now());
        orden.verify(anunciarLectura).anunciar(directa);
    }

    @Test
    @DisplayName("D-208: una cuenta suspendida no marca leído ni dispara el aviso, aunque siga en la conversación")
    void unaCuentaSuspendidaNoMarcaNiAvisa() {
        ConversacionId conversacionId = ConversacionId.of(UUID.randomUUID());

        assertThatThrownBy(() -> service.marcarLeido(new MarcarLeidoCommand(suspendido, conversacionId)))
                .isInstanceOf(NotAuthorizedException.class);

        verify(marcarLeidoPort, never()).marcarLeido(any(), any(), any());
        verify(anunciarLectura, never()).anunciar(any());
    }

    @Test
    void marcarLeidoFuncionaParaUnParticipante() {
        ConversacionId conversacionId = ConversacionId.of(UUID.randomUUID());
        when(loadConversacionPort.porId(conversacionId))
                .thenReturn(Optional.of(Conversacion.crearGlobal(conversacionId, CLOCK.now())));
        when(esParticipantePort.esParticipante(conversacionId, activo)).thenReturn(true);

        service.marcarLeido(new MarcarLeidoCommand(activo, conversacionId));

        verify(marcarLeidoPort).marcarLeido(conversacionId, activo, CLOCK.now());
    }

    @Test
    void unirseCreaLaGlobalSiTodaviaNoExisteYAgregaAlUsuario() {
        when(loadConversacionPort.global(any())).thenReturn(Optional.empty());
        when(esParticipantePort.esParticipante(any(), eq(activo))).thenReturn(false);

        service.unirse(activo);

        verify(saveConversacionPort).save(any());
        verify(agregarParticipantePort).agregar(any());
    }

    @Test
    @DisplayName("Issue #55: si otro pedido crea la comunidad general al mismo tiempo, quien pierde la carrera relee la que ganó y se une a ella")
    void unirseNoSeRompeSiOtroPedidoCreaLaComunidadAlMismoTiempo() {
        Conversacion ganadora = Conversacion.crearGlobal(ConversacionId.of(UUID.randomUUID()), CLOCK.now());
        // La primera lectura no ve nada (todavía no ganó nadie); la segunda, tras perder la carrera, ya ve la que comprometió el otro pedido.
        when(loadConversacionPort.global(any())).thenReturn(Optional.empty(), Optional.of(ganadora));
        when(saveConversacionPort.save(any())).thenThrow(new DataIntegrityViolationException("conversacion_global_unica_uk simulado"));
        when(esParticipantePort.esParticipante(ganadora.id(), activo)).thenReturn(false);

        service.unirse(activo);

        ArgumentCaptor<com.renaser.os.chat.domain.model.conversacion.Participante> agregado =
                ArgumentCaptor.forClass(com.renaser.os.chat.domain.model.conversacion.Participante.class);
        verify(agregarParticipantePort).agregar(agregado.capture());
        assertThat(agregado.getValue().conversacionId()).isEqualTo(ganadora.id());
    }

    @Test
    @DisplayName("Issue #55: si la carrera se pierde y la comunidad tampoco aparece al releer, el error de verdad sale (no se traga)")
    void unirseDejaSalirElErrorSiNiSiquieraSeEncuentraLaGanadora() {
        when(loadConversacionPort.global(any())).thenReturn(Optional.empty());
        when(saveConversacionPort.save(any())).thenThrow(new DataIntegrityViolationException("otra violación"));

        assertThatThrownBy(() -> service.unirse(activo)).isInstanceOf(DataIntegrityViolationException.class);
        verify(agregarParticipantePort, never()).agregar(any());
    }

    @Test
    void unirseEsIdempotenteSiYaEsParticipante() {
        Conversacion global = Conversacion.crearGlobal(ConversacionId.of(UUID.randomUUID()), CLOCK.now());
        when(loadConversacionPort.global(any())).thenReturn(Optional.of(global));
        when(esParticipantePort.esParticipante(global.id(), activo)).thenReturn(true);

        service.unirse(activo);

        verify(agregarParticipantePort, never()).agregar(any());
    }

    @Test
    void crearParaCelulaEsIdempotenteSiYaExisteLaConversacion() {
        UUID celulaId = UUID.randomUUID();
        when(loadConversacionPort.porCelulaId(celulaId))
                .thenReturn(Optional.of(Conversacion.crearCelula(ConversacionId.of(UUID.randomUUID()), celulaId,
                        CLOCK.now())));

        service.crearParaCelula(celulaId);

        verify(saveConversacionPort, never()).save(any());
    }

    @Test
    void crearParaCelulaCreaLaConversacionSiNoExiste() {
        UUID celulaId = UUID.randomUUID();
        when(loadConversacionPort.porCelulaId(celulaId)).thenReturn(Optional.empty());

        service.crearParaCelula(celulaId);

        verify(saveConversacionPort).save(any());
    }

    @Test
    void renombrarFuncionaParaUnAdmin() {
        Conversacion global = Conversacion.crearGlobal(ConversacionId.of(UUID.randomUUID()), CLOCK.now());
        when(loadConversacionPort.global(any())).thenReturn(Optional.of(global));

        Conversacion renombrada = service.renombrar(new RenombrarConversacionGlobalCommand(admin, "Comunidad Renaser"));

        assertThat(renombrada.nombre()).isEqualTo("Comunidad Renaser");
        verify(saveConversacionPort).save(any());
    }

    @Test
    void renombrarRechazaAQuienNoEsAdminNiAlquimista() {
        Conversacion global = Conversacion.crearGlobal(ConversacionId.of(UUID.randomUUID()), CLOCK.now());
        lenient().when(loadConversacionPort.global(any())).thenReturn(Optional.of(global));

        assertThatThrownBy(() -> service.renombrar(new RenombrarConversacionGlobalCommand(activo, "Otro nombre")))
                .isInstanceOf(NotAuthorizedException.class);

        verify(saveConversacionPort, never()).save(any());
    }

    @Test
    void renombrarRechazaAUnActorSuspendidoAunqueFueraAdmin() {
        assertThatThrownBy(() -> service.renombrar(new RenombrarConversacionGlobalCommand(suspendido, "Otro nombre")))
                .isInstanceOf(NotAuthorizedException.class);

        verify(saveConversacionPort, never()).save(any());
    }

    // spec 061 FR-021, FR-022
    @Test
    void elChatDirectoConUnaPersonaBloqueadaNoSeListaNiSusNoLeidosSeCuentan() {
        Conversacion conBloqueada = Conversacion.crearDirecta(ConversacionId.of(UUID.randomUUID()), "a", CLOCK.now());
        Conversacion conActiva = Conversacion.crearDirecta(ConversacionId.of(UUID.randomUUID()), "b", CLOCK.now());
        UserId bloqueada = UserId.of(UUID.randomUUID());
        var moderacion = new com.renaser.os.shared.application.ports.out.ModeracionDeParticipacionPort() {
            @Override
            public java.util.Set<UserId> bloqueadasPor(UserId quien) {
                return java.util.Set.of(bloqueada);
            }
        };
        var conBloqueos = new ConversacionService(loadConversacionPort, saveConversacionPort, agregarParticipantePort,
                esParticipantePort, new AccesoAChatsDeGrupo(pertenenciaVigentePort, gruposEnCursoPort, userSummaryFinder), marcarLeidoPort, anunciarLectura, contarNoLeidosPort,
                loadMensajePort, listarUsuariosPort, userSummaryFinder, fotosDeGrupos,
                new NombresDeLosChatsService(grupos -> java.util.Map.of(), userSummaryFinder, org.mockito.Mockito.mock(com.renaser.os.users.api.FormacionesFinder.class)), CLOCK, idGenerator, transactionManager, cuentasCerradas, new com.renaser.os.users.api.AlcanceDeFormacionSoloEscuela(), org.mockito.Mockito.mock(com.renaser.os.users.api.FormacionesFinder.class), new com.renaser.os.chat.application.services.VisibilidadPermisiva(), imagenesDeFormacion, moderacion);
        when(loadConversacionPort.misConversaciones(activo)).thenReturn(List.of(conBloqueada, conActiva));
        when(listarUsuariosPort.otroParticipanteDeDirectas(any(), eq(activo)))
                .thenReturn(Map.of(conBloqueada.id(), bloqueada, conActiva.id(), otroActivo));
        when(cuentasCerradas.cerradasEntre(any())).thenReturn(java.util.Set.of());
        when(loadMensajePort.ultimosPorConversacion(any())).thenReturn(Map.of());
        when(contarNoLeidosPort.contarNoLeidos(eq(activo), any())).thenReturn(Map.of());
        when(userSummaryFinder.findByIds(any())).thenReturn(Map.of());

        assertThat(conBloqueos.listar(activo)).extracting(r -> r.conversacion().id()).containsExactly(conActiva.id());
        // Los no leídos se piden solo para lo que se lista: el 1 a 1 con la persona bloqueada no suma al badge.
        verify(contarNoLeidosPort).contarNoLeidos(eq(activo), eq(List.of(conActiva.id())));
    }
}
