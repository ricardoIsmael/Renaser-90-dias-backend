package com.renaser.os.moderacion.application.services;

import com.renaser.os.chat.api.MensajesDeChatDenunciables;
import com.renaser.os.community.api.ContenidoDelMuroFinder;
import com.renaser.os.community.api.ContenidoDelMuroFinder.ContenidoDelMuro;
import com.renaser.os.community.api.OcultadorDelMuro;
import com.renaser.os.moderacion.api.ContenidoOcultadoPorModeracionEvent;
import com.renaser.os.moderacion.api.DenunciaPorAtenderEvent;
import com.renaser.os.moderacion.application.ports.in.DenunciarUseCase.DenunciarCommand;
import com.renaser.os.moderacion.application.ports.out.DenunciasPort;
import com.renaser.os.moderacion.application.ports.out.DenunciasPort.CasoDeDenuncia;
import com.renaser.os.moderacion.application.ports.out.DenunciasPort.NuevaDenuncia;
import com.renaser.os.moderacion.application.ports.out.DenunciasPort.ResultadoDelRegistro;
import com.renaser.os.moderacion.domain.model.MotivoDeDenuncia;
import com.renaser.os.moderacion.domain.model.TipoDeObjetoDenunciado;
import com.renaser.os.shared.domain.Clock;
import com.renaser.os.shared.domain.IdGenerator;
import com.renaser.os.shared.domain.NotAuthorizedException;
import com.renaser.os.shared.domain.RechazoConCodigoException;
import com.renaser.os.shared.domain.UserId;
import com.renaser.os.users.api.AlcanceDeFormacionFinder;
import com.renaser.os.users.api.UserRole;
import com.renaser.os.users.api.UserStatus;
import com.renaser.os.users.api.UserSummary;
import com.renaser.os.users.api.UserSummaryFinder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DenunciaServiceTest {

    // 01:25 UTC: de madrugada UTC, el día anterior en Lima; todo es por instantes.
    private static final Instant AHORA = Instant.parse("2026-11-30T01:25:00Z");

    private final DenunciasPort denuncias = mock(DenunciasPort.class);
    private final ContenidoDelMuroFinder muro = mock(ContenidoDelMuroFinder.class);
    private final MensajesDeChatDenunciables chat = mock(MensajesDeChatDenunciables.class);
    private final OcultadorDelMuro ocultador = mock(OcultadorDelMuro.class);
    private final UserSummaryFinder usuarios = mock(UserSummaryFinder.class);
    private final AlcanceDeFormacionFinder formaciones = mock(AlcanceDeFormacionFinder.class);
    private final DestinatariosDeModeracion destinatarios = mock(DestinatariosDeModeracion.class);
    private final org.springframework.context.ApplicationEventPublisher eventos = mock(org.springframework.context.ApplicationEventPublisher.class);
    private final IdGenerator ids = mock(IdGenerator.class);
    private final Clock clock = mock(Clock.class);
    private final ParametrosDeModeracion parametros = new ParametrosDeModeracion(3, Duration.ofHours(24), Duration.ofHours(12), 20, 5, 30, 1,
            "renaserlab@gmail.com", false);
    private final DenunciaService servicio = new DenunciaService(denuncias, muro, chat, ocultador, usuarios, formaciones, destinatarios, eventos, ids,
            clock, parametros);

    private final UserId denunciante = UserId.of(UUID.randomUUID());
    private final UserId autor = UserId.of(UUID.randomUUID());
    private final UUID publicacion = UUID.randomUUID();
    private final UUID caso = UUID.randomUUID();

    @BeforeEach
    void preparar() {
        when(clock.now()).thenReturn(AHORA);
        when(ids.newId()).thenAnswer(i -> UUID.randomUUID());
        persona(denunciante, UserRole.TRAINEE, UserStatus.ACTIVE);
        persona(autor, UserRole.TRAINEE, UserStatus.ACTIVE);
        when(muro.publicacionVisiblePara(publicacion, denunciante))
                .thenReturn(Optional.of(new ContenidoDelMuro(publicacion, autor, "ESCUELA", "texto", null)));
        when(destinatarios.de(any(), any())).thenReturn(List.of(UUID.randomUUID()));
        when(denuncias.registrar(any())).thenReturn(new ResultadoDelRegistro(caso, true, true));
        when(denuncias.porId(caso)).thenReturn(Optional.of(caso(false)));
        when(denuncias.motivosDe(caso)).thenReturn(List.of(MotivoDeDenuncia.ACOSO));
    }

    private void persona(UserId id, UserRole rol, UserStatus estado) {
        when(usuarios.findById(id)).thenReturn(Optional.of(new UserSummary(id, "Nombre", null, rol, estado)));
    }

    private DenunciarCommand denunciarPublicacion(MotivoDeDenuncia motivo) {
        return new DenunciarCommand(denunciante, TipoDeObjetoDenunciado.PUBLICACION, publicacion, motivo, "detalle");
    }

    private CasoDeDenuncia caso(boolean ocultadaSola) {
        return new CasoDeDenuncia(caso, "ESCUELA", TipoDeObjetoDenunciado.PUBLICACION, publicacion, null, autor, "texto", null, List.of(), 1, "ABIERTA",
                null, AHORA, AHORA.plusSeconds(86_400), null, null, ocultadaSola, 3);
    }

    // spec 061 FR-001, FR-006
    @Test
    @DisplayName("denunciar una publicación visible crea el caso con copia del texto y avisa a quienes atienden")
    void creaElCaso() {
        var resultado = servicio.denunciar(denunciarPublicacion(MotivoDeDenuncia.ACOSO));

        assertThat(resultado.yaDenunciada()).isFalse();
        ArgumentCaptor<NuevaDenuncia> nueva = ArgumentCaptor.forClass(NuevaDenuncia.class);
        verify(denuncias).registrar(nueva.capture());
        assertThat(nueva.getValue().copiaTexto()).isEqualTo("texto");
        assertThat(nueva.getValue().venceEn()).isEqualTo(AHORA.plus(Duration.ofHours(24)));
        verify(eventos).publishEvent(any(DenunciaPorAtenderEvent.class));
    }

    // spec 061 FR-004
    @Test
    @DisplayName("repetir la denuncia responde yaDenunciada y no vuelve a registrar nada")
    void esIdempotente() {
        when(denuncias.yaDenuncio(denunciante, TipoDeObjetoDenunciado.PUBLICACION, publicacion)).thenReturn(true);

        assertThat(servicio.denunciar(denunciarPublicacion(MotivoDeDenuncia.ACOSO)).yaDenunciada()).isTrue();
        verify(denuncias, never()).registrar(any());
    }

    // spec 061 FR-004
    @Test
    @DisplayName("si otra denuncia de la misma persona ganó la carrera, también responde yaDenunciada")
    void carreraDeLaMismaPersona() {
        when(denuncias.registrar(any())).thenReturn(new ResultadoDelRegistro(caso, false, false));

        assertThat(servicio.denunciar(denunciarPublicacion(MotivoDeDenuncia.ACOSO)).yaDenunciada()).isTrue();
        verify(eventos, never()).publishEvent(any());
    }

    // spec 061 FR-003
    @Test
    @DisplayName("lo que no se ve (otra formación, oculto, inexistente) es 404 como si no existiera")
    void loQueNoSeVeEs404() {
        when(muro.publicacionVisiblePara(publicacion, denunciante)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> servicio.denunciar(denunciarPublicacion(MotivoDeDenuncia.ACOSO))).isInstanceOf(NoSuchElementException.class);
        verify(denuncias, never()).registrar(any());
    }

    // spec 061 FR-001
    @Test
    @DisplayName("no se puede denunciar lo propio")
    void noLoPropio() {
        when(muro.publicacionVisiblePara(publicacion, denunciante))
                .thenReturn(Optional.of(new ContenidoDelMuro(publicacion, denunciante, "ESCUELA", "mío", null)));

        assertThatThrownBy(() -> servicio.denunciar(denunciarPublicacion(MotivoDeDenuncia.ACOSO)))
                .isInstanceOfSatisfying(RechazoConCodigoException.class, e -> assertThat(e.codigo()).isEqualTo("NO_PUEDES_DENUNCIARTE"));
    }

    // spec 061 FR-008
    @Test
    @DisplayName("pasado el tope diario responde 429 TOPE_DE_DENUNCIAS")
    void tope() {
        when(denuncias.denunciasDesde(denunciante, AHORA.minus(Duration.ofDays(1)))).thenReturn(20L);

        assertThatThrownBy(() -> servicio.denunciar(denunciarPublicacion(MotivoDeDenuncia.ACOSO)))
                .isInstanceOfSatisfying(RechazoConCodigoException.class, e -> {
                    assertThat(e.estado()).isEqualTo(429);
                    assertThat(e.codigo()).isEqualTo("TOPE_DE_DENUNCIAS");
                });
    }

    // spec 061 FR-036
    @Test
    @DisplayName("una cuenta suspendida no denuncia (403)")
    void suspendida() {
        persona(denunciante, UserRole.TRAINEE, UserStatus.SUSPENDED);

        assertThatThrownBy(() -> servicio.denunciar(denunciarPublicacion(MotivoDeDenuncia.ACOSO))).isInstanceOf(NotAuthorizedException.class);
    }

    // spec 061 FR-010, SC-006
    @Test
    @DisplayName("la tercera persona con peso oculta la publicación sola, la sube a primera y avisa a su autor")
    void ocultaSolaAlTercero() {
        when(denuncias.personasConPeso(caso)).thenReturn(3);
        when(ocultador.ocultarPublicacion(publicacion)).thenReturn(true);

        servicio.denunciar(denunciarPublicacion(MotivoDeDenuncia.ACOSO));

        verify(ocultador).ocultarPublicacion(publicacion);
        verify(denuncias).marcarOcultadaSola(caso);
        verify(eventos).publishEvent(any(ContenidoOcultadoPorModeracionEvent.class));
    }

    // spec 061 FR-010 (decisión del 30/11: apagado por omisión)
    @Test
    @DisplayName("con el umbral en 0 (apagado) nada se oculta solo por muchas denuncias que haya")
    void conElUmbralEnCeroNadaSeOcultaSolo() {
        var apagado = new ParametrosDeModeracion(0, Duration.ofHours(24), Duration.ofHours(12), 20, 5, 30, 1, "renaserlab@gmail.com", true);
        var sinOcultarSolo = new DenunciaService(denuncias, muro, chat, ocultador, usuarios, formaciones, destinatarios, eventos, ids, clock, apagado);
        when(denuncias.personasConPeso(caso)).thenReturn(50);

        sinOcultarSolo.denunciar(denunciarPublicacion(MotivoDeDenuncia.ACOSO));

        verify(ocultador, never()).ocultarPublicacion(any());
        verify(denuncias, never()).marcarOcultadaSola(any());
    }

    // spec 061 FR-010
    @Test
    @DisplayName("con dos personas todavía no se oculta")
    void conDosNoSeOculta() {
        when(denuncias.personasConPeso(caso)).thenReturn(2);

        servicio.denunciar(denunciarPublicacion(MotivoDeDenuncia.ACOSO));

        verify(ocultador, never()).ocultarPublicacion(any());
    }

    // spec 061 FR-010
    @Test
    @DisplayName("«sospecho que es menor de edad» nunca se oculta sola: solo sube de prioridad")
    void menorDeEdadNoSeOcultaSola() {
        when(denuncias.personasConPeso(caso)).thenReturn(5);
        when(denuncias.motivosDe(caso)).thenReturn(List.of(MotivoDeDenuncia.MENOR_DE_EDAD, MotivoDeDenuncia.ACOSO));

        servicio.denunciar(denunciarPublicacion(MotivoDeDenuncia.MENOR_DE_EDAD));

        verify(ocultador, never()).ocultarPublicacion(any());
    }

    // spec 061 FR-010
    @Test
    @DisplayName("nunca se oculta sola una publicación de Administración, mentor, guía ni líder")
    void loDelPersonalNoSeOcultaSolo() {
        persona(autor, UserRole.MENTOR, UserStatus.ACTIVE);
        when(denuncias.personasConPeso(caso)).thenReturn(9);

        servicio.denunciar(denunciarPublicacion(MotivoDeDenuncia.ACOSO));

        verify(ocultador, never()).ocultarPublicacion(any());
    }

    // spec 061 FR-011
    @Test
    @DisplayName("un caso que Administración ya revisó (ocultado sola antes) no se vuelve a ocultar sola")
    void noSeVuelveAOcultar() {
        when(denuncias.personasConPeso(caso)).thenReturn(4);
        when(denuncias.porId(caso)).thenReturn(Optional.of(caso(true)));

        servicio.denunciar(denunciarPublicacion(MotivoDeDenuncia.ACOSO));

        verify(ocultador, never()).ocultarPublicacion(any());
        verify(denuncias, never()).marcarOcultadaSola(any());
    }

    // spec 061 FR-009
    @Test
    @DisplayName("quien acumula 5 denuncias desestimadas en 30 días denuncia con peso 0")
    void pesoCero() {
        when(denuncias.desestimadasDesde(denunciante, AHORA.minus(Duration.ofDays(30)))).thenReturn(5L);

        servicio.denunciar(denunciarPublicacion(MotivoDeDenuncia.ACOSO));

        ArgumentCaptor<NuevaDenuncia> nueva = ArgumentCaptor.forClass(NuevaDenuncia.class);
        verify(denuncias).registrar(nueva.capture());
        assertThat(nueva.getValue().peso()).isZero();
    }

    // spec 061 FR-002
    @Test
    @DisplayName("un detalle de más de 500 caracteres es 400 DETALLE_MUY_LARGO")
    void detalleLargo() {
        var largo = new DenunciarCommand(denunciante, TipoDeObjetoDenunciado.PUBLICACION, publicacion, MotivoDeDenuncia.OTRO, "x".repeat(501));

        assertThatThrownBy(() -> servicio.denunciar(largo))
                .isInstanceOfSatisfying(RechazoConCodigoException.class, e -> assertThat(e.codigo()).isEqualTo("DETALLE_MUY_LARGO"));
        verify(ocultador, never()).ocultarPublicacion(any());
    }
}
