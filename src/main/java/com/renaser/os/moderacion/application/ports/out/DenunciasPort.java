package com.renaser.os.moderacion.application.ports.out;

import com.renaser.os.moderacion.domain.model.AccionDeResolucion;
import com.renaser.os.moderacion.domain.model.ContextoDeMensaje;
import com.renaser.os.moderacion.domain.model.MotivoConCantidad;
import com.renaser.os.moderacion.domain.model.MotivoDeDenuncia;
import com.renaser.os.moderacion.domain.model.TipoDeObjetoDenunciado;
import com.renaser.os.shared.domain.UserId;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Los casos de denuncia y quién denunció cada uno (spec 061). {@code denunciantes_de_caso} es el único lugar donde queda la identidad de quien denuncia: ningún
 * método de este puerto la devuelve hacia la API, salvo {@link #denunciantesDe} que solo usa el servicio que arma el aviso de «resuelta», nunca una respuesta.
 */
public interface DenunciasPort {

    /** Si {@code persona} ya denunció ese objeto, en un caso abierto o en uno ya resuelto. */
    boolean yaDenuncio(UserId persona, TipoDeObjetoDenunciado tipo, UUID objetivoId);

    /** Los ids de las publicaciones, comentarios y mensajes que {@code persona} denunció (para que ella deje de verlos). Una consulta; nunca los de otras personas. */
    java.util.Set<UUID> contenidoDenunciadoPor(UserId persona);

    /** Cuántas denuncias hizo {@code persona} desde {@code desde} (el tope diario). */
    long denunciasDesde(UserId persona, Instant desde);

    /** Cuántas denuncias de {@code persona} terminaron desestimadas desde {@code desde} (FR-009). */
    long desestimadasDesde(UserId persona, Instant desde);

    /**
     * Abre el caso del objeto, o suma al que ya está abierto (un solo caso abierto por objeto: índice único), y registra a la persona como denunciante. Es una
     * sola operación atómica: dos denuncias a la vez sobre lo mismo terminan en un caso con dos denunciantes.
     */
    ResultadoDelRegistro registrar(NuevaDenuncia nueva);

    /** Cuántas personas distintas con peso válido tiene el caso. */
    int personasConPeso(UUID denunciaId);

    /** Los motivos distintos que tiene el caso (para saber si alguno impide ocultar sola). */
    List<MotivoDeDenuncia> motivosDe(UUID denunciaId);

    /** Marca el caso como ocultado solo y lo sube a la prioridad más alta (queda primero en la bandeja). */
    void marcarOcultadaSola(UUID denunciaId);

    Optional<CasoDeDenuncia> porId(UUID denunciaId);

    /** Los casos de la bandeja, sin los del propio {@code mirando} (como denunciado ni como denunciante). Orden: prioridad, plazo. */
    List<CasoDeDenuncia> bandeja(FiltroDeBandeja filtro, UserId mirando, int pagina, int tamano);

    /** Cuántos motivos de cada tipo tiene el caso. */
    List<MotivoConCantidad> motivosConCantidad(UUID denunciaId);

    /** Los textos de detalle que escribieron quienes denunciaron, sin decir quién escribió cuál. */
    List<String> detallesDe(UUID denunciaId);

    /** Si el caso tiene al menos una denuncia con peso 0 de alguien con muchas desestimadas (FR-009). */
    boolean tieneDenuncianteMarcado(UUID denunciaId);

    /** Quiénes denunciaron (las cuentas que siguen existiendo). Solo para avisarles el resultado y para excluirlos de la bandeja: nunca sale de aquí hacia la API. */
    List<UserId> denunciantesDe(UUID denunciaId);

    /** Cierra el caso si sigue abierto. {@code false} si ya lo había cerrado otra persona (dos personas atendiendo a la vez). */
    boolean resolver(UUID denunciaId, AccionDeResolucion accion, UserId resueltaPor, Instant ahora);

    /** Resuelve, con la acción del sistema, todos los casos abiertos contra {@code persona} (su cuenta se suspendió). Devuelve cuántos. */
    int resolverLosDeUnaPersona(UserId persona, AccionDeResolucion accion, Instant ahora);

    /** Casos abiertos cuya mitad de plazo ya pasó y a los que aún no se avisó; los marca de una vez (un aviso por caso). */
    List<CasoDeDenuncia> reclamarLosDeMitadDePlazo(Instant ahora);

    /** Casos abiertos cuyo plazo venció y a los que aún no se avisó; los marca de una vez. */
    List<CasoDeDenuncia> reclamarLosVencidos(Instant ahora);

    record NuevaDenuncia(UUID id, UUID denuncianteFilaId, UserId denunciante, TipoDeObjetoDenunciado tipo, UUID objetivoId, UUID conversacionId,
                         UserId autorDelObjetivo, String formacion, String copiaTexto, String copiaMediaRuta, List<ContextoDeMensaje> copiaContexto,
                         MotivoDeDenuncia motivo, String detalle, int peso, int prioridad, Instant creadaEn, Instant venceEn) {
    }

    /** {@code casoNuevo}: este pedido abrió el caso. {@code denunciaNueva}: la persona no había denunciado antes (si no, fue un reintento o una carrera). */
    record ResultadoDelRegistro(UUID denunciaId, boolean casoNuevo, boolean denunciaNueva) {
    }

    record CasoDeDenuncia(UUID id, String formacion, TipoDeObjetoDenunciado tipo, UUID objetivoId, UUID conversacionId, UserId autorDelObjetivo,
                          String copiaTexto, String copiaMediaRuta, List<ContextoDeMensaje> copiaContexto, int prioridad, String estado,
                          AccionDeResolucion accion, Instant creadaEn, Instant venceEn, Instant resueltaEn, UserId resueltaPor,
                          boolean ocultadaSola, int personas) {
    }

    /** {@code soloAbiertas}: las abiertas (por atender) o las ya cerradas. {@code formacion}: el código, o {@code null} para todas. */
    record FiltroDeBandeja(boolean soloAbiertas, String formacion) {
    }
}
