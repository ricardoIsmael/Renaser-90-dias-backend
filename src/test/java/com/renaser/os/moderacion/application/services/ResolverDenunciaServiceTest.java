package com.renaser.os.moderacion.application.services;

import com.renaser.os.chat.api.MensajesDeChatDenunciables;
import com.renaser.os.community.api.OcultadorDelMuro;
import com.renaser.os.moderacion.api.ContenidoOcultadoPorModeracionEvent;
import com.renaser.os.moderacion.api.DenunciaResueltaEvent;
import com.renaser.os.moderacion.application.ports.out.DenunciasPort;
import com.renaser.os.moderacion.application.ports.out.DenunciasPort.CasoDeDenuncia;
import com.renaser.os.moderacion.domain.model.AccionDeResolucion;
import com.renaser.os.moderacion.domain.model.TipoDeObjetoDenunciado;
import com.renaser.os.shared.domain.Clock;
import com.renaser.os.shared.domain.NotAuthorizedException;
import com.renaser.os.shared.domain.RechazoConCodigoException;
import com.renaser.os.shared.domain.UserId;
import com.renaser.os.users.api.UserRole;
import com.renaser.os.users.api.UserStatus;
import com.renaser.os.users.api.UserSummary;
import com.renaser.os.users.api.UserSummaryFinder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;

