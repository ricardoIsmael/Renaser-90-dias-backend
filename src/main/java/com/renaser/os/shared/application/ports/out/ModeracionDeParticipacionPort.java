package com.renaser.os.shared.application.ports.out;

import com.renaser.os.shared.domain.UserId;

import java.util.Set;

/**
 * Lo que `community` y `chat` le preguntan a la moderación de Comunidad (spec 061) sin importar el módulo que la hace: quién oculta a quién, si el texto
 * está permitido y si la persona aceptó las normas. Vive en `shared` y lo implementa `moderacion` (inversión de dependencias, como {@code Interruptores}):
 * `moderacion` necesita los contratos públicos de `community` y de `chat` para leer y ocultar contenido, y si ellos importaran `moderacion` habría un ciclo.
 *
 * <p>Todo tiene un valor por omisión que no hace nada, así una prueba de un servicio suelto —y cualquier contexto sin `moderacion`— se comporta como antes
 * de la spec 061. El sustituto de producción es {@link #SIN_MODERACION}: es lo que usan los constructores que ya existían.
 */
public interface ModeracionDeParticipacionPort {

    /** No oculta a nadie, no filtra texto y no exige normas: el comportamiento de antes de la spec 061. */
    ModeracionDeParticipacionPort SIN_MODERACION = new ModeracionDeParticipacionPort() { };

    /**
     * Las personas cuyo Muro (publicaciones, comentarios, reacciones) NO ve {@code quienMira}: las que bloqueó y las que silenció, con el bloqueo vigente (un
     * bloqueo en pausa por una relación protegida no cuenta). Una consulta por lectura, nunca una por fila.
     */
    default Set<UserId> ocultasEnElMuro(UserId quienMira) {
        return Set.of();
    }

    /**
     * Los ids de lo que {@code quien} denunció (publicaciones, comentarios y mensajes): desde que denuncia, ya no lo ve (decisión del dueño, 30/11). Es solo para ella:
     * lo denunciado sigue visible para los demás hasta que Administración decida.
     */
    default Set<java.util.UUID> denunciadosPor(UserId quien) {
        return Set.of();
    }

    /** Las personas que {@code quien} bloqueó (no las silenció) y siguen bloqueadas: de ellas no ve chat 1 a 1 ni sus mensajes de grupo. */
    default Set<UserId> bloqueadasPor(UserId quien) {
        return Set.of();
    }

    /** Las personas que bloquearon a {@code persona}, con el bloqueo vigente: no se les entrega nada suyo. */
    default Set<UserId> queBloquearonA(UserId persona) {
        return Set.of();
    }

    /**
     * @throws com.renaser.os.shared.domain.RechazoConCodigoException 400 {@code CONTENIDO_NO_PERMITIDO} si algún texto trae lenguaje no permitido
     */
    default void exigirTextoPermitido(String... textos) {
    }

    /**
     * Solo cuando el interruptor {@code muro.normas} está prendido.
     *
     * @throws com.renaser.os.shared.domain.RechazoConCodigoException 409 {@code NORMAS_SIN_ACEPTAR} si no aceptó la versión vigente
     */
    default void exigirNormasAceptadas(UserId persona) {
    }
}
