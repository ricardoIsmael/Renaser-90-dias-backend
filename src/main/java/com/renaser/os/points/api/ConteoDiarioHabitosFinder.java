package com.renaser.os.points.api;

import com.renaser.os.shared.domain.UserId;

import java.time.LocalDate;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Conteo diario de hábitos EN LOTE para el semáforo del aprendiz (D-168). Lo implementa
 * {@code habits} reutilizando la misma consulta agrupada que ya alimenta el ranking
 * ({@code ContarRegistrosDiariosHabitsPort}, D-43): una sola consulta para todos los
 * participantes pedidos, nunca una por persona.
 *
 * <p>Vive en {@code points.api} y no en {@code habits.api} por el mismo motivo que
 * {@link PorcentajeHabitosFinder}: {@code habits} ya depende de {@code points} para otorgar
 * puntos, así que la dependencia se invierte (el consumidor declara, el proveedor implementa).
 *
 * <p>Semántica de cada {@link ConteoDelDia}: {@code programados} = registros del día menos los
 * opcionales no cumplidos (un opcional cumplido sí cuenta); {@code cumplidos} = registros en
 * estado COMPLETADO. Un día sin registros no aparece.
 */
public interface ConteoDiarioHabitosFinder {

    /**
     * @param participantes una colección vacía devuelve un mapa vacío sin consultar la base
     * @param desde         primer día (fecha local del participante, inclusive)
     * @param hasta         último día (inclusive)
     * @return por participante, sus días con al menos un registro; sin clave = ningún registro
     */
    Map<UserId, List<ConteoDelDia>> porParticipanteEntre(Collection<UserId> participantes, LocalDate desde,
                                                         LocalDate hasta);

    /**
     * Los días {@code 1..dias} de cada participante, contados desde SU fecha de inicio: la ventana de cada uno es
     * {@code [inicio, inicio + dias - 1]}. Lo pide la Caja (spec 050) para la fase uno de un lote del padrón, donde cada
     * activación tiene su propia fecha de inicio (E-702).
     *
     * <p>El cuerpo por defecto es el camino de antes: una llamada a {@link #porParticipanteEntre} por cada fecha de
     * inicio distinta (lo usan los dobles de prueba). La implementación real lo resuelve en UNA consulta para todo el
     * lote, con el mismo resultado: los mismos días, con los mismos conteos, para cada participante.
     *
     * @param inicioDe la fecha local del Día 1 de cada participante; vacío devuelve vacío sin consultar
     * @param dias     cuántos días contar desde el inicio (incluido el del inicio), al menos 1
     * @return por participante, sus días con al menos un registro dentro de SU ventana; sin clave = ningún registro
     */
    default Map<UserId, List<ConteoDelDia>> porParticipanteDesdeSuInicio(Map<UserId, LocalDate> inicioDe, int dias) {
        if (dias < 1) {
            throw new IllegalArgumentException("días debe ser al menos 1: " + dias);
        }
        Map<LocalDate, List<UserId>> porInicio = inicioDe.entrySet().stream().collect(Collectors.groupingBy(
                Map.Entry::getValue, Collectors.mapping(Map.Entry::getKey, Collectors.toList())));
        Map<UserId, List<ConteoDelDia>> resultado = new HashMap<>();
        porInicio.forEach((inicio, ids) -> resultado.putAll(porParticipanteEntre(ids, inicio, inicio.plusDays(dias - 1L))));
        return resultado;
    }
}
