package com.renaser.os.habits.application.services;

import com.renaser.os.habits.application.ports.in.registro.ConsultarTracksDelDiaConCatalogoUseCase.CarrerasDelDiaDelTrack;
import com.renaser.os.habits.application.ports.in.registro.ConsultarTracksDelDiaConCatalogoUseCase.MedicionDelTrack;
import com.renaser.os.habits.application.politica.PoliticaKilometros;
import com.renaser.os.habits.application.ports.out.carrera.LeerCarrerasPort;
import com.renaser.os.habits.application.ports.out.carrera.LeerCarrerasPort.CarrerasDelDia;
import com.renaser.os.habits.application.ports.out.carrera.LeerCarrerasPort.ResumenDeCarrera;
import com.renaser.os.habits.application.ports.out.medicion.MetaDeMedicionPort;
import com.renaser.os.habits.application.ports.out.medicion.SumarMedicionesPort;
import com.renaser.os.habits.domain.model.habito.Habito;
import com.renaser.os.habits.domain.model.habito.HabitoId;
import com.renaser.os.habits.domain.model.medicion.MedicionDiaria;
import com.renaser.os.habits.domain.model.medicion.UnidadMedicion;
import com.renaser.os.habits.domain.model.politica.PoliticaHabito;
import com.renaser.os.habits.domain.model.politica.RegistroPoliticasHabito;
import com.renaser.os.habits.domain.model.registro.RegistroHabito;
import com.renaser.os.shared.domain.UserId;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * D-226 — la medición de cada hábito medible de un día, para la agenda ({@code GET /habit-tracks/today}):
 * su unidad, lo registrado ese día y el total acumulado del programa. La app lo usa para pedir «¿Cuántos
 * km recorriste hoy?» y mostrar el total sin otra llamada.
 *
 * <p>Qué hábito mide y en qué unidad lo dice su política ({@link PoliticaHabito#unidadDeMedicion}), la
 * misma que valida el número al completar: un solo lugar. Solo se consulta la base si el día tiene
 * algún hábito medible, y entonces son dos consultas para todos ellos (metas y totales, E-707), no dos por hábito.
 */
@Component
public class MedicionesDelDia {

    private final RegistroPoliticasHabito politicas;
    private final SumarMedicionesPort sumarMedicionesPort;
    private final MetaDeMedicionPort metaPort;
    private final LeerCarrerasPort carrerasPort;

    @Autowired
    public MedicionesDelDia(List<PoliticaHabito> politicas, SumarMedicionesPort sumarMedicionesPort,
                            MetaDeMedicionPort metaPort, LeerCarrerasPort carrerasPort) {
        this.politicas = new RegistroPoliticasHabito(politicas);
        this.sumarMedicionesPort = sumarMedicionesPort;
        this.metaPort = metaPort;
        this.carrerasPort = carrerasPort;
    }

    /** Sin carreras con GPS (ningún día tiene): la forma de la spec 037. */
    public MedicionesDelDia(List<PoliticaHabito> politicas, SumarMedicionesPort sumarMedicionesPort,
                            MetaDeMedicionPort metaPort) {
        this(politicas, sumarMedicionesPort, metaPort, new SinCarreras());
    }

    /** Sin metas fijadas por Administración (rige la de la política): la forma anterior a la spec 037. */
    public MedicionesDelDia(List<PoliticaHabito> politicas, SumarMedicionesPort sumarMedicionesPort) {
        this(politicas, sumarMedicionesPort, new SinMetasFijadas());
    }

    /**
     * @param habitos los hábitos del día ya cargados por la proyección (sin consulta extra)
     * @return por registro de un hábito medible, su medición; los demás registros no aparecen
     */
    public Map<RegistroHabito, MedicionDelTrack> de(UserId participante, List<RegistroHabito> registros,
                                                   Map<HabitoId, Habito> habitos, LocalDate hasta) {
        Map<RegistroHabito, MedicionDelTrack> resultado = new HashMap<>();
        Map<RegistroHabito, UnidadMedicion> medibles = new LinkedHashMap<>();
        for (RegistroHabito registro : registros) {
            unidadDe(habitos.get(registro.habitoId())).ifPresent(unidad -> medibles.put(registro, unidad));
        }
        if (medibles.isEmpty()) {
            return resultado;
        }
        // Foco 7 (E-707): las metas y los totales de TODOS los medibles del dia en una consulta cada uno, no dos por habito.
        List<Habito> deLosMedibles = medibles.keySet().stream().map(r -> habitos.get(r.habitoId())).toList();
        Map<HabitoId, BigDecimal> metasFijadas = metaPort.metasDe(deLosMedibles.stream().map(Habito::id).distinct().toList());
        Map<String, BigDecimal> totales = sumarMedicionesPort.totalesPorClave(participante,
                deLosMedibles.stream().map(Habito::claveSistema).distinct().toList(), hasta);
        medibles.forEach((registro, unidad) -> {
            Habito habito = habitos.get(registro.habitoId());
            BigDecimal total = totales.getOrDefault(habito.claveSistema(), BigDecimal.ZERO.setScale(2));
            resultado.put(registro, medicionDe(unidad, registro, habito, total, metaDe(habito, metasFijadas)));
        });
        return resultado;
    }

    private MedicionDelTrack medicionDe(UnidadMedicion unidad, RegistroHabito registro, Habito habito, BigDecimal total,
                                        Optional<BigDecimal> meta) {
        MedicionDiaria dia = registro.medicion();
        return new MedicionDelTrack(unidad, dia != null ? dia.valor() : null, total, meta.orElse(null),
                dia != null ? dia.origen() : null, dia != null && dia.lectura() != null ? dia.lectura().fuente() : null,
                carrerasDe(registro, habito));
    }

    /** Spec 042 (FR-029): solo en el hábito de km, y siempre (cantidad 0 si no hay carreras ese día). */
    private CarrerasDelDiaDelTrack carrerasDe(RegistroHabito registro, Habito habito) {
        if (!PoliticaKilometros.CLAVE_SISTEMA.equals(habito.claveSistema())) {
            return null;
        }
        CarrerasDelDia delDia = carrerasPort.delDia(registro.participanteId(), registro.fechaEjecucion());
        return new CarrerasDelDiaDelTrack(delDia.cantidad(), delDia.kilometros());
    }

    /** La que fijó Administración o, sin ella, la de la política del hábito. */
    private Optional<BigDecimal> metaDe(Habito habito, Map<HabitoId, BigDecimal> metasFijadas) {
        return Optional.ofNullable(metasFijadas.get(habito.id())).or(() -> politicas.para(habito).metaPorDefectoDeLaMedicion());
    }

    /** Solo un hábito del catálogo mide: uno personal no tiene clave, así que no tiene política propia. */
    private Optional<UnidadMedicion> unidadDe(Habito habito) {
        if (habito == null || habito.claveSistema() == null) {
            return Optional.empty();
        }
        return politicas.para(habito).unidadDeMedicion();
    }

    /** El puerto sin ninguna carrera: solo para los constructores cortos. */
    private static final class SinCarreras implements LeerCarrerasPort {

        @Override
        public CarrerasDelDia delDia(UserId participante, LocalDate fecha) {
            return new CarrerasDelDia(0, BigDecimal.ZERO.setScale(2));
        }

        @Override
        public List<ResumenDeCarrera> entre(Collection<UserId> participantes, LocalDate desde, LocalDate hasta) {
            return List.of();
        }
    }

    /** El puerto sin ninguna meta fijada: solo para el constructor corto. */
    private static final class SinMetasFijadas implements MetaDeMedicionPort {

        @Override
        public Optional<BigDecimal> metaDe(HabitoId habitoId) {
            return Optional.empty();
        }

        @Override
        public void fijar(HabitoId habitoId, BigDecimal meta, java.time.Instant ahora) {
            throw new UnsupportedOperationException("Sin metas fijadas");
        }
    }
}
