package com.renaser.os.mentoring.application.services;

import com.renaser.os.mentoring.api.EvaluacionDeMentorFinder;
import com.renaser.os.mentoring.application.ports.in.ConsultarEvaluacionPropiaUseCase;
import com.renaser.os.mentoring.application.ports.in.ConsultarEvaluacionPropiaUseCase.EvaluacionPropia;
import com.renaser.os.shared.domain.UserId;
import org.springframework.stereotype.Service;

import java.time.YearMonth;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Implementación de {@link EvaluacionDeMentorFinder}: delega en la evaluación propia del mentor. No
 * copia su cálculo — si se copiara, el líder y el mentor podrían leer notas distintas del mismo mes.
 *
 * <p>{@code ConsultarEvaluacionPropiaUseCase} se arma desde los tramos del usuario que recibe y no
 * autoriza nada por sí mismo; quien expone esto por HTTP decide quién puede pedir la de otro.
 */
@Service
public class EvaluacionDeMentorService implements EvaluacionDeMentorFinder {

    private final ConsultarEvaluacionPropiaUseCase evaluacionPropia;
    private final SeguimientoService seguimiento;

    EvaluacionDeMentorService(ConsultarEvaluacionPropiaUseCase evaluacionPropia, SeguimientoService seguimiento) {
        this.evaluacionPropia = evaluacionPropia;
        this.seguimiento = seguimiento;
    }

    /**
     * Foco 3b: la misma nota por el camino en lote, que no calcula lo que el líder no ve (el mes anterior y «Qué sigue»). Si ese
     * camino no la pudo leer, se pide la evaluación propia entera, como antes: ella decide el error.
     */
    @Override
    public EvaluacionDeMentor evaluacionDe(UserId mentorId, YearMonth mes) {
        EvaluacionDeMentor enLote = evaluacionesDe(List.of(mentorId), mes).get(mentorId);
        return enLote != null ? enLote : aEvaluacionDeMentor(evaluacionPropia.evaluacionDe(mentorId, mes));
    }

    @Override
    public Map<UserId, EvaluacionDeMentor> evaluacionesDe(Collection<UserId> mentores, YearMonth mes) {
        Map<UserId, EvaluacionDeMentor> resultado = new LinkedHashMap<>();
        seguimiento.evaluacionesDelMes(mentores, mes).forEach((mentor, propia) -> resultado.put(mentor, aEvaluacionDeMentor(propia)));
        return resultado;
    }

    private static EvaluacionDeMentor aEvaluacionDeMentor(EvaluacionPropia propia) {
        return new EvaluacionDeMentor(propia.mes(), propia.zona(), propia.porcentaje(), propia.entregadas(),
                propia.esperadas(), propia.alumnosEvaluados(), propia.estado(), propia.versionFormula(),
                propia.corteEn());
    }
}
