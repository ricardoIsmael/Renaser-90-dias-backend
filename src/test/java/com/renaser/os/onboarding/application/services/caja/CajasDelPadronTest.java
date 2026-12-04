package com.renaser.os.onboarding.application.services.caja;

import com.renaser.os.onboarding.application.ports.out.caja.FichaDeEnvioPort;
import com.renaser.os.onboarding.application.ports.out.caja.PasosDeCajaPort;
import com.renaser.os.onboarding.application.services.caja.CajasDelPadron.CajaConFicha;
import com.renaser.os.onboarding.domain.model.caja.FichaDeEnvio;
import com.renaser.os.points.api.ConteoDelDia;
import com.renaser.os.points.api.ConteoDiarioHabitosFinder;
import com.renaser.os.shared.domain.FixedClock;
import com.renaser.os.shared.domain.UserId;
import com.renaser.os.users.api.ProgramasActivadosFinder;
import com.renaser.os.users.api.ProgramasActivadosFinder.ProgramaActivado;
import com.renaser.os.users.api.UserRole;
import com.renaser.os.users.api.UserStatus;
import com.renaser.os.users.api.UserSummary;
import com.renaser.os.users.api.UserSummaryFinder;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * E-702 — la fase uno de la Caja (los hábitos de los días 1 a 7) se pide UNA vez por lote del padrón, cada aprendiz con
 * su propia fecha de inicio, y no una vez por fecha de inicio distinta del lote. Dos cosas:
 * <ul>
 *   <li><b>Mismo resultado</b>: las cajas que salen por el camino nuevo son las mismas, campo por campo, que las del camino
 *   de antes (una llamada por fecha de inicio, que es el cuerpo por defecto del finder).</li>
 *   <li><b>Invariancia</b>: las llamadas al conteo dependen solo de cuántos lotes tiene el padrón, no de cuántas personas
 *   ni de cuántas fechas de inicio distintas hay en cada lote.</li>
 * </ul>
 * Falla contra el código de antes: con 200 fechas distintas en un lote, {@code CajasDelPadron} pedía 200 conteos.
 */
class CajasDelPadronTest {

    private static final Instant AHORA = Instant.parse("2026-12-03T15:00:00Z");
    private static final ZoneId LIMA = ZoneId.of("America/Lima");
    private static final LocalDate HOY = LocalDate.of(2026, 12, 3);

    /** Un conteo en memoria: los registros de cada persona, día por día, como los devolvería la base. */
    private static final class ConteoEnMemoria implements ConteoDiarioHabitosFinder {
        private final Map<UserId, List<ConteoDelDia>> registros;
        private final boolean enLote;
        int llamadasPorRango;
        int llamadasEnLote;

        ConteoEnMemoria(Map<UserId, List<ConteoDelDia>> registros, boolean enLote) {
            this.registros = registros;
            this.enLote = enLote;
        }

        @Override
        public Map<UserId, List<ConteoDelDia>> porParticipanteEntre(Collection<UserId> participantes, LocalDate desde,
                                                                    LocalDate hasta) {
            llamadasPorRango++;
            Map<UserId, List<ConteoDelDia>> r = new HashMap<>();
            participantes.forEach(id -> {
                List<ConteoDelDia> dias = registros.getOrDefault(id, List.of()).stream()
                        .filter(d -> !d.fecha().isBefore(desde) && !d.fecha().isAfter(hasta)).toList();
                if (!dias.isEmpty()) {
                    r.put(id, dias);
                }
            });
            return r;
        }

        @Override
        public Map<UserId, List<ConteoDelDia>> porParticipanteDesdeSuInicio(Map<UserId, LocalDate> inicioDe, int dias) {
            if (!enLote) {
                // El camino de antes: una llamada por fecha de inicio distinta.
                return ConteoDiarioHabitosFinder.super.porParticipanteDesdeSuInicio(inicioDe, dias);
            }
            llamadasEnLote++;
            Map<UserId, List<ConteoDelDia>> r = new HashMap<>();
            inicioDe.forEach((id, inicio) -> {
                List<ConteoDelDia> propios = registros.getOrDefault(id, List.of()).stream()
                        .filter(d -> !d.fecha().isBefore(inicio) && !d.fecha().isAfter(inicio.plusDays(dias - 1L)))
                        .toList();
                if (!propios.isEmpty()) {
                    r.put(id, propios);
                }
            });
            return r;
        }

