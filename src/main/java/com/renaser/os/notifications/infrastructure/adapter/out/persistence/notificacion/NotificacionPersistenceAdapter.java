package com.renaser.os.notifications.infrastructure.adapter.out.persistence.notificacion;

import com.renaser.os.notifications.application.ports.out.notificacion.LoadNotificacionPort;
import com.renaser.os.notifications.application.ports.out.notificacion.SaveNotificacionPort;
import com.renaser.os.notifications.domain.model.notificacion.Notificacion;
import com.renaser.os.notifications.domain.model.notificacion.TipoNotificacion;
import com.renaser.os.shared.domain.UserId;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.sql.PreparedStatement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;
import java.util.List;

@Component
class NotificacionPersistenceAdapter implements LoadNotificacionPort, SaveNotificacionPort {

    /**
     * El único tipo que no se ve en la campana ({@link TipoNotificacion#seVeEnLaCampana}, D-221). Una
     * prueba recorre el enum y falla si aparece otro, para que esta constante no se quede corta.
     */
    static final TipoNotificacionJpa FUERA_DE_LA_CAMPANA = TipoNotificacionJpa.MENSAJE_CHAT;

    /**
     * Foco 6a (E-706): todas las filas de un lote en UNA sentencia. Las columnas que cambian por persona (usuario, título, cuerpo, ruta) viajan
     * como arreglos y {@code unnest} las vuelve filas (también la hora de cada una); el tipo y el origen son los del lote. {@code ON CONFLICT … DO NOTHING} sobre el
     * índice parcial {@code notificaciones_origen_evento_uk} (V16) hace lo mismo que {@code existePorOrigen} + el {@code catch} del camino de a
     * una: la fila repetida no se guarda ni rompe el lote, y {@code RETURNING} dice a quiénes sí se les guardó.
     */
    static final String INSERTAR_EN_LOTE = """
            INSERT INTO renaser.notificaciones (usuario_id, tipo, titulo, cuerpo, ruta_app, creado_en, origen_evento_id)
            SELECT fila.usuario_id, CAST(? AS renaser.tipo_notificacion), fila.titulo, fila.cuerpo, fila.ruta_app, fila.creado_en, ?
            FROM unnest(?::uuid[], ?::text[], ?::text[], ?::text[], ?::timestamptz[]) AS fila(usuario_id, titulo, cuerpo, ruta_app, creado_en)
            ON CONFLICT (usuario_id, tipo, origen_evento_id) WHERE origen_evento_id IS NOT NULL DO NOTHING
            RETURNING usuario_id
            """;

    private final SpringDataNotificacionRepository repository;
    private final NotificacionPersistenceMapper mapper;
    private final JdbcTemplate jdbcTemplate;

