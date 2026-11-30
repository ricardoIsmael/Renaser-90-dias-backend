package com.renaser.os.moderacion.application.services;

import com.renaser.os.moderacion.application.ports.out.BloqueosPort;
import com.renaser.os.moderacion.application.ports.out.BloqueosPort.Bloqueo;
import com.renaser.os.moderacion.application.ports.out.NormasAceptadasPort;
import com.renaser.os.moderacion.domain.model.TipoDeBloqueo;
import com.renaser.os.shared.application.Interruptores;
import com.renaser.os.shared.domain.RechazoConCodigoException;
import com.renaser.os.shared.domain.UserId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ModeracionDeParticipacionServiceTest {

    private final BloqueosPort bloqueos = mock(BloqueosPort.class);
    private final com.renaser.os.moderacion.application.ports.out.DenunciasPort denuncias = mock(com.renaser.os.moderacion.application.ports.out.DenunciasPort.class);
    private final NormasAceptadasPort normas = mock(NormasAceptadasPort.class);
    private final RelacionProtegida protegida = mock(RelacionProtegida.class);
    private final Interruptores interruptores = mock(Interruptores.class);
    private final ParametrosDeModeracion parametros = new ParametrosDeModeracion(3, Duration.ofHours(24), Duration.ofHours(12), 20, 5, 30, 1,
            "renaserlab@gmail.com", false);
    private final ModeracionDeParticipacionService servicio = new ModeracionDeParticipacionService(bloqueos, denuncias, normas, protegida,
            mock(FiltroDeLenguaje.class), interruptores, parametros);

    private final UserId yo = UserId.of(UUID.randomUUID());
    private final UserId bloqueado = UserId.of(UUID.randomUUID());
    private final UserId silenciado = UserId.of(UUID.randomUUID());
    private final UserId mentor = UserId.of(UUID.randomUUID());

    private Bloqueo bloqueo(UserId a, TipoDeBloqueo tipo) {
        return new Bloqueo(a, tipo, Instant.parse("2026-11-30T01:25:00Z"));
    }

    // spec 061 (decisión del 30/11)
    @Test
    @DisplayName("lo que quien mira denunció sale de su lista de contenido denunciado, y de nadie más")
    void denunciadosPorQuienMira() {
        UUID publicacion = UUID.randomUUID();
        when(denuncias.contenidoDenunciadoPor(yo)).thenReturn(Set.of(publicacion));

        assertThat(servicio.denunciadosPor(yo)).containsExactly(publicacion);
        assertThat(servicio.denunciadosPor(bloqueado)).isEmpty();
    }

    // spec 061 FR-021, FR-025
    @Test
    @DisplayName("el Muro oculta a quien bloqueaste y a quien silenciaste; el chat solo a quien bloqueaste")
    void muroYChat() {
        when(bloqueos.deQuien(yo)).thenReturn(List.of(bloqueo(bloqueado, TipoDeBloqueo.BLOQUEO), bloqueo(silenciado, TipoDeBloqueo.SILENCIO)));
        when(protegida.deQuienConQuienLoEs(any(), any())).thenReturn(Set.of());

        assertThat(servicio.ocultasEnElMuro(yo)).containsExactlyInAnyOrder(bloqueado, silenciado);
        assertThat(servicio.bloqueadasPor(yo)).containsExactly(bloqueado);
    }

    // spec 061 FR-026
    @Test
    @DisplayName("un bloqueo hacia quien después te acompaña queda en pausa: ya no oculta nada, pero el silencio sigue")
    void bloqueoEnPausa() {
        when(bloqueos.deQuien(yo)).thenReturn(List.of(bloqueo(mentor, TipoDeBloqueo.BLOQUEO), bloqueo(silenciado, TipoDeBloqueo.SILENCIO)));
        when(protegida.deQuienConQuienLoEs(any(), any())).thenReturn(Set.of(mentor));

        assertThat(servicio.bloqueadasPor(yo)).isEmpty();
        assertThat(servicio.ocultasEnElMuro(yo)).containsExactly(silenciado);
    }

    // spec 061 FR-022
    @Test
    @DisplayName("quien bloqueó a una persona se calcula sin contar los bloqueos en pausa")
    void quienesLaBloquearon() {
        when(bloqueos.quienesBloquearonA(bloqueado)).thenReturn(List.of(yo, mentor));
        when(protegida.entre(yo, bloqueado)).thenReturn(false);
        when(protegida.entre(mentor, bloqueado)).thenReturn(true);

        assertThat(servicio.queBloquearonA(bloqueado)).containsExactly(yo);
    }

    // spec 061 FR-021
    @Test
    @DisplayName("sin bloqueos no hace más consultas que una")
    void sinBloqueos() {
        when(bloqueos.deQuien(yo)).thenReturn(List.of());

        assertThat(servicio.ocultasEnElMuro(yo)).isEmpty();
    }

    // spec 061 FR-030, FR-038
    @Test
    @DisplayName("con el interruptor apagado no se exige nada (las apps instaladas no pueden aceptar); prendido, 409 NORMAS_SIN_ACEPTAR hasta aceptar")
    void normasSoloConElInterruptor() {
        when(normas.aceptada(yo, 1)).thenReturn(false);
        when(interruptores.prendida("muro.normas")).thenReturn(false);
        assertThatCode(() -> servicio.exigirNormasAceptadas(yo)).doesNotThrowAnyException();

        when(interruptores.prendida("muro.normas")).thenReturn(true);
        assertThatThrownBy(() -> servicio.exigirNormasAceptadas(yo)).isInstanceOfSatisfying(RechazoConCodigoException.class, e -> {
            assertThat(e.estado()).isEqualTo(409);
            assertThat(e.codigo()).isEqualTo("NORMAS_SIN_ACEPTAR");
        });

        when(normas.aceptada(yo, 1)).thenReturn(true);
        assertThatCode(() -> servicio.exigirNormasAceptadas(yo)).doesNotThrowAnyException();
    }
}
