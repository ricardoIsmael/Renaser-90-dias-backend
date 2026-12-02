package com.renaser.os.moderacion.application.services;

import com.renaser.os.moderacion.application.ports.out.BloqueosPort;
import com.renaser.os.moderacion.domain.model.TipoDeBloqueo;
import com.renaser.os.shared.domain.Clock;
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

import java.time.Instant;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BloqueosServiceTest {

    private static final Instant AHORA = Instant.parse("2026-11-30T01:25:00Z");

    private final BloqueosPort bloqueos = mock(BloqueosPort.class);
    private final RelacionProtegida protegida = mock(RelacionProtegida.class);
    private final UserSummaryFinder usuarios = mock(UserSummaryFinder.class);
    private final AlcanceDeFormacionFinder formaciones = mock(AlcanceDeFormacionFinder.class);
    private final Clock clock = mock(Clock.class);
    private final BloqueosService servicio = new BloqueosService(bloqueos, protegida, usuarios, formaciones, clock);

    private final UserId yo = UserId.of(UUID.randomUUID());
    private final UserId otra = UserId.of(UUID.randomUUID());

    @BeforeEach
    void preparar() {
        when(clock.now()).thenReturn(AHORA);
        when(usuarios.findById(yo)).thenReturn(Optional.of(new UserSummary(yo, "Yo", null, UserRole.TRAINEE, UserStatus.ACTIVE)));
        when(usuarios.findById(otra)).thenReturn(Optional.of(new UserSummary(otra, "Otra", null, UserRole.TRAINEE, UserStatus.ACTIVE)));
    }

    // spec 061 FR-021, FR-023
    @Test
    @DisplayName("bloquear guarda el bloqueo")
    void bloquea() {
        servicio.bloquear(yo, otra, TipoDeBloqueo.BLOQUEO);

        verify(bloqueos).guardar(yo, otra, TipoDeBloqueo.BLOQUEO, AHORA);
    }

    // spec 061 FR-024, SC-004
    @Test
    @DisplayName("no se puede bloquear del todo a quien te acompaña: 409 RELACION_PROTEGIDA y no se guarda nada")
    void relacionProtegida() {
        when(protegida.entre(yo, otra)).thenReturn(true);

        assertThatThrownBy(() -> servicio.bloquear(yo, otra, TipoDeBloqueo.BLOQUEO)).isInstanceOfSatisfying(RechazoConCodigoException.class, e -> {
            assertThat(e.estado()).isEqualTo(409);
            assertThat(e.codigo()).isEqualTo("RELACION_PROTEGIDA");
        });
        verify(bloqueos, never()).guardar(any(), any(), any(), any());
    }

    // spec 061 FR-025
    @Test
    @DisplayName("a quien te acompaña sí se le puede silenciar")
    void silenciarSiempre() {
        when(protegida.entre(yo, otra)).thenReturn(true);

        servicio.bloquear(yo, otra, TipoDeBloqueo.SILENCIO);

        verify(bloqueos).guardar(yo, otra, TipoDeBloqueo.SILENCIO, AHORA);
    }

    // spec 061 FR-036
    @Test
    @DisplayName("una cuenta suspendida no bloquea ni desbloquea (403)")
    void suspendida() {
        when(usuarios.findById(yo)).thenReturn(Optional.of(new UserSummary(yo, "Yo", null, UserRole.TRAINEE, UserStatus.SUSPENDED)));

        assertThatThrownBy(() -> servicio.bloquear(yo, otra, TipoDeBloqueo.BLOQUEO)).isInstanceOf(NotAuthorizedException.class);
        assertThatThrownBy(() -> servicio.deshacer(yo, otra, TipoDeBloqueo.BLOQUEO)).isInstanceOf(NotAuthorizedException.class);
    }

    // spec 061 FR-021
    @Test
    @DisplayName("una persona de otra formación o inexistente es 404; uno mismo, 400")
    void soloLoQueSeVe() {
        doThrow(new NoSuchElementException("otra formación")).when(formaciones).exigirQueLaVea(yo, otra);
        assertThatThrownBy(() -> servicio.bloquear(yo, otra, TipoDeBloqueo.BLOQUEO)).isInstanceOf(NoSuchElementException.class);

        UserId nadie = UserId.of(UUID.randomUUID());
        when(usuarios.findById(nadie)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> servicio.bloquear(yo, nadie, TipoDeBloqueo.BLOQUEO)).isInstanceOf(NoSuchElementException.class);

        assertThatThrownBy(() -> servicio.bloquear(yo, yo, TipoDeBloqueo.BLOQUEO))
                .isInstanceOfSatisfying(RechazoConCodigoException.class, e -> assertThat(e.codigo()).isEqualTo("NO_PUEDES_BLOQUEARTE"));
    }
}