        int llamadas() {
            return llamadasPorRango + llamadasEnLote;
        }
    }

    /** Un padrón de {@code cuantos} aprendices, cada uno con su fecha de inicio y días con registros dentro y fuera de su semana. */
    private record Padron(List<ProgramaActivado> programas, Map<UserId, UserSummary> personas,
                          Map<UserId, List<ConteoDelDia>> registros) {

        static Padron de(int cuantos, Function<Integer, LocalDate> inicioDe) {
            List<ProgramaActivado> programas = new ArrayList<>();
            Map<UserId, UserSummary> personas = new LinkedHashMap<>();
            Map<UserId, List<ConteoDelDia>> registros = new HashMap<>();
            for (int i = 0; i < cuantos; i++) {
                UserId id = UserId.of(new UUID(0, i + 1L));
                LocalDate inicio = inicioDe.apply(i);
                programas.add(new ProgramaActivado(id, LIMA, inicio, inicio.plusDays(89)));
                personas.put(id, new UserSummary(id, "Aprendiz %04d".formatted(i), null, UserRole.TRAINEE, UserStatus.ACTIVE));
                List<ConteoDelDia> dias = new ArrayList<>();
                // El día antes del inicio y el día 8 NO cuentan; del 1 al 7, cumplimientos distintos por persona.
                dias.add(new ConteoDelDia(inicio.minusDays(1), 4, 0));
                for (int d = 0; d < 7; d++) {
                    if ((i + d) % 3 != 0) {
                        dias.add(new ConteoDelDia(inicio.plusDays(d), 5, (i + d) % 6 == 5 ? 5 : (i * d) % 5));
                    }
                }
                dias.add(new ConteoDelDia(inicio.plusDays(7), 3, 0));
                registros.put(id, dias);
            }
            return new Padron(programas, personas, registros);
        }
    }

    private static CajasDelPadron cajas(Padron padron, ConteoDiarioHabitosFinder conteo) {
        ProgramasActivadosFinder programas = new ProgramasActivadosFinder() {
            @Override
            public List<ProgramaActivado> pagina(int offset, int limite) {
                return padron.programas().subList(Math.min(offset, padron.programas().size()),
                        Math.min(offset + limite, padron.programas().size()));
            }

            @Override
            public java.util.Optional<ProgramaActivado> de(UserId participanteId) {
                return padron.programas().stream().filter(p -> p.participanteId().equals(participanteId)).findFirst();
            }

            @Override
            public Map<UserId, ProgramaActivado> deVarios(Collection<UserId> participantes) {
                return padron.programas().stream().filter(p -> participantes.contains(p.participanteId()))
                        .collect(Collectors.toMap(ProgramaActivado::participanteId, p -> p));
            }
        };
        UserSummaryFinder usuarios = mock(UserSummaryFinder.class);
        when(usuarios.findById(any())).thenAnswer(i -> java.util.Optional.ofNullable(padron.personas().get(i.getArgument(0))));
        when(usuarios.findByIds(anyCollection())).thenAnswer(i -> {
            Collection<UserId> ids = i.getArgument(0);
            Map<UserId, UserSummary> r = new LinkedHashMap<>();
            ids.forEach(id -> {
                if (padron.personas().containsKey(id)) {
                    r.put(id, padron.personas().get(id));
                }
            });
            return r;
        });
        PasosDeCajaPort pasos = mock(PasosDeCajaPort.class);
        when(pasos.deAprendices(anyCollection())).thenReturn(Map.of());
        FichaDeEnvioPort fichas = mock(FichaDeEnvioPort.class);
        when(fichas.de(anyCollection())).thenAnswer(i -> {
            Collection<UserId> ids = i.getArgument(0);
            return ids.stream().collect(Collectors.toMap(id -> id,
                    id -> FichaDeEnvio.desde(Map.of(FichaDeEnvio.CLAVE_PAIS, "Perú"))));
        });
        return new CajasDelPadron(programas, usuarios, pasos, fichas, conteo, FixedClock.at(AHORA));
    }

