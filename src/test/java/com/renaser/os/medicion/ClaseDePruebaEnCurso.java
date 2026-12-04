package com.renaser.os.medicion;

import org.springframework.test.context.TestContext;
import org.springframework.test.context.support.AbstractTestExecutionListener;

/**
 * Le dice a {@link ConsultasPorEndpoint} qué clase de prueba está corriendo, para que cada petición medida lleve de
 * qué IT vino. Se registra en {@code META-INF/spring.factories} de las pruebas; sin {@code -Dconsultas.medir=true} solo
 * guarda un nombre en un campo y no toca nada más.
 */
public class ClaseDePruebaEnCurso extends AbstractTestExecutionListener {

    @Override
    public void beforeTestClass(TestContext contexto) {
        ConsultasPorEndpoint.claseEnCurso = contexto.getTestClass().getSimpleName();
    }
}
