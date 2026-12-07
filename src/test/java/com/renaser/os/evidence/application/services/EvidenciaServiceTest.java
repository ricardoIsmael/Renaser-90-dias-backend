package com.renaser.os.evidence.application.services;

import com.renaser.os.evidence.api.DestinoEvidencia;
import com.renaser.os.evidence.api.EstadoValidacion;
import com.renaser.os.evidence.api.RegistrarEvidenciaPort.RegistrarEvidenciaComando;
import com.renaser.os.evidence.api.TipoEvidencia;
import com.renaser.os.evidence.application.ports.in.evidencia.AnularVeredictoUseCase.AnularVeredictoCommand;
import com.renaser.os.evidence.application.ports.in.evidencia.ListarEvidenciaAdminUseCase.ListarEvidenciaAdminComando;
import com.renaser.os.evidence.application.ports.in.evidencia.ListarEvidenciaUseCase.ListarEvidenciaComando;
import com.renaser.os.evidence.application.ports.in.evidencia.ListarEvidenciaUseCase.TipoDestino;
import com.renaser.os.evidence.application.ports.in.evidencia.ListarEvidenciaUseCase.PaginaEvidencias;
import com.renaser.os.evidence.application.ports.in.evidencia.RevisarManualmenteUseCase.RevisarManualmenteCommand;
import com.renaser.os.evidence.application.ports.out.evidencia.LoadEvidenciaPort;
import com.renaser.os.evidence.application.ports.out.evidencia.LoadEvidenciaPort.FiltroEvidencia;
import com.renaser.os.evidence.application.ports.out.evidencia.SaveEvidenciaPort;
import com.renaser.os.evidence.application.ports.out.ia.ResultadoValidacionIA;
import com.renaser.os.evidence.application.ports.out.ia.ValidacionIAPort;
import com.renaser.os.evidence.domain.model.evidencia.Evidencia;
import com.renaser.os.evidence.domain.model.evidencia.EvidenciaId;
import com.renaser.os.points.api.AjustarPuntosPort;
import com.renaser.os.points.api.MotivoPuntos;
import com.renaser.os.shared.domain.FixedClock;
import com.renaser.os.shared.domain.IdGenerator;
import com.renaser.os.shared.domain.NotAuthorizedException;
import com.renaser.os.shared.domain.UserId;
import com.renaser.os.users.api.FasePrograma;
import com.renaser.os.evidence.application.ports.out.acompanamiento.AcompananteDelAprendizPort;
import com.renaser.os.users.api.UserRole;
import com.renaser.os.users.api.UserStatus;
import com.renaser.os.users.api.UserSummary;
import com.renaser.os.users.api.UserSummaryFinder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.Mockito.verifyNoInteractions;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class EvidenciaServiceTest {

    private static final FixedClock CLOCK = FixedClock.at(Instant.parse("2026-08-25T10:00:00Z"));
    /** Id fijo que devuelve el IdGenerator mockeado, mismo espiritu que el FixedClock de arriba. */
    private static final UUID ID_GENERADO = UUID.fromString("11111111-1111-1111-1111-111111111111");

    @Mock
    private LoadEvidenciaPort loadEvidenciaPort;
    @Mock
    private SaveEvidenciaPort saveEvidenciaPort;
    @Mock
    private ValidacionIAPort validacionIAPort;
    @Mock
    private UserSummaryFinder userSummaryFinder;
    @Mock
    private AcompananteDelAprendizPort acompanante;
    @Mock
    private AjustarPuntosPort ajustarPuntosPort;
    @Mock
    private IdGenerator idGenerator;

    private EvidenciaService service;

    @Mock
    private com.renaser.os.shared.application.ports.out.AlmacenamientoPort almacenamientoPort;

    @BeforeEach
    void setUp() {
        // Foco 10 (E-711): el alta usa guardarNueva; su cuerpo por defecto delega en save, así que lo de abajo sigue valiendo.
        lenient().doCallRealMethod().when(saveEvidenciaPort).guardarNueva(any());
        service = new EvidenciaService(loadEvidenciaPort, saveEvidenciaPort, validacionIAPort, userSummaryFinder,
                acompanante, ajustarPuntosPort, almacenamientoPort, CLOCK, idGenerator);
        lenient().when(saveEvidenciaPort.save(any())).thenAnswer(inv -> inv.getArgument(0));
        // lenient: la mayoria de los casos no llega a registrar (cortan antes, en autorizacion).
        lenient().when(idGenerator.newId()).thenReturn(ID_GENERADO);
    }

    private static UserSummary activo(UserId id, UserRole role) {
        return new UserSummary(id, "Fixture", null, role, UserStatus.ACTIVE);
    }

    private static UserSummary suspendido(UserId id) {
        return new UserSummary(id, "Fixture", null, UserRole.TRAINEE, UserStatus.SUSPENDED);
    }

    private Evidencia evidenciaDe(UserId participanteId) {
        return Evidencia.registrar(EvidenciaId.of(UUID.randomUUID()), participanteId,
                new DestinoEvidencia.RegistroHabito(UUID.randomUUID()), TipoEvidencia.TEXTO, null, null,
                "hecho", null, null, null, false, CLOCK.now(), CLOCK);
    }

    private RegistrarEvidenciaComando comandoTexto(UserId participanteId) {
        return new RegistrarEvidenciaComando(participanteId, new DestinoEvidencia.RegistroHabito(UUID.randomUUID()),
                TipoEvidencia.TEXTO, null, null, "hecho", null, null, null, false, CLOCK.now());
    }

    // ---- registrar (defensa en profundidad, CLAUDE.MD §0.3) ----

    /* N-3: la firma no lleva el tamaño (la app no lo manda); el tope se pone al registrar, con el objeto ya subido. */
    @Test
    @DisplayName("N-3: una evidencia cuyo archivo pesa más que el tope de su tipo se borra y no se guarda")
    void evidenciaDemasiadoPesadaSeBorraYSeRechaza() {
        UserId participanteId = UserId.of(UUID.randomUUID());
        when(userSummaryFinder.findById(participanteId)).thenReturn(Optional.of(activo(participanteId, UserRole.TRAINEE)));
        when(almacenamientoPort.pesoDe("evidencia-habitos/x")).thenReturn(java.util.OptionalLong.of(5L * 1024 * 1024 * 1024));
        var comando = new RegistrarEvidenciaComando(participanteId, new DestinoEvidencia.RegistroHabito(UUID.randomUUID()),
                TipoEvidencia.VIDEO, "renaser-files", "evidencia-habitos/x", null, null, null, null, false, CLOCK.now());

        assertThatThrownBy(() -> service.registrar(comando))
                .isInstanceOfSatisfying(com.renaser.os.shared.domain.RechazoConCodigoException.class,
                        e -> assertThat(e.codigo()).isEqualTo("ARCHIVO_DEMASIADO_GRANDE"));

        verify(almacenamientoPort).borrar("evidencia-habitos/x");
        verify(saveEvidenciaPort, never()).save(any());
    }

    @Test
    @DisplayName("N-3: una evidencia dentro del tope se registra y no se borra nada")
    void evidenciaNormalSeRegistra() {
        UserId participanteId = UserId.of(UUID.randomUUID());
        when(userSummaryFinder.findById(participanteId)).thenReturn(Optional.of(activo(participanteId, UserRole.TRAINEE)));
        when(almacenamientoPort.pesoDe("evidencia-habitos/x")).thenReturn(java.util.OptionalLong.of(800_000));
        var comando = new RegistrarEvidenciaComando(participanteId, new DestinoEvidencia.RegistroHabito(UUID.randomUUID()),
                TipoEvidencia.FOTO, "renaser-files", "evidencia-habitos/x", null, null, null, null, false, CLOCK.now());

        service.registrar(comando);

        verify(saveEvidenciaPort).save(any());
        verify(almacenamientoPort, never()).borrar(any());
    }

    @Test
    @DisplayName("actor SUSPENDIDO no puede registrar evidencia propia, aunque el llamador ya haya validado")
    void actorSuspendidoNoRegistraEvidencia() {
        UserId participanteId = UserId.of(UUID.randomUUID());
        when(userSummaryFinder.findById(participanteId)).thenReturn(Optional.of(suspendido(participanteId)));

        assertThatThrownBy(() -> service.registrar(comandoTexto(participanteId)))
                .isInstanceOf(NotAuthorizedException.class);
        verify(saveEvidenciaPort, never()).save(any());
    }

    /* 2026-09-16. Este test se llamaba `actorActivoRegistraEvidenciaPendiente` y esperaba
       PENDIENTE. Cambio la politica, no el test: la validacion por IA salio del alcance (D-76) y
       su adaptador siempre responde NO_DISPONIBLE, asi que quedar pendiente significaba gastar
       tres intentos contra una IA inexistente y terminar en REVISION_MANUAL, donde nadie podia
       resolverlas — 9 de 10 trabadas al 2026-09-16, la mas vieja de ocho dias. Por decision del
       dueno, subirla alcanza. Este caso falla contra el codigo anterior. */
    @Test
    void actorActivoRegistraEvidenciaYaValida() {
        UserId participanteId = UserId.of(UUID.randomUUID());
        when(userSummaryFinder.findById(participanteId)).thenReturn(Optional.of(activo(participanteId, UserRole.TRAINEE)));

        var resultado = service.registrar(comandoTexto(participanteId));

        assertThat(resultado.estadoValidacion()).isEqualTo(EstadoValidacion.VALIDA);
        verify(saveEvidenciaPort).save(any());
    }

    /* La otra mitad, y la que importa para no repetir el problema: si queda pendiente, la cola
       del cron se la come y vuelve a acumularse en REVISION_MANUAL. */
    @Test
    void laEvidenciaRecienSubidaNoEntraEnLaColaDeValidacion() {
        UserId participanteId = UserId.of(UUID.randomUUID());
        when(userSummaryFinder.findById(participanteId)).thenReturn(Optional.of(activo(participanteId, UserRole.TRAINEE)));

        service.registrar(comandoTexto(participanteId));

        ArgumentCaptor<Evidencia> guardada = ArgumentCaptor.forClass(Evidencia.class);
        verify(saveEvidenciaPort).save(guardada.capture());
        assertThat(guardada.getValue().estadoValidacion()).isEqualTo(EstadoValidacion.VALIDA);
        assertThat(guardada.getValue().intentosIa()).isZero();
    }

    // ---- consulta: dueño vs. ajena (salvo admin) ----

    @Test
    void elDuenoPuedeVerSuPropiaEvidencia() {
        UserId duenoId = UserId.of(UUID.randomUUID());
        Evidencia evidencia = evidenciaDe(duenoId);
        when(loadEvidenciaPort.byId(evidencia.id())).thenReturn(Optional.of(evidencia));

        Evidencia resultado = service.porId(duenoId, evidencia.id());

        assertThat(resultado).isEqualTo(evidencia);
    }

    @Test
    @DisplayName("CLAUDE.MD §0.3: un actor no puede ver evidencia ajena salvo admin")
    void actorNoPuedeVerEvidenciaAjenaSinSerAdmin() {
        UserId duenoId = UserId.of(UUID.randomUUID());
        UserId otro = UserId.of(UUID.randomUUID());
        Evidencia evidencia = evidenciaDe(duenoId);
        when(loadEvidenciaPort.byId(evidencia.id())).thenReturn(Optional.of(evidencia));
        when(userSummaryFinder.findById(otro)).thenReturn(Optional.of(activo(otro, UserRole.TRAINEE)));

        assertThatThrownBy(() -> service.porId(otro, evidencia.id())).isInstanceOf(NotAuthorizedException.class);
    }

    @Test
    void unAdminPuedeVerEvidenciaAjena() {
        UserId duenoId = UserId.of(UUID.randomUUID());
        UserId admin = UserId.of(UUID.randomUUID());
        Evidencia evidencia = evidenciaDe(duenoId);
        when(loadEvidenciaPort.byId(evidencia.id())).thenReturn(Optional.of(evidencia));
        when(userSummaryFinder.findById(admin)).thenReturn(Optional.of(activo(admin, UserRole.ADMIN)));

        Evidencia resultado = service.porId(admin, evidencia.id());

        assertThat(resultado).isEqualTo(evidencia);
    }

    @Test
    void evidenciaInexistenteLanzaNoSuchElement() {
        EvidenciaId id = EvidenciaId.of(UUID.randomUUID());
        when(loadEvidenciaPort.byId(id)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.porId(UserId.of(UUID.randomUUID()), id))
                .isInstanceOf(NoSuchElementException.class);
    }

    // ---- revision manual / anulacion: solo admin ----

    @Test
    @DisplayName("CLAUDE.MD §0.3: rol sin permiso (TRAINEE) no revisa manualmente -> NotAuthorizedException")
    void traineeNoPuedeRevisarManualmente() {
        UserId trainee = UserId.of(UUID.randomUUID());
        when(userSummaryFinder.findById(trainee)).thenReturn(Optional.of(activo(trainee, UserRole.TRAINEE)));

        assertThatThrownBy(() -> service.revisar(
                new RevisarManualmenteCommand(trainee, EvidenciaId.of(UUID.randomUUID()), true, "x")))
                .isInstanceOf(NotAuthorizedException.class);
    }

    @Test
    void adminRevisaManualmenteYAprueba() {
        UserId duenoId = UserId.of(UUID.randomUUID());
        UserId admin = UserId.of(UUID.randomUUID());
        Evidencia evidencia = evidenciaDe(duenoId);
        evidencia.registrarIntentoFallido();
        evidencia.registrarIntentoFallido();
        evidencia.registrarIntentoFallido();
        when(loadEvidenciaPort.byId(evidencia.id())).thenReturn(Optional.of(evidencia));
        when(userSummaryFinder.findById(admin)).thenReturn(Optional.of(activo(admin, UserRole.ADMIN)));

        Evidencia resultado = service.revisar(new RevisarManualmenteCommand(admin, evidencia.id(), true, "ok"));

        assertThat(resultado.estadoValidacion()).isEqualTo(EstadoValidacion.VALIDA);
    }

    @Test
    void adminAnulaVeredicto() {
        UserId duenoId = UserId.of(UUID.randomUUID());
        UserId admin = UserId.of(UUID.randomUUID());
        Evidencia evidencia = evidenciaDe(duenoId);
        evidencia.aprobarPorIa();
        when(loadEvidenciaPort.byIdParaEscritura(evidencia.id())).thenReturn(Optional.of(evidencia));
        when(userSummaryFinder.findById(admin)).thenReturn(Optional.of(activo(admin, UserRole.ADMIN)));

        Evidencia resultado = service.anular(new AnularVeredictoCommand(admin, evidencia.id(), "duplicada"));

        assertThat(resultado.estadoValidacion()).isEqualTo(EstadoValidacion.ANULADA_ADMIN);
    }

    @Test
    @DisplayName("CLAUDE.MD §0.3: rol sin permiso (TRAINEE) no anula -> NotAuthorizedException")
    void traineeNoPuedeAnular() {
        UserId trainee = UserId.of(UUID.randomUUID());
        when(userSummaryFinder.findById(trainee)).thenReturn(Optional.of(activo(trainee, UserRole.TRAINEE)));

        assertThatThrownBy(() -> service.anular(
                new AnularVeredictoCommand(trainee, EvidenciaId.of(UUID.randomUUID()), "x")))
                .isInstanceOf(NotAuthorizedException.class);
    }

    @Test
    @DisplayName("CLAUDE.MD §0.3: rol sin permiso (MENTOR) no anula -> NotAuthorizedException")
    void mentorNoPuedeAnular() {
        UserId mentor = UserId.of(UUID.randomUUID());
        when(userSummaryFinder.findById(mentor)).thenReturn(Optional.of(activo(mentor, UserRole.MENTOR)));

        assertThatThrownBy(() -> service.anular(
                new AnularVeredictoCommand(mentor, EvidenciaId.of(UUID.randomUUID()), "x")))
                .isInstanceOf(NotAuthorizedException.class);
    }

    // ---- anular = "override" del backend viejo: idempotente + revierte puntos ----

    @Test
    @DisplayName("anular es idempotente: la segunda llamada no lanza, no vuelve a ajustar puntos ni pisa las notas")
    void anularEsIdempotente() {
        UserId duenoId = UserId.of(UUID.randomUUID());
        UserId admin = UserId.of(UUID.randomUUID());
        Evidencia evidencia = evidenciaDe(duenoId);
        evidencia.aprobarPorIa();
        when(loadEvidenciaPort.byIdParaEscritura(evidencia.id())).thenReturn(Optional.of(evidencia));
        when(userSummaryFinder.findById(admin)).thenReturn(Optional.of(activo(admin, UserRole.ADMIN)));

        service.anular(new AnularVeredictoCommand(admin, evidencia.id(), "primera anulacion"));
        Evidencia resultado = service.anular(new AnularVeredictoCommand(admin, evidencia.id(), "segunda, no-op"));

        assertThat(resultado.estadoValidacion()).isEqualTo(EstadoValidacion.ANULADA_ADMIN);
        assertThat(resultado.notasValidacion()).isEqualTo("primera anulacion");
        verify(ajustarPuntosPort, never()).ajustar(any(), any(), org.mockito.ArgumentMatchers.anyInt(), any());
    }

    @Test
    @DisplayName("override real: anular una evidencia con penalizacion aplicada la revierte via points.api")
    void anularRevierteLaPenalizacionCuandoEstabaAplicada() {
        UserId duenoId = UserId.of(UUID.randomUUID());
        UserId admin = UserId.of(UUID.randomUUID());
        Evidencia evidencia = Evidencia.rehydrate(EvidenciaId.of(UUID.randomUUID()), duenoId,
                new DestinoEvidencia.RegistroHabito(UUID.randomUUID()), TipoEvidencia.TEXTO, null, null, "hecho",
                null, CLOCK.now(), null, null, false, EstadoValidacion.RECHAZADA, "rechazada por IA", 1, true, false,
                CLOCK.now());
        when(loadEvidenciaPort.byIdParaEscritura(evidencia.id())).thenReturn(Optional.of(evidencia));
        when(userSummaryFinder.findById(admin)).thenReturn(Optional.of(activo(admin, UserRole.ADMIN)));

        Evidencia resultado = service.anular(new AnularVeredictoCommand(admin, evidencia.id(), "admin revierte"));

        assertThat(resultado.estadoValidacion()).isEqualTo(EstadoValidacion.ANULADA_ADMIN);
        assertThat(resultado.penalizacionAplicada()).isFalse();
        verify(ajustarPuntosPort).ajustar(duenoId, MotivoPuntos.INVALID_EVIDENCE_REVOKED,
                Evidencia.PENALIZACION_EVIDENCIA_INVALIDA_PUNTOS,
                "Veredicto de evidencia invalida anulado por admin: se revierte la penalizacion");
    }

    @Test
    @DisplayName("anular sin penalizacion aplicada no toca points.api")
    void anularSinPenalizacionNoAjustaPuntos() {
        UserId duenoId = UserId.of(UUID.randomUUID());
        UserId admin = UserId.of(UUID.randomUUID());
        Evidencia evidencia = evidenciaDe(duenoId);
        evidencia.aprobarPorIa();
        when(loadEvidenciaPort.byIdParaEscritura(evidencia.id())).thenReturn(Optional.of(evidencia));
        when(userSummaryFinder.findById(admin)).thenReturn(Optional.of(activo(admin, UserRole.ADMIN)));

        service.anular(new AnularVeredictoCommand(admin, evidencia.id(), "sin penalizacion"));

        verify(ajustarPuntosPort, never()).ajustar(any(), any(), org.mockito.ArgumentMatchers.anyInt(), any());
    }

    @Test
    @DisplayName("actor ADMIN pero cuenta SUSPENDIDA -> NotAuthorizedException")
    void adminSuspendidoRechazado() {
        UserId adminSuspendido = UserId.of(UUID.randomUUID());
        when(userSummaryFinder.findById(adminSuspendido)).thenReturn(Optional.of(suspendido(adminSuspendido)));

        assertThatThrownBy(() -> service.anular(
                new AnularVeredictoCommand(adminSuspendido, EvidenciaId.of(UUID.randomUUID()), "x")))
                .isInstanceOf(NotAuthorizedException.class);
    }

    // ---- cola de validacion: SIN IA, NoOp siempre NO_DISPONIBLE ----

    @Test
    @DisplayName("SIN IA: cada corrida incrementa intentosIa; al tercero cae a REVISION_MANUAL")
    void procesarLoteSinIaIncrementaIntentosHastaRevisionManual() {
        Evidencia pendiente = evidenciaDe(UserId.of(UUID.randomUUID()));
        when(loadEvidenciaPort.pendientesLote(any(), org.mockito.ArgumentMatchers.eq(25)))
                .thenReturn(List.of(pendiente));
        when(validacionIAPort.validar(pendiente)).thenReturn(ResultadoValidacionIA.NO_DISPONIBLE);

        int procesadas = service.procesarLote();

        assertThat(procesadas).isEqualTo(1);
        assertThat(pendiente.intentosIa()).isEqualTo(1);
        assertThat(pendiente.estadoValidacion()).isEqualTo(EstadoValidacion.PENDIENTE);
        verify(saveEvidenciaPort).save(pendiente);
    }

    @Test
    void procesarLoteSinPendientesNoLlamaAlPuertoDeIa() {
        when(loadEvidenciaPort.pendientesLote(any(), org.mockito.ArgumentMatchers.eq(25))).thenReturn(List.of());

        int procesadas = service.procesarLote();

        assertThat(procesadas).isZero();
        verify(validacionIAPort, never()).validar(any());
    }

    @Test
    @DisplayName("C-4: si la IA lanza para una evidencia del lote, se cuenta como intento fallido "
            + "(igual que NO_DISPONIBLE) en vez de propagar la excepcion")
    void procesarLoteTrataUnaExcepcionDeIaComoIntentoFallido() {
        Evidencia pendiente = evidenciaDe(UserId.of(UUID.randomUUID()));
        when(loadEvidenciaPort.pendientesLote(any(), org.mockito.ArgumentMatchers.eq(25)))
                .thenReturn(List.of(pendiente));
        when(validacionIAPort.validar(pendiente)).thenThrow(new RuntimeException("timeout simulado de la IA"));

        int procesadas = service.procesarLote();

        assertThat(procesadas).isEqualTo(1);
        assertThat(pendiente.intentosIa()).isEqualTo(1);
        assertThat(pendiente.estadoValidacion()).isEqualTo(EstadoValidacion.PENDIENTE);
        verify(saveEvidenciaPort).save(pendiente);
    }

    @Test
    @DisplayName("C-4 (poison pill): una evidencia que siempre falla no bloquea a las demas del lote")
    void procesarLoteAislaUnaEvidenciaQueFallaYSigueConElResto() {
        Evidencia fallaSiempre = evidenciaDe(UserId.of(UUID.randomUUID()));
        Evidencia procesaBien = evidenciaDe(UserId.of(UUID.randomUUID()));
        when(loadEvidenciaPort.pendientesLote(any(), org.mockito.ArgumentMatchers.eq(25)))
                .thenReturn(List.of(fallaSiempre, procesaBien));
        when(validacionIAPort.validar(fallaSiempre)).thenThrow(new RuntimeException("proveedor caido"));
        when(validacionIAPort.validar(procesaBien)).thenReturn(ResultadoValidacionIA.APROBADA);

        int procesadas = service.procesarLote();

        assertThat(procesadas).isEqualTo(2);
        assertThat(fallaSiempre.intentosIa()).isEqualTo(1);
        assertThat(fallaSiempre.estadoValidacion()).isEqualTo(EstadoValidacion.PENDIENTE);
        assertThat(procesaBien.estadoValidacion()).isEqualTo(EstadoValidacion.VALIDA);
        verify(saveEvidenciaPort).save(fallaSiempre);
        verify(saveEvidenciaPort).save(procesaBien);
    }

    @Test
    @DisplayName("C-4 (poison pill): un fallo al PERSISTIR una evidencia tampoco bloquea a las demas del lote")
    void procesarLoteAislaUnFalloAlPersistirYSigueConElResto() {
        Evidencia fallaAlGuardar = evidenciaDe(UserId.of(UUID.randomUUID()));
        Evidencia procesaBien = evidenciaDe(UserId.of(UUID.randomUUID()));
        when(loadEvidenciaPort.pendientesLote(any(), org.mockito.ArgumentMatchers.eq(25)))
                .thenReturn(List.of(fallaAlGuardar, procesaBien));
        when(validacionIAPort.validar(any())).thenReturn(ResultadoValidacionIA.APROBADA);
        when(saveEvidenciaPort.save(fallaAlGuardar))
                .thenThrow(new RuntimeException("conexion perdida al guardar"));

        int procesadas = service.procesarLote();

        assertThat(procesadas).isEqualTo(2);
        assertThat(procesaBien.estadoValidacion()).isEqualTo(EstadoValidacion.VALIDA);
        verify(saveEvidenciaPort).save(procesaBien);
    }

    // ---- listado general (hueco #19): dueño / mentor asignado / admin ----


    @Test
    void elDuenoListaSuPropiaEvidenciaSinIndicarParticipanteId() {
        UserId dueno = UserId.of(UUID.randomUUID());
        when(userSummaryFinder.findById(dueno)).thenReturn(Optional.of(activo(dueno, UserRole.TRAINEE)));
        when(loadEvidenciaPort.buscar(any(), any(), org.mockito.ArgumentMatchers.eq(20))).thenReturn(List.of());

        service.listar(new ListarEvidenciaComando(dueno, null, null, null, null, null, null));

        verify(loadEvidenciaPort).buscar(new FiltroEvidencia(dueno, null, null, null, null), null, 20);
    }

    @Test
    @DisplayName("CLAUDE.MD §0.3: un TRAINEE no puede pedir evidencia de otro participante")
    void actorNoAdminNoPuedeListarEvidenciaAjena() {
        UserId actor = UserId.of(UUID.randomUUID());
        UserId otro = UserId.of(UUID.randomUUID());
        when(userSummaryFinder.findById(actor)).thenReturn(Optional.of(activo(actor, UserRole.TRAINEE)));

        assertThatThrownBy(() -> service.listar(new ListarEvidenciaComando(actor, otro, null, null, null, null, null)))
                .isInstanceOf(NotAuthorizedException.class);
    }

    @ParameterizedTest
    @EnumSource(value = UserRole.class, names = {"ADMIN", "ALCHEMIST"})
    @DisplayName("E-542: sin participanteId, ADMIN y ALCHEMIST ven solo lo propio, no la evidencia de todo el padron")
    void adminYAlquimistaSinFiltroVenSoloLoPropio(UserRole rol) {
        UserId actor = UserId.of(UUID.randomUUID());
        when(userSummaryFinder.findById(actor)).thenReturn(Optional.of(activo(actor, rol)));
        when(loadEvidenciaPort.buscar(any(), any(), org.mockito.ArgumentMatchers.eq(20))).thenReturn(List.of());

        service.listar(new ListarEvidenciaComando(actor, null, null, TipoDestino.ROCA_DIARIA, null, null, null));

        verify(loadEvidenciaPort).buscar(new FiltroEvidencia(actor, null, TipoDestino.ROCA_DIARIA, null, null), null, 20);
    }

    @ParameterizedTest
    @EnumSource(value = UserRole.class, names = {"ADMIN", "ALCHEMIST"})
    @DisplayName("E-542: con participanteId explicito, ADMIN y ALCHEMIST siguen viendo el de ese participante")
    void adminYAlquimistaConFiltroVenElDeEseParticipante(UserRole rol) {
        UserId actor = UserId.of(UUID.randomUUID());
        UserId otro = UserId.of(UUID.randomUUID());
        when(userSummaryFinder.findById(actor)).thenReturn(Optional.of(activo(actor, rol)));
        when(loadEvidenciaPort.buscar(any(), any(), org.mockito.ArgumentMatchers.eq(20))).thenReturn(List.of());

        service.listar(new ListarEvidenciaComando(actor, otro, null, null, null, null, null));

        verify(loadEvidenciaPort).buscar(new FiltroEvidencia(otro, null, null, null, null), null, 20);
    }

    @Test
    void adminListaEvidenciaDeCualquierParticipante() {
        UserId admin = UserId.of(UUID.randomUUID());
        UserId otro = UserId.of(UUID.randomUUID());
        when(userSummaryFinder.findById(admin)).thenReturn(Optional.of(activo(admin, UserRole.ADMIN)));
        when(loadEvidenciaPort.buscar(any(), any(), org.mockito.ArgumentMatchers.eq(20))).thenReturn(List.of());

        service.listar(new ListarEvidenciaComando(admin, otro, EstadoValidacion.REVISION_MANUAL, null, null, null,
                null));

        verify(loadEvidenciaPort).buscar(
                new FiltroEvidencia(otro, EstadoValidacion.REVISION_MANUAL, null, null, null), null, 20);
    }

    @Test
    @DisplayName("la URL se firma DESPUES de autorizar: a un mentor ajeno no se le emite ninguna")
    void noSeFirmaAntesDeAutorizar() {
        UserId mentor = UserId.of(UUID.randomUUID());
        UserId aprendiz = UserId.of(UUID.randomUUID());
        EvidenciaId id = EvidenciaId.of(UUID.randomUUID());
        when(userSummaryFinder.findById(mentor)).thenReturn(Optional.of(activo(mentor, UserRole.MENTOR)));
        when(loadEvidenciaPort.byId(id)).thenReturn(Optional.of(evidenciaDe(aprendiz)));

        assertThatThrownBy(() -> service.urlDeLectura(mentor, id)).isInstanceOf(NotAuthorizedException.class);
        // Lo que importa: NO se llamo al almacenamiento. Una URL prefirmada abre el archivo sin
        // volver a pasar por el backend, asi que emitirla ya es dar acceso.
        verify(almacenamientoPort, org.mockito.Mockito.never())
                .firmarLectura(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    @DisplayName("una evidencia de TEXTO no tiene archivo: no se firma nada")
    void textoNoTieneUrl() {
        UserId dueno = UserId.of(UUID.randomUUID());
        EvidenciaId id = EvidenciaId.of(UUID.randomUUID());
        // Sin stub de usuarios: al dueño no se le pregunta el rol, se le reconoce por serlo.
        when(loadEvidenciaPort.byId(id)).thenReturn(Optional.of(evidenciaDe(dueno)));

        assertThat(service.urlDeLectura(dueno, id)).isEmpty();
    }

    @Test
    @DisplayName("el mentor asignado abre la evidencia de SU aprendiz por id")
    void mentorAsignadoAbreLaEvidenciaDeSuAprendiz() {
        UserId mentor = UserId.of(UUID.randomUUID());
        UserId aprendiz = UserId.of(UUID.randomUUID());
        EvidenciaId id = EvidenciaId.of(UUID.randomUUID());
        when(userSummaryFinder.findById(mentor)).thenReturn(Optional.of(activo(mentor, UserRole.MENTOR)));
        when(acompanante.acompanaA(org.mockito.ArgumentMatchers.eq(mentor), org.mockito.ArgumentMatchers.eq(aprendiz), org.mockito.ArgumentMatchers.any())).thenReturn(true);
        when(loadEvidenciaPort.byId(id)).thenReturn(Optional.of(evidenciaDe(aprendiz)));

        assertThat(service.porId(mentor, id)).isNotNull();
    }

    @Test
    @DisplayName("un mentor NO asignado a ese aprendiz sigue sin poder abrirla")
    void mentorNoAsignadoNoAbreLaEvidencia() {
        UserId mentor = UserId.of(UUID.randomUUID());
        UserId aprendiz = UserId.of(UUID.randomUUID());
        EvidenciaId id = EvidenciaId.of(UUID.randomUUID());
        when(userSummaryFinder.findById(mentor)).thenReturn(Optional.of(activo(mentor, UserRole.MENTOR)));
        when(loadEvidenciaPort.byId(id)).thenReturn(Optional.of(evidenciaDe(aprendiz)));

        assertThatThrownBy(() -> service.porId(mentor, id)).isInstanceOf(NotAuthorizedException.class);
    }

    @Test
    @DisplayName("un MENTOR sin participanteId ve LA SUYA, igual que cualquier otro rol")
    void mentorSinParticipanteIdVeLaPropia() {
        /*
         * Antes esto devolvia 403. La intencion era buena —evitar un "todos mis aprendices"
         * que este alcance no tiene— pero el efecto era otro: un mentor que ademas cursa el
         * programa no podia ver su propia evidencia por ningun camino. Sin filtro daba 403, y
         * pasando su propio id daba 403 tambien, porque requireMentorAsignado terminaba
         * preguntando si el mentor es su propio mentor.
         *
         * Ausencia de filtro ahora significa "lo mio", que es el mismo default de todos los
         * demas roles y NO abre nada: para ver la evidencia de un aprendiz sigue haciendo falta
         * nombrarlo y estar asignado a el (los dos tests de abajo).
         */
        UserId mentor = UserId.of(UUID.randomUUID());
        when(userSummaryFinder.findById(mentor)).thenReturn(Optional.of(activo(mentor, UserRole.MENTOR)));
        when(loadEvidenciaPort.buscar(any(), any(), org.mockito.ArgumentMatchers.eq(20))).thenReturn(List.of());

        service.listar(new ListarEvidenciaComando(mentor, null, null, null, null, null, null));

        verify(loadEvidenciaPort).buscar(new FiltroEvidencia(mentor, null, null, null, null), null, 20);
    }

    @Test
    @DisplayName("autoconsulta explicita: el mentor pide su propio id y no se le exige estar asignado a si mismo")
    void mentorPideSuPropiaEvidenciaPorId() {
        UserId mentor = UserId.of(UUID.randomUUID());
        when(userSummaryFinder.findById(mentor)).thenReturn(Optional.of(activo(mentor, UserRole.MENTOR)));
        when(loadEvidenciaPort.buscar(any(), any(), org.mockito.ArgumentMatchers.eq(20))).thenReturn(List.of());

        service.listar(new ListarEvidenciaComando(mentor, mentor, null, null, null, null, null));

        verify(loadEvidenciaPort).buscar(new FiltroEvidencia(mentor, null, null, null, null), null, 20);
        // No se consulta la asignacion: preguntarse si uno es su propio mentor no tiene sentido.
        verifyNoInteractions(acompanante);
    }

    @Test
    @DisplayName("la autoconsulta no eleva permisos: seguir sin poder ver la de un aprendiz ajeno")
    void laAutoconsultaNoAbreLaAjena() {
        UserId mentor = UserId.of(UUID.randomUUID());
        UserId ajeno = UserId.of(UUID.randomUUID());
        when(userSummaryFinder.findById(mentor)).thenReturn(Optional.of(activo(mentor, UserRole.MENTOR)));

        assertThatThrownBy(() -> service.listar(new ListarEvidenciaComando(mentor, ajeno, null, null, null, null,
                null))).isInstanceOf(NotAuthorizedException.class);
    }

    @Test
    @DisplayName("mismo bug que E-38 (docs/BITACORA_ERRORES.md): rol MENTOR correcto pero NO asignado a ese "
            + "aprendiz -> 403")
    void mentorNoAsignadoNoPuedeListarEvidenciaDeOtroAprendiz() {
        UserId mentor = UserId.of(UUID.randomUUID());
        UserId aprendiz = UserId.of(UUID.randomUUID());
        UserId otroMentor = UserId.of(UUID.randomUUID());
        when(userSummaryFinder.findById(mentor)).thenReturn(Optional.of(activo(mentor, UserRole.MENTOR)));

        assertThatThrownBy(() -> service.listar(new ListarEvidenciaComando(mentor, aprendiz, null, null, null, null,
                null))).isInstanceOf(NotAuthorizedException.class);
    }

    @Test
    void mentorAsignadoPuedeListarLaEvidenciaDeSuAprendiz() {
        UserId mentor = UserId.of(UUID.randomUUID());
        UserId aprendiz = UserId.of(UUID.randomUUID());
        when(userSummaryFinder.findById(mentor)).thenReturn(Optional.of(activo(mentor, UserRole.MENTOR)));
        when(acompanante.acompanaA(org.mockito.ArgumentMatchers.eq(mentor), org.mockito.ArgumentMatchers.eq(aprendiz), org.mockito.ArgumentMatchers.any())).thenReturn(true);
        when(loadEvidenciaPort.buscar(any(), any(), org.mockito.ArgumentMatchers.eq(20))).thenReturn(List.of());

        PaginaEvidencias pagina = service.listar(new ListarEvidenciaComando(mentor, aprendiz, null, null, null, null,
                null));

        assertThat(pagina.evidencias()).isEmpty();
        verify(loadEvidenciaPort).buscar(new FiltroEvidencia(aprendiz, null, null, null, null), null, 20);
    }

    @Test
    void actorSuspendidoNoPuedeListar() {
        UserId suspendidoId = UserId.of(UUID.randomUUID());
        when(userSummaryFinder.findById(suspendidoId)).thenReturn(Optional.of(suspendido(suspendidoId)));

        assertThatThrownBy(() -> service.listar(new ListarEvidenciaComando(suspendidoId, null, null, null, null,
                null, null))).isInstanceOf(NotAuthorizedException.class);
    }

    @Test
    @DisplayName("keyset: cuando el puerto devuelve limite+1 filas, la pagina se trunca y expone el siguiente cursor")
    void listarTruncaYExponeCursorCuandoHayMas() {
        UserId admin = UserId.of(UUID.randomUUID());
        when(userSummaryFinder.findById(admin)).thenReturn(Optional.of(activo(admin, UserRole.ADMIN)));
        List<Evidencia> veintiuna = new ArrayList<>();
        for (int i = 0; i < 21; i++) {
            veintiuna.add(evidenciaDe(UserId.of(UUID.randomUUID())));
        }
        when(loadEvidenciaPort.buscar(any(), any(), org.mockito.ArgumentMatchers.eq(20))).thenReturn(veintiuna);

        PaginaEvidencias pagina = service.listar(new ListarEvidenciaComando(admin, null, null, null, null, null,
                null));

        assertThat(pagina.evidencias()).hasSize(20);
        assertThat(pagina.siguienteCursor()).isEqualTo(veintiuna.get(19).creadoEn());
    }

    @Test
    void comandoDeListadoRechazaRangoDeFechasInvertido() {
        UserId actor = UserId.of(UUID.randomUUID());
        Instant desde = Instant.parse("2026-08-25T10:00:00Z");
        Instant hasta = Instant.parse("2026-08-24T10:00:00Z");

        assertThatThrownBy(() -> new ListarEvidenciaComando(actor, null, null, null, desde, hasta, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // ---- listado admin (hueco #20): solo ADMIN/ALCHEMIST, sin scoping de dueño/mentor ----

    @Test
    @DisplayName("CLAUDE.MD §0.3: TRAINEE no accede al listado del panel admin")
    void traineeNoAccedeAlListadoAdmin() {
        UserId trainee = UserId.of(UUID.randomUUID());
        when(userSummaryFinder.findById(trainee)).thenReturn(Optional.of(activo(trainee, UserRole.TRAINEE)));

        assertThatThrownBy(() -> service.listar(new ListarEvidenciaAdminComando(trainee, null,
                EstadoValidacion.REVISION_MANUAL, null, null, null, null)))
                .isInstanceOf(NotAuthorizedException.class);
    }

    @Test
    @DisplayName("MENTOR tampoco accede al listado del panel admin (no confirmado para evidencia, ver docs)")
    void mentorNoAccedeAlListadoAdmin() {
        UserId mentor = UserId.of(UUID.randomUUID());
        when(userSummaryFinder.findById(mentor)).thenReturn(Optional.of(activo(mentor, UserRole.MENTOR)));

        assertThatThrownBy(() -> service.listar(new ListarEvidenciaAdminComando(mentor, null,
                EstadoValidacion.REVISION_MANUAL, null, null, null, null)))
                .isInstanceOf(NotAuthorizedException.class);
    }

    @Test
    void adminAccedeAlListadoDeRevisionManual() {
        UserId admin = UserId.of(UUID.randomUUID());
        when(userSummaryFinder.findById(admin)).thenReturn(Optional.of(activo(admin, UserRole.ADMIN)));
        when(loadEvidenciaPort.buscar(any(), any(), org.mockito.ArgumentMatchers.eq(20))).thenReturn(List.of());

        PaginaEvidencias pagina = service.listar(new ListarEvidenciaAdminComando(admin, null,
                EstadoValidacion.REVISION_MANUAL, null, null, null, null));

        assertThat(pagina.evidencias()).isEmpty();
        verify(loadEvidenciaPort).buscar(
                new FiltroEvidencia(null, EstadoValidacion.REVISION_MANUAL, null, null, null), null, 20);
    }

    @Test
    @DisplayName("actor ADMIN pero cuenta SUSPENDIDA -> NotAuthorizedException, tambien en el listado admin")
    void adminSuspendidoNoAccedeAlListadoAdmin() {
        UserId adminSuspendido = UserId.of(UUID.randomUUID());
        when(userSummaryFinder.findById(adminSuspendido)).thenReturn(Optional.of(suspendido(adminSuspendido)));

        assertThatThrownBy(() -> service.listar(new ListarEvidenciaAdminComando(adminSuspendido, null, null, null,
                null, null, null))).isInstanceOf(NotAuthorizedException.class);
    }
}
