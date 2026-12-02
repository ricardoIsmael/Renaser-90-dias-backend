package com.renaser.os.moderacion.application.ports.in;

import com.renaser.os.moderacion.domain.model.AccionDeResolucion;
import com.renaser.os.moderacion.domain.model.TipoDeObjetoDenunciado;
import com.renaser.os.moderacion.domain.model.ContextoDeMensaje;
import com.renaser.os.moderacion.domain.model.MotivoConCantidad;
import com.renaser.os.shared.domain.UserId;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** La bandeja «Denuncias» de Administración (spec 061, FR-015 a FR-017). Nada de lo que devuelve dice quién denunció. */
public interface BandejaDeDenunciasUseCase {

    /**
     * @param soloAbiertas las abiertas (por atender) o las ya cerradas
     * @param formacion    el código de la formación, o {@code null} para todas
     * @throws com.renaser.os.shared.domain.NotAuthorizedException (403) si no es Administración, Alquimista o Soporte TI activos
     */
    List<ResumenDeDenuncia> listar(UserId actor, boolean soloAbiertas, String formacion, int pagina);

    /** @throws java.util.NoSuchElementException (404) si no existe, o si el caso es contra quien mira o lo denunció quien mira */
    DetalleDeDenuncia ver(UserId actor, UUID denunciaId);

    record ResumenDeDenuncia(UUID id, TipoDeObjetoDenunciado tipo, String formacion, int prioridad, String estado, AccionDeResolucion accion,
                             int personas, List<MotivoConCantidad> motivos, String extracto, Instant creadaEn, Instant venceEn, boolean vencida,
                             boolean ocultadaSola, Denunciado denunciado) {
    }

    /**
     * @param contexto los 5 mensajes anteriores (solo para un mensaje), sin nombres
     * @param detalles lo que escribieron quienes denunciaron, sin decir quién escribió cuál
     */
    record DetalleDeDenuncia(ResumenDeDenuncia resumen, String texto, String mediaUrl, List<ContextoDeMensaje> contexto, List<String> detalles,
                             boolean denuncianteMarcado, Instant resueltaEn) {
    }

    /** La persona cuyo contenido (o ella misma) se denunció. Es la única persona que Administración ve en un caso. */
    record Denunciado(UUID id, String nombre, String avatarUrl, String rol) {
    }
}