import java.time.Instant;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ResolverDenunciaServiceTest {

    private static final Instant AHORA = Instant.parse("2026-11-30T01:25:00Z");

    private final DenunciasPort denuncias = mock(DenunciasPort.class);
    private final UserSummaryFinder usuarios = mock(UserSummaryFinder.class);
    private final OcultadorDelMuro muro = mock(OcultadorDelMuro.class);
    private final MensajesDeChatDenunciables chat = mock(MensajesDeChatDenunciables.class);
    private final ApplicationEventPublisher eventos = mock(ApplicationEventPublisher.class);
    private final Clock clock = mock(Clock.class);
    private final ResolverDenunciaService servicio = new ResolverDenunciaService(denuncias, new GuardiaDeDenuncias(usuarios, denuncias), muro, chat,
            usuarios, eventos, clock);

    private final UserId admin = UserId.of(UUID.randomUUID());
    private final UserId autor = UserId.of(UUID.randomUUID());
    private final UserId denunciante = UserId.of(UUID.randomUUID());
    private final UUID caso = UUID.randomUUID();
    private final UUID objetivo = UUID.randomUUID();

    @BeforeEach
    void preparar() {
        when(clock.now()).thenReturn(AHORA);
        when(usuarios.findById(admin)).thenReturn(Optional.of(new UserSummary(admin, "Admin", null, UserRole.ADMIN, UserStatus.ACTIVE)));
        when(usuarios.findById(autor)).thenReturn(Optional.of(new UserSummary(autor, "Autor", null, UserRole.TRAINEE, UserStatus.ACTIVE)));
        when(denuncias.resolver(eq(caso), any(), eq(admin), any())).thenReturn(true);
        when(denuncias.denunciantesDe(caso)).thenReturn(List.of(denunciante));
        conCaso(TipoDeObjetoDenunciado.PUBLICACION, false);
    }

    private void conCaso(TipoDeObjetoDenunciado tipo, boolean ocultadaSola) {
        when(denuncias.porId(caso)).thenReturn(Optional.of(new CasoDeDenuncia(caso, "ESCUELA", tipo, objetivo, null, autor, "texto", null, List.of(), 1,
                "ABIERTA", null, AHORA, AHORA.plusSeconds(86_400), null, null, ocultadaSola, 2)));
    }

    // spec 061 FR-032
    @Test
    @DisplayName("un mentor no resuelve denuncias (403)")
    void mentorNo() {
        UserId mentor = UserId.of(UUID.randomUUID());
        when(usuarios.findById(mentor)).thenReturn(Optional.of(new UserSummary(mentor, "Mentor", null, UserRole.MENTOR, UserStatus.ACTIVE)));

        assertThatThrownBy(() -> servicio.resolver(mentor, caso, AccionDeResolucion.OCULTAR)).isInstanceOf(NotAuthorizedException.class);
        verify(muro, never()).ocultarPublicacion(any());
    }

    // spec 061 FR-014, FR-019
    @Test
    @DisplayName("ocultar oculta, cierra el caso con quién y qué acción, avisa al autor y a quien denunció")
    void ocultar() {
        when(muro.ocultarPublicacion(objetivo)).thenReturn(true);

        assertThat(servicio.resolver(admin, caso, AccionDeResolucion.OCULTAR)).isEqualTo(AccionDeResolucion.OCULTAR);

        verify(denuncias).resolver(caso, AccionDeResolucion.OCULTAR, admin, AHORA);
        ArgumentCaptor<Object> publicados = ArgumentCaptor.forClass(Object.class);
        verify(eventos, org.mockito.Mockito.times(2)).publishEvent(publicados.capture());
        assertThat(publicados.getAllValues()).hasAtLeastOneElementOfType(ContenidoOcultadoPorModeracionEvent.class);
        DenunciaResueltaEvent resuelta = publicados.getAllValues().stream().filter(DenunciaResueltaEvent.class::isInstance)
                .map(DenunciaResueltaEvent.class::cast).findFirst().orElseThrow();
        assertThat(resuelta.huboMedidas()).isTrue();
        assertThat(resuelta.denunciantes()).containsExactly(denunciante.value());
    }

    // spec 061 FR-014
    @Test
    @DisplayName("si el contenido ya estaba oculto, el caso queda como YA_OCULTO y no se avisa dos veces al autor")
    void yaOculto() {
        when(muro.ocultarPublicacion(objetivo)).thenReturn(false);

        assertThat(servicio.resolver(admin, caso, AccionDeResolucion.OCULTAR)).isEqualTo(AccionDeResolucion.YA_OCULTO);
        verify(eventos, never()).publishEvent(any(ContenidoOcultadoPorModeracionEvent.class));
    }

    // spec 061 FR-011, FR-019
    @Test
    @DisplayName("desestimar un ocultamiento automático restaura el contenido; el denunciante recibe «no encontramos que incumpla»")
    void desestimarRestaura() {
        conCaso(TipoDeObjetoDenunciado.COMENTARIO, true);

        servicio.resolver(admin, caso, AccionDeResolucion.DESESTIMAR);

        verify(muro).restaurarComentario(objetivo);
        ArgumentCaptor<Object> publicado = ArgumentCaptor.forClass(Object.class);
        verify(eventos).publishEvent(publicado.capture());
        assertThat(((DenunciaResueltaEvent) publicado.getValue()).huboMedidas()).isFalse();
    }

    // spec 061 FR-013
    @Test
    @DisplayName("eliminar para siempre solo vale para una publicación")
    void eliminarSoloPublicaciones() {
        conCaso(TipoDeObjetoDenunciado.COMENTARIO, false);

        assertThatThrownBy(() -> servicio.resolver(admin, caso, AccionDeResolucion.ELIMINAR))
                .isInstanceOfSatisfying(RechazoConCodigoException.class, e -> assertThat(e.codigo()).isEqualTo("ACCION_NO_VALIDA"));
        verify(muro, never()).eliminarPublicacionOculta(any(), any());
    }

    // spec 061 FR-014
    @Test
    @DisplayName("suspender exige que la cuenta ya esté suspendida: la suspensión es la que ya existe en Personas")
    void suspenderExigeLaCuentaSuspendida() {
        assertThatThrownBy(() -> servicio.resolver(admin, caso, AccionDeResolucion.SUSPENDER))
                .isInstanceOfSatisfying(RechazoConCodigoException.class, e -> assertThat(e.codigo()).isEqualTo("PERSONA_SIGUE_ACTIVA"));

        when(usuarios.findById(autor)).thenReturn(Optional.of(new UserSummary(autor, "Autor", null, UserRole.TRAINEE, UserStatus.SUSPENDED)));
        assertThat(servicio.resolver(admin, caso, AccionDeResolucion.SUSPENDER)).isEqualTo(AccionDeResolucion.SUSPENDER);
    }

    // spec 061 FR-014
    @Test
    @DisplayName("las acciones del sistema no se pueden elegir")
    void accionesDelSistema() {
        assertThatThrownBy(() -> servicio.resolver(admin, caso, AccionDeResolucion.CUENTA_SUSPENDIDA)).isInstanceOf(RechazoConCodigoException.class);
    }

    // spec 061 FR-017
    @Test
    @DisplayName("un caso contra quien mira no se puede resolver (404)")
    void loPropio() {
        when(denuncias.porId(caso)).thenReturn(Optional.of(new CasoDeDenuncia(caso, "ESCUELA", TipoDeObjetoDenunciado.PERSONA, admin.value(), null, admin,
                null, null, List.of(), 1, "ABIERTA", null, AHORA, AHORA.plusSeconds(3_600), null, null, false, 1)));

        assertThatThrownBy(() -> servicio.resolver(admin, caso, AccionDeResolucion.DESESTIMAR)).isInstanceOf(NoSuchElementException.class);
    }

    // spec 061 FR-014
    @Test
    @DisplayName("si otra persona cerró el caso a la vez, la segunda recibe 409 DENUNCIA_YA_RESUELTA")
    void dosAtendiendoALaVez() {
        when(denuncias.resolver(eq(caso), any(), eq(admin), any())).thenReturn(false);

        assertThatThrownBy(() -> servicio.resolver(admin, caso, AccionDeResolucion.DESESTIMAR))
                .isInstanceOfSatisfying(RechazoConCodigoException.class, e -> assertThat(e.codigo()).isEqualTo("DENUNCIA_YA_RESUELTA"));
        verify(eventos, never()).publishEvent(any(DenunciaResueltaEvent.class));
    }
}
