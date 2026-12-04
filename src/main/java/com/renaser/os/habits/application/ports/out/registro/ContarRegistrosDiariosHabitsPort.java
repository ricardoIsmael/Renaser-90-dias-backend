package com.renaser.os.habits.application.ports.out.registro;

import com.renaser.os.habits.domain.model.registro.ConteoDiarioHabitos;
import com.renaser.os.shared.domain.UserId;

import java.time.LocalDate;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Consulta EN LOTE (D-43, docs/MODULOS_A_AVANZAR.md §8): agrega, en UNA sola
 * consulta a {@code registros_habito}, los conteos diarios crudos de TODOS los
 * participantes pedidos dentro de la ventana [desde, hasta]. Una implementacion
 * que por dentro haga una consulta por participante no cumple el contrato — es
 * exactamente el N+1 que motivo la decision (incidente real: "Too many database
 * connections opened" con ~30 cuentas activas).
 *
 * <p>Participantes sin ningun registro en la ventana simplemente no aparecen en
 * el mapa devuelto (o aparecen con lista vacia) — el llamador decide que hacer
 * con "sin datos" (desde el 2026-09-16, {@code PorcentajeHabitos.calcular} devuelve vacio y el
 * participante no entra al ranking con un 100 que no gano).
 */
public interface ContarRegistrosDiariosHabitsPort {

    Map<UserId, List<ConteoDiarioHabitos>> contarPorParticipanteYDia(Collection<UserId> participantes,
                                                                       LocalDate desde, LocalDate hasta);

    /**
     * Lo mismo, pero con una ventana PROPIA por participante: {@code [inicio, inicio + dias - 1]} (E-702, la fase uno
     * de la Caja). El adaptador real lo hace en UNA consulta; el cuerpo por defecto, una por fecha de inicio distinta
     * (el camino de antes, para los dobles de prueba). Mismo resultado: las mismas filas por participante y día.
     *
     * @param inicioDe fecha del primer día de cada participante; vacío devuelve vacío sin consultar
     * @param dias     largo de la ventana, al menos 1
     */
    default Map<UserId, List<ConteoDiarioHabitos>> contarPorParticipanteYDiaDesdeSuInicio(
            Map<UserId, LocalDate> inicioDe, int dias) {
        Map<LocalDate, List<UserId>> porInicio = inicioDe.entrySet().stream().collect(Collectors.groupingBy(
                Map.Entry::getValue, Collectors.mapping(Map.Entry::getKey, Collectors.toList())));
        Map<UserId, List<ConteoDiarioHabitos>> resultado = new HashMap<>();
        porInicio.forEach((inicio, ids) ->
                resultado.putAll(contarPorParticipanteYDia(ids, inicio, inicio.plusDays(dias - 1L))));
        return resultado;
    }
}
