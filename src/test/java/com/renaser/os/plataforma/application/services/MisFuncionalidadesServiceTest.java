package com.renaser.os.plataforma.application.services;

import com.renaser.os.plataforma.application.ports.in.ConsultarMisFuncionalidadesUseCase.FuncionalidadApagada;
import com.renaser.os.plataforma.application.ports.in.ConsultarMisFuncionalidadesUseCase.MisFuncionalidades;
import com.renaser.os.plataforma.domain.model.estado.EstadoDeFuncionalidad;
import com.renaser.os.plataforma.domain.model.estado.ReglaDeDisponibilidad;
import com.renaser.os.shared.domain.FuncionalidadApagadaException;
import com.renaser.os.shared.domain.FuncionalidadNoDisponibleException;
import com.renaser.os.shared.application.EstadoAutomaticoDeFuncionalidades;
import com.renaser.os.shared.domain.UserId;
import com.renaser.os.users.api.UserRole;
import com.renaser.os.users.api.UserStatus;
import com.renaser.os.users.api.UserSummary;
import com.renaser.os.users.api.UserSummaryFinder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@code GET /funcionalidades/mias} (contrato §6): las hijas de una madre apagada figuran todas, y lo que apaga el
 * circuito de la IA cuenta igual —también para la versión—, aunque nadie lo haya cambiado a mano. Sin Spring.
 */
@SuppressWarnings("unchecked")
class MisFuncionalidadesServiceTest {

    private final UserId aprendiz = UserId.of(UUID.randomUUID());
    private final Dobles.Base base = new Dobles.Base();
    private final CircuitoFalso circuito = new CircuitoFalso();
    private final UserSummaryFinder usuarios = mock(UserSummaryFinder.class);
    private final CopiaDeEstados copia = new CopiaDeEstados(base);
    private final List<ReglaDeDisponibilidad> reglas = new ArrayList<>();
    private EstadoVigente estado;
    private MisFuncionalidadesService service;

    @BeforeEach
    void armar() {
        when(usuarios.findById(aprendiz)).thenReturn(Optional.of(
                new UserSummary(aprendiz, "A", null, UserRole.TRAINEE, UserStatus.ACTIVE)));
        ObjectProvider<EstadoAutomaticoDeFuncionalidades> automaticos = mock(ObjectProvider.class);
        when(automaticos.orderedStream()).thenAnswer(invocacion -> Stream.of(circuito));
        ObjectProvider<ReglaDeDisponibilidad> proveedorDeReglas = mock(ObjectProvider.class);
        when(proveedorDeReglas.orderedStream()).thenAnswer(invocacion -> reglas.stream());
        estado = new EstadoVigente(copia, automaticos, proveedorDeReglas);
        service = new MisFuncionalidadesService(estado, new RolDelActor(usuarios));
    }

    @Test
    @DisplayName("nada apagado: lista vacía, versión 0 y el rol se lee UNA sola vez (por radar.fichas, que nace apagada para quien acompaña)")
    void nadaApagado() {
        MisFuncionalidades mias = service.mias(aprendiz);

        assertThat(mias.apagadas()).isEmpty();
        // spec 040 FR-014: `eventos.meet` nace apagada para todos, así que es lo único que la app no ve de fábrica.
        assertThat(mias.noDisponibles()).as("el aprendiz ve radar.fichas prendida; eventos.meet nace apagada (specs 040, 041, 047 y 058)").containsExactlyInAnyOrder("eventos.meet", "eventos.meet.transcripcion", "eventos.whatsapp", "auth.codigo_whatsapp", "plan.ruta", "muro.normas");
        assertThat(mias.version()).isZero();
        verify(usuarios, times(1)).findById(any());
    }

    @Test
    @DisplayName("034: el mentor ve radar.fichas en noDisponibles de fábrica (la app la esconde), el aprendiz no")
    void radarFichasNoDisponibleParaElMentor() {
        UserId mentor = UserId.of(UUID.randomUUID());
        when(usuarios.findById(mentor)).thenReturn(Optional.of(
                new UserSummary(mentor, "M", null, UserRole.MENTOR, UserStatus.ACTIVE)));

        MisFuncionalidades delMentor = service.mias(mentor);

        assertThat(delMentor.noDisponibles()).containsExactlyInAnyOrder("radar.fichas", "eventos.meet", "eventos.meet.transcripcion", "eventos.whatsapp", "auth.codigo_whatsapp", "plan.ruta", "muro.normas");
        assertThat(delMentor.apagadas()).isEmpty();
        assertThat(service.mias(aprendiz).noDisponibles()).containsExactlyInAnyOrder("eventos.meet", "eventos.meet.transcripcion", "eventos.whatsapp", "auth.codigo_whatsapp", "plan.ruta", "muro.normas");
    }

