package com.renaser.os.moderacion.application.services;

import java.time.Duration;

/**
 * Los números de la moderación de Comunidad (spec 061). Ninguno es regla clavada en el código: el dueño aprueba los valores y se cambian por configuración
 * ({@code renaser.moderacion.*}), sin migración. Los valores de partida son los de la spec: 3 personas, 24 h (12 h), 20 al día, 5 desestimadas en 30 días.
 *
 * @param personasParaOcultarSola cuántas personas distintas con peso ocultan solo un contenido; <b>0 = apagado</b> (decisión del dueño del 30/11: nada se oculta solo)
 * @param normasAprobadas {@code true} desde que el dueño aprobó el texto de las normas (30/11); {@code false} las marca como borrador en la API
 */
public record ParametrosDeModeracion(int personasParaOcultarSola, Duration plazoNormal, Duration plazoCorto, int topeDeDenunciasPorDia,
                                     int desestimadasParaPerderPeso, int diasDeLasDesestimadas, int versionDeLasNormas, String correoDeContacto,
                                     boolean normasAprobadas) {
}
