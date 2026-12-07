package com.renaser.os.habits.application.ports.out.registro;

import com.renaser.os.habits.domain.model.registro.RegistroHabito;
import com.renaser.os.habits.domain.model.registro.RegistroHabitoId;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

public interface SaveRegistroHabitoPort {

    RegistroHabito save(RegistroHabito registro);

    /**
     * Guarda un track NUEVO solo si todavia no hay uno para ese participante, habito y fecha.
     * {@code false} si ya existia: por ejemplo, lo creo otro pedido simultaneo (E-230). Es la forma
     * idempotente de generar el dia: dos pedidos a la vez terminan igual que uno solo.
     */
    boolean insertarSiNoExiste(RegistroHabito registro);

    /**
     * Foco 7 del plan de escala (E-707): los tracks NUEVOS de un día, con la misma regla que {@link #insertarSiNoExiste} fila por
     * fila —el que ya existe para ese participante, hábito y fecha no se guarda ni rompe a los demás (E-230)—, pero en UNA sentencia.
     * Antes el primer {@code GET /habit-tracks/today} del día y el barrido horario escribían un INSERT por hábito.
     *
     * <p>El cuerpo por defecto es el camino de siempre, de a uno: lo usan los dobles de prueba. El adaptador real lo sobreescribe.
     *
     * @return los ids de los que SÍ se guardaron (los demás ya existían)
     */
    default Set<RegistroHabitoId> insertarLosQueFalten(List<RegistroHabito> registros) {
        Set<RegistroHabitoId> guardados = new LinkedHashSet<>();
        for (RegistroHabito registro : registros) {
            if (insertarSiNoExiste(registro)) {
                guardados.add(registro.id());
            }
        }
        return guardados;
    }
}
