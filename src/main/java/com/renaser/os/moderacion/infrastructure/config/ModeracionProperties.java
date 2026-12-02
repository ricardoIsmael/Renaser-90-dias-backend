package com.renaser.os.moderacion.infrastructure.config;

import com.renaser.os.moderacion.application.services.ParametrosDeModeracion;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;
import java.util.List;

/**
 * {@code renaser.moderacion.*} (spec 061): los números y textos que el dueño aprueba y que cambian sin migración. Los valores por omisión son los de la spec.
 *
 * @param palabras            las palabras no permitidas. <b>No viven en el repositorio</b> (es público): llegan por configuración
 *                            ({@code RENASER_MODERACION_PALABRAS}, separadas por comas) o por el archivo de configuración del entorno. Vacía = el filtro no frena nada.
 * @param normasAprobadas     {@code true} desde que el dueño aprobó el texto de las normas (30/11); {@code false} lo devolvería a «borrador» en la API
 */
@ConfigurationProperties(prefix = "renaser.moderacion")
public record ModeracionProperties(@DefaultValue("0") int personasParaOcultarSola,
                                   @DefaultValue("24h") Duration plazoNormal,
                                   @DefaultValue("12h") Duration plazoCorto,
                                   @DefaultValue("20") int topeDeDenunciasPorDia,
                                   @DefaultValue("5") int desestimadasParaPerderPeso,
                                   @DefaultValue("30") int diasDeLasDesestimadas,
                                   @DefaultValue("1") int versionDeLasNormas,
                                   @DefaultValue("renaserlab@gmail.com") String correoDeContacto,
                                   @DefaultValue("true") boolean normasAprobadas,
                                   @DefaultValue List<String> palabras) {

    ParametrosDeModeracion aParametros() {
        return new ParametrosDeModeracion(personasParaOcultarSola, plazoNormal, plazoCorto, topeDeDenunciasPorDia, desestimadasParaPerderPeso,
                diasDeLasDesestimadas, versionDeLasNormas, correoDeContacto, normasAprobadas);
    }
}
