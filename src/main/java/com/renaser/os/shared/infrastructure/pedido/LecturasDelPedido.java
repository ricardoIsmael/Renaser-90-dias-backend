package com.renaser.os.shared.infrastructure.pedido;

import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * La memoria de UN pedido HTTP para las lecturas de persona que todos los módulos repiten con el mismo id (E-703, foco 4
 * del plan de escala): la fila del usuario, el resumen de su participación y su pertenencia a formaciones. Antes cada
 * colaborador del caso de uso volvía a pedir lo mismo: la participación salía 4–18 veces por pedido y el usuario 3–6.
 *
 * <p>Reglas, para que nunca sirva un dato viejo:
 * <ul>
 *   <li><b>Solo dentro de un pedido HTTP real</b>, abierta por {@link MemoriaDelPedidoFilter} y leída en el hilo que lo
 *   atiende ({@link RequestContextHolder}). Sin pedido
 *   (tareas programadas, oyentes de eventos en otro hilo, {@code @Async}, el cuerpo de una descarga en streaming) cada
 *   lectura va a la base como siempre. Nada sobrevive al pedido: vive en sus atributos y se va con él.</li>
 *   <li><b>Se apaga para el resto del pedido con la primera escritura</b> a lo que estas lecturas leen
 *   ({@code usuarios}, {@code participantes_programa}, {@code formaciones_personal}, {@code roles_personalizados}, y lo
 *   que las cambia por clave foránea: borrar un grupo o un perfil de mentor). Quien escribe ahí llama a
 *   {@link #olvidarTodo()}; {@code EscriturasQueOlvidanLasLecturasDelPedidoTest} rompe el build si una escritura nueva no
 *   lo hace. Apagarla, y no solo vaciarla, cubre también el rollback: lo leído después de escribir no se recuerda.</li>
 *   <li>Lo que se guarda es lo que devolvió la base, sin copiar reglas: el adaptador decide qué guarda (una fila, una
 *   entidad separada que vuelve a mapear en cada llamada, un registro inmutable) para que cada llamador reciba un objeto
 *   propio.</li>
 * </ul>
 */
public final class LecturasDelPedido {

    /** El nombre del atributo del pedido donde vive la memoria. */
    static final String ATRIBUTO = LecturasDelPedido.class.getName();

    private LecturasDelPedido() {
    }

    /**
     * Lo recordado en este pedido para ({@code espacio}, {@code clave}); si no hay, lo lee con {@code leer} y lo recuerda.
     * Sin pedido HTTP, o con la memoria apagada por una escritura, siempre llama a {@code leer}.
     *
     * @param leer no debe devolver {@code null} (use {@link Optional} para «no existe»)
     */
    public static <V> V recordar(String espacio, Object clave, Supplier<V> leer) {
        Memoria memoria = memoria();
        if (memoria == null) {
            return leer.get();
        }
        Object recordado = memoria.valores.get(new Clave(espacio, clave));
        if (recordado != null) {
            @SuppressWarnings("unchecked")
            V valor = (V) recordado;
            return valor;
        }
        // Sin computeIfAbsent a propósito: la lectura puede volver a entrar a la memoria (otro espacio) y un
        // ConcurrentHashMap no admite que se modifique desde adentro de su propio computeIfAbsent.
        V leido = leer.get();
        if (!memoria.apagada && leido != null) {
            memoria.valores.put(new Clave(espacio, clave), leido);
        }
        return leido;
    }

    /** Anota lo que una lectura EN LOTE ya trajo, para que la lectura de a uno del mismo id no vuelva a la base. */
    public static void anotar(String espacio, Object clave, Object valor) {
        Memoria memoria = memoria();
        if (memoria != null && !memoria.apagada && valor != null) {
            memoria.valores.put(new Clave(espacio, clave), valor);
        }
    }

    /**
     * Olvida todo lo recordado y apaga la memoria hasta que termine el pedido. Lo llama toda escritura a lo que estas
     * lecturas leen. Sin pedido HTTP no hace nada.
     */
    public static void olvidarTodo() {
        RequestAttributes atributos = RequestContextHolder.getRequestAttributes();
        if (atributos != null && atributos.getAttribute(ATRIBUTO, RequestAttributes.SCOPE_REQUEST) instanceof Memoria memoria) {
            memoria.apagada = true;
            memoria.valores.clear();
        }
    }

    /**
     * Abre la memoria de un pedido HTTP real. Solo la llama {@link MemoriaDelPedidoFilter}: un {@link RequestContextHolder}
     * sin ella (el pedido simulado que las pruebas de Spring dejan durante todo un método, E-703) no recuerda nada.
     */
    static void abrir(jakarta.servlet.ServletRequest pedido) {
        if (pedido.getAttribute(ATRIBUTO) == null) {
            pedido.setAttribute(ATRIBUTO, new Memoria());
        }
    }

    /** Cierra la memoria al terminar el pedido: lo que corra después (un despacho asíncrono) va a la base. */
    static void cerrar(jakarta.servlet.ServletRequest pedido) {
        if (pedido.getAttribute(ATRIBUTO) instanceof Memoria memoria) {
            memoria.apagada = true;
            memoria.valores.clear();
        }
    }

    /** La memoria del pedido en curso, o {@code null} si no hay pedido, si el filtro no la abrió o si está apagada. */
    private static Memoria memoria() {
        RequestAttributes atributos = RequestContextHolder.getRequestAttributes();
        if (atributos == null
                || !(atributos.getAttribute(ATRIBUTO, RequestAttributes.SCOPE_REQUEST) instanceof Memoria memoria)) {
            return null;
        }
        return memoria.apagada ? null : memoria;
    }

    private record Clave(String espacio, Object clave) {
    }

    private static final class Memoria {
        private final Map<Clave, Object> valores = new ConcurrentHashMap<>();
        private volatile boolean apagada;
    }
}
