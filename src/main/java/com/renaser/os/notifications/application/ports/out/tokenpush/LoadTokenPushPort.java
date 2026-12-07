package com.renaser.os.notifications.application.ports.out.tokenpush;

import com.renaser.os.notifications.domain.model.tokenpush.TokenPush;
import com.renaser.os.shared.domain.UserId;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public interface LoadTokenPushPort {

    /** Todas las suscripciones registradas para un usuario (Android/iOS/Web). */
    List<TokenPush> tokensDe(UserId usuarioId);

    /**
     * {@link #tokensDe} de muchas personas en una lectura (plan de escala, foco 6a, E-706); quien no tiene tokens no está en el mapa. El cuerpo
     * {@code default} pregunta de a una, para los dobles de prueba; el adaptador real lo sobreescribe con una consulta.
     */
    default Map<UserId, List<TokenPush>> tokensDeVarios(Collection<UserId> usuarios) {
        Map<UserId, List<TokenPush>> porUsuario = new HashMap<>();
        for (UserId usuario : usuarios) {
            List<TokenPush> tokens = tokensDe(usuario);
            if (!tokens.isEmpty()) {
                porUsuario.put(usuario, tokens);
            }
        }
        return porUsuario;
    }
}