    NotificacionPersistenceAdapter(SpringDataNotificacionRepository repository,
                                    NotificacionPersistenceMapper mapper, JdbcTemplate jdbcTemplate) {
        this.repository = repository;
        this.mapper = mapper;
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public List<Notificacion> bandeja(UserId usuarioId, Instant desde, int limite) {
        return repository
                .findByUsuarioIdAndTipoNotAndCreadoEnGreaterThanEqualOrderByCreadoEnDesc(usuarioId.value(),
                        FUERA_DE_LA_CAMPANA, desde, PageRequest.of(0, limite))
                .stream()
                .map(mapper::toDomain)
                .toList();
    }

    @Override
    public boolean existeDe(Long id, UserId usuarioId) {
        return repository.existsByIdAndUsuarioId(id, usuarioId.value());
    }

    @Override
    public long contarNoLeidas(UserId usuarioId, Instant desde) {
        return repository.countByUsuarioIdAndTipoNotAndLeidaEnIsNullAndCreadoEnGreaterThanEqual(usuarioId.value(),
                FUERA_DE_LA_CAMPANA, desde);
    }

    @Override
    public boolean existePorOrigen(UserId usuarioId, TipoNotificacion tipo, UUID origenEventoId) {
        // Sin origen no hay deduplicacion que consultar: el indice unico es PARCIAL y solo cubre
        // las filas con `origen_evento_id` no nulo (C-7/V16).
        if (origenEventoId == null) {
            return false;
        }
        return repository.existsByUsuarioIdAndTipoAndOrigenEventoId(usuarioId.value(),
                TipoNotificacionJpa.valueOf(tipo.name()), origenEventoId);
    }

    @Override
    public Notificacion guardar(Notificacion notificacion) {
        var guardada = repository.save(mapper.toEntity(notificacion));
        return mapper.toDomain(guardada);
    }

    /**
     * Ver {@link #INSERTAR_EN_LOTE}. Todas las notificaciones del lote son del mismo tipo y del mismo origen (las arma
     * {@code NotificacionService.emitirEnLote}); si no, es un error de quien llama.
     */
    @Override
    public Set<UserId> guardarEnLote(List<Notificacion> notificaciones) {
        Set<UserId> guardadas = new LinkedHashSet<>();
        if (notificaciones.isEmpty()) {
            return guardadas;
        }
        Notificacion primera = notificaciones.getFirst();
        for (Notificacion n : notificaciones) {
            if (n.tipo() != primera.tipo() || !java.util.Objects.equals(n.origenEventoId(), primera.origenEventoId())) {
                throw new IllegalArgumentException("Un lote de notificaciones lleva un solo tipo y un solo origen");
            }
        }
        UUID[] usuarios = notificaciones.stream().map(n -> n.usuarioId().value()).toArray(UUID[]::new);
        String[] titulos = notificaciones.stream().map(Notificacion::titulo).toArray(String[]::new);
        String[] cuerpos = notificaciones.stream().map(Notificacion::cuerpo).toArray(String[]::new);
        String[] rutas = notificaciones.stream().map(Notificacion::rutaApp).toArray(String[]::new);
        Timestamp[] horas = notificaciones.stream().map(n -> Timestamp.from(n.creadoEn())).toArray(Timestamp[]::new);
        jdbcTemplate.query(conexion -> {
            PreparedStatement sentencia = conexion.prepareStatement(INSERTAR_EN_LOTE);
            sentencia.setString(1, TipoNotificacionJpa.valueOf(primera.tipo().name()).name());
            sentencia.setObject(2, primera.origenEventoId(), java.sql.Types.OTHER);
            sentencia.setArray(3, conexion.createArrayOf("uuid", usuarios));
            sentencia.setArray(4, conexion.createArrayOf("text", titulos));
            sentencia.setArray(5, conexion.createArrayOf("text", cuerpos));
            sentencia.setArray(6, conexion.createArrayOf("text", rutas));
            sentencia.setArray(7, conexion.createArrayOf("timestamptz", horas));
            return sentencia;
        }, fila -> {
            guardadas.add(UserId.of(fila.getObject("usuario_id", UUID.class)));
        });
        return guardadas;
    }

    @Override
    public int marcarLeida(Long id, UserId usuarioId, Instant ahora) {
        return repository.marcarLeida(id, usuarioId.value(), ahora);
    }

    @Override
    public int marcarSuperadas(UserId usuarioId, TipoNotificacion tipo, String rutaApp, String cuerpoComo,
                               Long idVigente, Instant ahora) {
        return repository.marcarSuperadas(usuarioId.value(), TipoNotificacionJpa.valueOf(tipo.name()), rutaApp,
                cuerpoComo, idVigente, ahora);
    }

    @Override
    public int marcarTodasLeidas(UserId usuarioId, Instant ahora) {
        return repository.marcarTodasLeidas(usuarioId.value(), ahora);
    }

    /**
     * <b>Con su transacción (E-425, 2026-09-29).</b> Sin ella, llamada desde el cron (que no abre
     * ninguna), el DELETE falla con «No active transaction for update or delete query»: la purga de 90
     * días no borraba nada (no se notó porque todavía no hay filas tan viejas). Las pruebas del adaptador corren con {@code @Transactional} de clase y
     * lo tapaban; lo encontró {@code MensajeDeChatAvisoIT}, que llama al cron sin transacción.
     */
    @Override
    @Transactional
    public int purgarAnterioresA(Instant limite) {
        return repository.deleteByCreadoEnBefore(limite);
    }

    @Override
    @Transactional
    public int purgarDeTipoAnterioresA(TipoNotificacion tipo, Instant limite) {
        return repository.deleteByTipoAndCreadoEnBefore(TipoNotificacionJpa.valueOf(tipo.name()), limite);
    }
}