    /** Lo que se compara de cada caja: lo que la Caja muestra y exporta (estado, día y cumplimiento de la fase uno). */
    private static List<String> resumen(List<CajaConFicha> cajas) {
        return cajas.stream().map(c -> c.caja().aprendizId().value() + "|" + c.caja().estado() + "|"
                + c.caja().diaDelPrograma() + "|" + c.caja().cumplimientoFaseUno().map(Object::toString).orElse("-"))
                .sorted().toList();
    }

    private static List<CajaConFicha> todas(CajasDelPadron cajas) {
        List<CajaConFicha> todas = new ArrayList<>();
        cajas.recorrer(todas::addAll);
        return todas;
    }

    @Test
    @DisplayName("una fecha de inicio distinta por aprendiz: las mismas cajas que antes, con un conteo por lote y no uno por fecha")
    void mismasCajasConUnConteoPorLote() {
        // 450 aprendices = 3 lotes de 200; cada uno empezó otro día (entre hace 8 y hace 60 días: todos pasan el Día 8).
        Padron padron = Padron.de(450, i -> HOY.minusDays(8 + i % 53));
        ConteoEnMemoria antes = new ConteoEnMemoria(padron.registros(), false);
        ConteoEnMemoria ahora = new ConteoEnMemoria(padron.registros(), true);

        List<CajaConFicha> cajasDeAntes = todas(cajas(padron, antes));
        List<CajaConFicha> cajasDeAhora = todas(cajas(padron, ahora));

        assertThat(resumen(cajasDeAhora)).hasSize(450).isEqualTo(resumen(cajasDeAntes));
        assertThat(cajasDeAhora.stream().filter(c -> c.caja().cumplimientoFaseUno().isPresent()))
                .as("el escenario ejercita la fase uno de verdad").hasSizeGreaterThan(400);
        assertThat(antes.llamadas()).as("el camino de antes: una por fecha de inicio distinta de cada lote").isGreaterThan(100);
        assertThat(ahora.llamadasEnLote).as("una por lote (3 lotes)").isEqualTo(3);
        assertThat(ahora.llamadasPorRango).isZero();
    }

    @Test
    @DisplayName("invariancia: las llamadas al conteo crecen con los lotes, no con las personas ni con las fechas de inicio")
    void lasLlamadasNoCrecenConLasPersonasNiConLasFechas() {
        Map<String, Padron> escenarios = Map.of(
                "1 persona", Padron.de(1, i -> HOY.minusDays(10)),
                "200 personas, una sola fecha", Padron.de(200, i -> HOY.minusDays(10)),
                "200 personas, 200 fechas", Padron.de(200, i -> HOY.minusDays(8 + i)));
        escenarios.forEach((nombre, padron) -> {
            ConteoEnMemoria conteo = new ConteoEnMemoria(padron.registros(), true);
            todas(cajas(padron, conteo));
            assertThat(conteo.llamadas()).as(nombre).isEqualTo(1);
        });

        ConteoEnMemoria dosLotes = new ConteoEnMemoria(Padron.de(201, i -> HOY.minusDays(8 + i)).registros(), true);
        todas(cajas(Padron.de(201, i -> HOY.minusDays(8 + i)), dosLotes));
        assertThat(dosLotes.llamadas()).as("201 personas = 2 lotes").isEqualTo(2);
    }

    @Test
    @DisplayName("varias personas pedidas por id (deAprendices) con fechas distintas: un conteo y el mismo resultado")
    void deAprendicesConFechasDistintas() {
        Padron padron = Padron.de(30, i -> HOY.minusDays(8 + 2L * i));
        List<UserId> ids = padron.programas().stream().map(ProgramaActivado::participanteId).toList();
        ConteoEnMemoria antes = new ConteoEnMemoria(padron.registros(), false);
        ConteoEnMemoria ahora = new ConteoEnMemoria(padron.registros(), true);

        List<String> deAntes = resumen(cajas(padron, antes).deAprendices(ids));
        List<String> deAhora = resumen(cajas(padron, ahora).deAprendices(ids));

        assertThat(deAhora).hasSize(30).isEqualTo(deAntes);
        assertThat(antes.llamadas()).isEqualTo(30);
        assertThat(ahora.llamadas()).isEqualTo(1);
    }
}
