package com.renaser.os.moderacion.application.services;

import com.renaser.os.moderacion.application.ports.in.BandejaDeDenunciasUseCase.DetalleDeDenuncia;
import com.renaser.os.moderacion.application.ports.out.DenunciasPort;
import com.renaser.os.moderacion.application.ports.out.DenunciasPort.CasoDeDenuncia;
import com.renaser.os.moderacion.domain.model.ContextoDeMensaje;
import com.renaser.os.moderacion.domain.model.MotivoConCantidad;
import com.renaser.os.moderacion.domain.model.MotivoDeDenuncia;
import com.renaser.os.moderacion.domain.model.TipoDeObjetoDenunciado;
import com.renaser.os.shared.application.ports.out.AlmacenamientoPort;
import com.renaser.os.shared.domain.Clock;
import com.renaser.os.shared.domain.NotAuthorizedException;
import com.renaser.os.shared.domain.UserId;
import com.renaser.os.users.api.UserRole;
import com.renaser.os.users.api.UserStatus;
import com.renaser.os.users.api.UserSummary;
import com.renaser.os.users.api.UserSummaryFinder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.time.Instant;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BandejaDeDenunciasServiceTest {

    private static final Instant AHORA = Instant.parse("2026-11-30T01:25:00Z");

    private final DenunciasPort denuncias = mock(DenunciasPort.class);
    private final UserSummaryFinder usuarios = mock(UserSummaryFinder.class);
    private final Clock clock = mock(Clock.class);
    private final BandejaDeDenunciasService servicio = new BandejaDeDenunciasService(denuncias, new GuardiaDeDenuncias(usuarios, denuncias), usuarios,
            mock(AlmacenamientoPort.class), clock);

    private final UserId admin = UserId.of(UUID.randomUUID());
    private final UserId denunciado = UserId.of(UUID.randomUUID());
    private final UserId denunciante = UserId.of(UUID.randomUUID());
    private final UUID caso = UUID.randomUUID();

    @BeforeEach
    void preparar() {
        when(clock.now()).thenReturn(AHORA);
        persona(admin, UserRole.ADMIN, UserStatus.ACTIVE);
        persona(denunciado, UserRole.TRAINEE, UserStatus.ACTIVE);
    }

    private void persona(UserId id, UserRole rol, UserStatus estado) {
        when(usuarios.findById(id)).thenReturn(Optional.of(new UserSummary(id, "Nombre " + id.value(), null, rol, estado)));
    }

    private CasoDeDenuncia casoDeMensaje() {
        return new CasoDeDenuncia(caso, "ESCUELA", TipoDeObjetoDenunciado.MENSAJE, UUID.randomUUID(), UUID.randomUUID(), denunciado, "texto", null,
                List.of(new ContextoDeMensaje("anterior", "TEXTO", true, AHORA)), 0, "ABIERTA", null, AHORA, AHORA.plusSeconds(3_600), null, null, false, 2);
    }

    // spec 061 FR-032, FR-036
    @ParameterizedTest
    @EnumSource(value = UserRole.class, names = {"TRAINEE", "MENTOR", "TRAINEE_GUIDE", "MENTOR_LEAD"})
    @DisplayName("el aprendiz, el mentor, la guía y el líder no ven la bandeja (403), aunque el permiso todavía corra en modo sombra")
    void soloAtiendeAdministracion(UserRole rol) {
        UserId otro = UserId.of(UUID.randomUUID());
        persona(otro, rol, UserStatus.ACTIVE);

        assertThatThrownBy(() -> servicio.listar(otro, true, null, 0)).isInstanceOf(NotAuthorizedException.class);
        assertThatThrownBy(() -> servicio.ver(otro, caso)).isInstanceOf(NotAuthorizedException.class);
        verify(denuncias, never()).bandeja(any(), any(), anyInt(), anyInt());
    }

    // spec 061 FR-036
    @Test
    @DisplayName("un administrador suspendido recibe 403")
    void administradorSuspendido() {
        persona(admin, UserRole.ADMIN, UserStatus.SUSPENDED);

        assertThatThrownBy(() -> servicio.listar(admin, true, null, 0)).isInstanceOf(NotAuthorizedException.class);
    }

    // spec 061 FR-017
    @Test
    @DisplayName("un caso contra quien mira no se puede abrir (404)")
    void loPropioNoSeVe() {
        when(denuncias.porId(caso)).thenReturn(Optional.of(casoDeMensaje()));
        persona(denunciado, UserRole.ADMIN, UserStatus.ACTIVE);

        assertThatThrownBy(() -> servicio.ver(denunciado, caso)).isInstanceOf(NoSuchElementException.class);
    }

    // spec 061 FR-017
    @Test
    @DisplayName("un caso que denunció quien mira no se puede abrir (404)")
    void loQueDenuncioNoSeVe() {
        when(denuncias.porId(caso)).thenReturn(Optional.of(casoDeMensaje()));
        when(denuncias.denunciantesDe(caso)).thenReturn(List.of(admin));

        assertThatThrownBy(() -> servicio.ver(admin, caso)).isInstanceOf(NoSuchElementException.class);
    }

    // spec 061 SC-002
    @Test
    @DisplayName("en un caso de mensaje con una sola persona denunciante no se muestra lo que ella escribió; con dos o más sí")
    void detallesDeUnaSolaPersona() {
        CasoDeDenuncia con2 = casoDeMensaje();
        CasoDeDenuncia con1 = new CasoDeDenuncia(con2.id(), con2.formacion(), con2.tipo(), con2.objetivoId(), con2.conversacionId(), con2.autorDelObjetivo(),
                con2.copiaTexto(), null, con2.copiaContexto(), 0, "ABIERTA", null, AHORA, con2.venceEn(), null, null, false, 1);
        when(denuncias.denunciantesDe(caso)).thenReturn(List.of(denunciante));
        when(denuncias.detallesDe(caso)).thenReturn(List.of("me escribe sin parar"));
        when(denuncias.porId(caso)).thenReturn(Optional.of(con1));
        assertThat(servicio.ver(admin, caso).detalles()).isEmpty();

        when(denuncias.porId(caso)).thenReturn(Optional.of(con2));
        assertThat(servicio.ver(admin, caso).detalles()).containsExactly("me escribe sin parar");
    }

    // spec 061 FR-016, SC-002
    @Test
    @DisplayName("el detalle no contiene ni el id ni el nombre de quien denunció, en ninguna parte")
    void nadaDelDenunciante() {
        persona(denunciante, UserRole.TRAINEE, UserStatus.ACTIVE);
        when(denuncias.porId(caso)).thenReturn(Optional.of(casoDeMensaje()));
        when(denuncias.denunciantesDe(caso)).thenReturn(List.of(denunciante));
        when(denuncias.motivosConCantidad(caso)).thenReturn(List.of(new MotivoConCantidad(MotivoDeDenuncia.ACOSO, 1)));
        when(denuncias.detallesDe(caso)).thenReturn(List.of("me insulta"));
        when(usuarios.findByIds(any())).thenReturn(java.util.Map.of(denunciado, new UserSummary(denunciado, "Persona denunciada", null, UserRole.TRAINEE,
                UserStatus.ACTIVE)));

        DetalleDeDenuncia detalle = servicio.ver(admin, caso);

        assertThat(detalle.toString()).doesNotContain(denunciante.value().toString()).doesNotContain("Nombre " + denunciante.value());
        assertThat(detalle.resumen().personas()).isEqualTo(2);
        assertThat(detalle.resumen().denunciado().id()).isEqualTo(denunciado.value());
    }
}
