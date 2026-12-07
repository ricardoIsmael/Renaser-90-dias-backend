package com.renaser.os.notifications.application.ports.out.notificacion;

import com.renaser.os.notifications.domain.model.notificacion.Notificacion;
import com.renaser.os.notifications.domain.model.notificacion.TipoNotificacion;
import com.renaser.os.shared.domain.UserId;

import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

public interface SaveNotificacionPort {

    Notificacion guardar(Notificacion notificacion);

    /**
     * Guarda muchas notificaciones nuevas en UNA sentencia y devuelve a quiénes se les guardó (plan de escala, foco 6a, E-706). La que choca con
     * {@code notificaciones_origen_evento_uk} (la misma persona, el mismo tipo y el mismo origen: el outbox reentregó el evento, C-7) no se guarda
     * ni falla: queda fuera de lo devuelto, igual que en {@code NotificacionService.guardarIdempotente}. El cuerpo {@code default} guarda de a
     * una, para los dobles de prueba; el adaptador real lo sobreescribe con un {@code INSERT … ON CONFLICT DO NOTHING RETURNING}.
     */
    default Set<UserId> guardarEnLote(List<Notificacion> notificaciones) {
        Set<UserId> guardadas = new LinkedHashSet<>();
        for (Notificacion notificacion : notificaciones) {
            guardadas.add(guardar(notificacion).usuarioId());
        }
        return guardadas;
    }

    /** UPDATE atomico filtrado por (id, usuarioId, no leida) — nunca "cargar y comparar despues"
     * (mismo patron que {@code notifications/repository.ts:markRead}: una carrera no puede tocar
     * la notificacion de otro). Devuelve 1 si movio {@code leidaEn}, 0 si ya estaba leida, no
     * existe o no es del usuario. */
    int marcarLeida(Long id, UserId usuarioId, Instant ahora);

    /** Vacia el badge completo. Devuelve cuantas filas cambiaron (0 es una respuesta valida). */
    int marcarTodasLeidas(UserId usuarioId, Instant ahora);

    /** Issue #165: marca leidas las no leidas del usuario con ese tipo, esa ruta y un cuerpo que cumpla el
     * patron {@code LIKE}, salvo {@code idVigente}. Un solo UPDATE atomico. Devuelve cuantas filas movio. */
    int marcarSuperadas(UserId usuarioId, TipoNotificacion tipo, String rutaApp, String cuerpoComo, Long idVigente,
                        Instant ahora);

    /** Retencion (CLAUDE.MD, `docs/historial/PLAN_DE_MODULOS.md` §5): purga filas mas viejas que {@code limite}. */
    int purgarAnterioresA(Instant limite);

    /** D-221: la purga más corta de un tipo ({@code MENSAJE_CHAT}). */
    int purgarDeTipoAnterioresA(TipoNotificacion tipo, Instant limite);
}