    @Test
    @DisplayName("la madre apagada para el rol arrastra a todas sus hijas, cada una con el aviso de la madre")
    void lasHijasFiguranTodas() {
        base.filas.put("chat", new EstadoDeFuncionalidad("chat", true, Set.of(UserRole.TRAINEE), "Chat en pausa", 4,
                UserId.of(UUID.randomUUID()), Instant.parse("2026-10-13T22:00:00Z")));
        copia.recargar();

        MisFuncionalidades mias = service.mias(aprendiz);

        assertThat(mias.version()).isEqualTo(4);
        assertThat(mias.apagadas()).extracting(FuncionalidadApagada::clave).containsExactlyInAnyOrder("chat",
                "chat.grupos", "chat.global", "chat.soporte", "chat.directos", "chat.audio", "chat.fotos");
        assertThat(mias.apagadas()).extracting(FuncionalidadApagada::aviso).containsOnly("Chat en pausa");
    }

    @Test
    @DisplayName("el circuito abierto de ia.chat figura con su aviso, y la versión cambia al abrir y al cerrar")
    void elCircuitoCuentaParaLaListaYLaVersion() {
        long cerrado = service.mias(aprendiz).version();

        circuito.abrir("ia.chat");
        MisFuncionalidades abierto = service.mias(aprendiz);
        circuito.cerrar();
        MisFuncionalidades otraVezCerrado = service.mias(aprendiz);

        assertThat(abierto.apagadas()).containsExactly(new FuncionalidadApagada("ia.chat", "SER está en pausa"));
        assertThat(abierto.version()).isGreaterThan(cerrado);
        assertThat(otraVezCerrado.apagadas()).isEmpty();
        assertThat(otraVezCerrado.version()).isGreaterThan(abierto.version());
    }

    @Test
    @DisplayName("fase 2: lo que una regla deja fuera va a noDisponibles con sus hijas, no a apagadas, y sin leer el rol")
    void loQueNoLeCorrespondeVaAparte() {
        reglas.add((cadena, quien) -> cadena.getFirst().equals("eventos") && quien.id().equals(aprendiz)
                ? Optional.of("eventos") : Optional.empty());

        MisFuncionalidades mias = service.mias(aprendiz);

        assertThat(mias.apagadas()).isEmpty();
        assertThat(mias.noDisponibles()).isNotEmpty().allMatch(clave -> clave.equals("eventos")
                || clave.startsWith("eventos.") || clave.equals("auth.codigo_whatsapp") || clave.equals("plan.ruta") || clave.equals("muro.normas"));
        verify(usuarios, times(1)).findById(any()); // solo por radar.fichas: lo que deja fuera una regla no lee el rol
    }

    @Test
    @DisplayName("fase 2: una regla que falla no tira el pedido: la funcionalidad se trata como disponible")
    void unaReglaQueFallaNoTiraElPedido() {
        reglas.add((cadena, quien) -> {
            throw new IllegalStateException("se cayó la copia del despliegue");
        });

        assertThat(service.mias(aprendiz).noDisponibles()).containsExactlyInAnyOrder("eventos.meet", "eventos.meet.transcripcion", "eventos.whatsapp", "auth.codigo_whatsapp", "plan.ruta", "muro.normas");
    }

    @Test
    @DisplayName("fase 2: exigirla a quien no le corresponde lanza la excepción de no disponible (404), que es apagada")
    void exigirLaNoDisponible() {
        reglas.add((cadena, quien) -> cadena.contains("muro") ? Optional.of("muro") : Optional.empty());
        InterruptoresService interruptores = new InterruptoresService(estado, new RolDelActor(usuarios));

        assertThatThrownBy(() -> interruptores.exigirPrendidaPara("muro.publicar", aprendiz))
                .isInstanceOf(FuncionalidadNoDisponibleException.class)
                .isInstanceOf(FuncionalidadApagadaException.class)
                .extracting(e -> ((FuncionalidadNoDisponibleException) e).clave()).isEqualTo("muro");
        assertThat(interruptores.prendidaPara("muro.publicar", aprendiz)).isFalse();
        assertThat(interruptores.prendida("muro.publicar")).as("un proceso no ve las reglas").isTrue();
    }

    /** Un circuito de prueba: cada apertura y cada cierre suman uno a su versión. */
    static final class CircuitoFalso implements EstadoAutomaticoDeFuncionalidades {

        private String abierta;
        private long version;

        void abrir(String clave) {
            abierta = clave;
            version++;
        }

        void cerrar() {
            abierta = null;
            version++;
        }

        @Override
        public Optional<String> apagadaAutomaticamente(String clave) {
            return clave.equals(abierta) ? Optional.of("SER está en pausa") : Optional.empty();
        }

        @Override
        public long version() {
            return version;
        }

        @Override
        public List<CircuitoAutomatico> circuitos() {
            return List.of();
        }
    }
}
