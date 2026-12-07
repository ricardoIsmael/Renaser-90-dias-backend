package com.renaser.os.habits.application.services;

import com.renaser.os.habits.application.politica.PoliticaKilometros;
import com.renaser.os.habits.application.ports.in.registro.ConsultarTracksDelDiaConCatalogoUseCase.MedicionDelTrack;
import com.renaser.os.habits.application.ports.out.medicion.MetaDeMedicionPort;
import com.renaser.os.habits.application.ports.out.medicion.SumarMedicionesPort;
import com.renaser.os.habits.domain.model.habito.AmbitoHabito;
import com.renaser.os.habits.domain.model.habito.ExigenciaEvidencia;
import com.renaser.os.habits.domain.model.habito.Habito;
import com.renaser.os.habits.domain.model.habito.HabitoId;
import com.renaser.os.habits.domain.model.habito.TipoDia;
import com.renaser.os.habits.domain.model.habito.TipoHabito;
import com.renaser.os.habits.domain.model.medicion.UnidadMedicion;
import com.renaser.os.habits.domain.model.politica.ContextoCompletar;
import com.renaser.os.habits.domain.model.politica.DecisionPolitica;
import com.renaser.os.habits.domain.model.politica.PoliticaHabito;
import com.renaser.os.habits.domain.model.politica.SelectorHabito;
import com.renaser.os.habits.domain.model.registro.RegistroHabito;
import com.renaser.os.habits.domain.model.registro.RegistroHabitoId;
import com.renaser.os.shared.domain.UserId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Foco 7 (E-707): la medición de los hábitos medibles del día pide las metas y los totales UNA vez para todos, y da lo mismo que pedirlos
 * hábito por hábito (el cuerpo por defecto de los puertos, que es el camino de antes). Hoy solo mide KILÓMETROS DIARIOS; la prueba suma dos
 * políticas medibles de mentira para ver que el costo no crece con ellos.
 */
class MedicionesDelDiaEnLoteTest {

    private static final LocalDate HOY = LocalDate.of(2026, 11, 4);
    private final UserId ana = UserId.of(UUID.randomUUID());

    /** Una política medible cualquiera, con su clave y su meta por defecto. */
    private record Medible(String clave, BigDecimal metaPorDefecto) implements PoliticaHabito {
        @Override
        public SelectorHabito selector() {
            return SelectorHabito.porClave(clave);
        }

        @Override
        public DecisionPolitica puedeCompletarseDirecto(Habito habito, ContextoCompletar contexto) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<UnidadMedicion> unidadDeMedicion() {
            return Optional.of(UnidadMedicion.KILOMETROS);
        }

        @Override
        public Optional<BigDecimal> metaPorDefectoDeLaMedicion() {
            return Optional.of(metaPorDefecto);
        }
    }

    /** Totales y metas guardados, que cuentan cuántas veces se les pregunta de a uno y en lote. */
    private static final class Base implements SumarMedicionesPort, MetaDeMedicionPort {
        final Map<String, BigDecimal> totales = new HashMap<>();
        final Map<HabitoId, BigDecimal> metas = new HashMap<>();
        final boolean enLote;
        int deAUno;
        int lotes;

        Base(boolean enLote) {
            this.enLote = enLote;
        }

        @Override
        public Map<UserId, BigDecimal> sumaPorParticipante(Collection<UserId> participantes, String claveSistema, LocalDate hasta) {
            deAUno++;
            BigDecimal total = totales.get(claveSistema);
            return total == null ? Map.of() : Map.of(participantes.iterator().next(), total);
        }

        @Override
        public Map<String, BigDecimal> totalesPorClave(UserId participante, Collection<String> claves, LocalDate hasta) {
            if (!enLote) {
                return SumarMedicionesPort.super.totalesPorClave(participante, claves, hasta);
            }
            lotes++;
            Map<String, BigDecimal> r = new HashMap<>();
            claves.forEach(c -> Optional.ofNullable(totales.get(c)).ifPresent(t -> r.put(c, t)));
            return r;
        }

        @Override
        public Optional<BigDecimal> metaDe(HabitoId habitoId) {
            deAUno++;
            return Optional.ofNullable(metas.get(habitoId));
        }

