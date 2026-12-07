package com.renaser.os.habits.application.ports.out.medicion;

import com.renaser.os.shared.domain.UserId;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;

/**
 * La suma de lo medido por participante en un hábito del catálogo, desde su primer registro hasta
 * {@code hasta} inclusive (D-226: los km acumulados del programa).
 *
 * <p><b>En lote</b> (D-43): una sola consulta para todos los participantes pedidos, nunca una por
 * cabeza — el ranking la pide para todo el padrón. Solo cuentan los registros COMPLETADOS con número.
 * Quien no tiene ninguno no aparece en el mapa: el llamador decide qué vale "sin dato".
 */
public interface SumarMedicionesPort {

    Map<UserId, BigDecimal> sumaPorParticipante(Collection<UserId> participantes, String claveSistema,
                                                LocalDate hasta);

    /**
     * Foco 7 (E-707): lo mismo que {@link #sumaPorParticipante} para UNA persona y varios hábitos del catálogo, en una consulta: el total de
     * cada clave. La clave sin nada medido no aparece. El cuerpo por defecto pregunta clave por clave (los dobles de prueba); el adaptador
     * real lo sobreescribe con un {@code GROUP BY}.
     */
    default Map<String, BigDecimal> totalesPorClave(UserId participante, Collection<String> clavesSistema, LocalDate hasta) {
        Map<String, BigDecimal> totales = new HashMap<>();
        for (String clave : clavesSistema) {
            BigDecimal total = sumaPorParticipante(java.util.List.of(participante), clave, hasta).get(participante);
            if (total != null) {
                totales.put(clave, total);
            }
        }
        return totales;
    }
}