        @Override
        public Map<HabitoId, BigDecimal> metasDe(Collection<HabitoId> habitos) {
            if (!enLote) {
                return MetaDeMedicionPort.super.metasDe(habitos);
            }
            lotes++;
            Map<HabitoId, BigDecimal> r = new HashMap<>();
            habitos.forEach(h -> Optional.ofNullable(metas.get(h)).ifPresent(m -> r.put(h, m)));
            return r;
        }

        @Override
        public void fijar(HabitoId habitoId, BigDecimal meta, Instant ahora) {
            throw new UnsupportedOperationException();
        }
    }

    private static final List<PoliticaHabito> POLITICAS = List.of(new PoliticaKilometros(),
            new Medible("PASOS_DE_PRUEBA", new BigDecimal("8")), new Medible("NADO_DE_PRUEBA", new BigDecimal("2")));

    @Test
    @DisplayName("foco 7: metas y totales en una consulta cada uno, con el mismo resultado que hábito por hábito")
    void enLoteEsIgualQueDeAUnoYNoCrece() {
        Map<HabitoId, Habito> habitos = new LinkedHashMap<>();
        List<RegistroHabito> registros = new ArrayList<>();
        for (String clave : List.of(PoliticaKilometros.CLAVE_SISTEMA, "PASOS_DE_PRUEBA", "NADO_DE_PRUEBA")) {
            Habito habito = habito(clave);
            habitos.put(habito.id(), habito);
            registros.add(registro(habito));
        }
        Habito comun = habito(null);
        habitos.put(comun.id(), comun);
        registros.add(registro(comun));

        Base deAUno = sembrada(new Base(false), habitos);
        Base enLote = sembrada(new Base(true), habitos);
        Map<RegistroHabito, MedicionDelTrack> antes = new MedicionesDelDia(POLITICAS, deAUno, deAUno).de(ana, registros, habitos, HOY);
        Map<RegistroHabito, MedicionDelTrack> ahora = new MedicionesDelDia(POLITICAS, enLote, enLote).de(ana, registros, habitos, HOY);

        assertThat(ahora).as("la misma medición para cada registro (el común no mide)").isEqualTo(antes).hasSize(3);
        assertThat(deAUno.deAUno).as("de a uno: meta y total por cada uno de los tres medibles").isEqualTo(6);
        assertThat(enLote.lotes).as("en lote: una lectura de metas y una de totales, para los tres").isEqualTo(2);
        assertThat(enLote.deAUno).isZero();
    }

    @Test
    @DisplayName("sin hábitos medibles no se lee nada")
    void sinMediblesNoLee() {
        Habito comun = habito(null);
        Base base = new Base(true);

        assertThat(new MedicionesDelDia(POLITICAS, base, base).de(ana, List.of(registro(comun)), Map.of(comun.id(), comun), HOY)).isEmpty();
        assertThat(base.lotes + base.deAUno).isZero();
    }

    /** Kilómetros con meta fijada y total; pasos sin meta fijada (rige la de la política) y con total; nado sin nada (total 0,00). */
    private static Base sembrada(Base base, Map<HabitoId, Habito> habitos) {
        habitos.values().forEach(h -> {
            if (PoliticaKilometros.CLAVE_SISTEMA.equals(h.claveSistema())) {
                base.metas.put(h.id(), new BigDecimal("3.50"));
                base.totales.put(h.claveSistema(), new BigDecimal("12.25"));
            } else if ("PASOS_DE_PRUEBA".equals(h.claveSistema())) {
                base.totales.put(h.claveSistema(), new BigDecimal("4.00"));
            }
        });
        return base;
    }

    private static Habito habito(String clave) {
        return Habito.rehydrate(HabitoId.of(UUID.randomUUID()), AmbitoHabito.SISTEMA, null, "H " + clave, null,
                TipoHabito.CHECKBOX, "CUERPO", null, clave, ExigenciaEvidencia.OPCIONAL,
                true, false, true, false, null, null, null, null, true, Instant.EPOCH, Instant.EPOCH);
    }

    private RegistroHabito registro(Habito habito) {
        return RegistroHabito.generar(RegistroHabitoId.of(UUID.randomUUID()), ana, habito.id(), HOY, 10, TipoDia.TODOS,
                true, Instant.EPOCH);
    }
}
