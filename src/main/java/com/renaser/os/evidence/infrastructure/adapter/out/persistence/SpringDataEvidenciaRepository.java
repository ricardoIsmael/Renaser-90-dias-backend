package com.renaser.os.evidence.infrastructure.adapter.out.persistence;

import jakarta.persistence.LockModeType;
import jakarta.persistence.QueryHint;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * {@code JpaSpecificationExecutor} habilita {@code buscar} (hueco #19/#20): hasta 5
 * filtros opcionales (participante, estado, tipo de destino, desde, hasta) más el cursor
 * de keyset — con el patrón de un método JPQL por combinación que usa
 * {@code community.SpringDataPublicacionRepository} (E-31,
 * {@code docs/BITACORA_ERRORES.md}) serían 2^6 métodos. Con {@code Specification} cada
 * predicado se agrega SOLO si el filtro tiene valor — nunca se genera un
 * {@code :param IS NULL}, así que E-31 no puede repetirse acá por construcción, sin
 * necesidad de partir en métodos. Ver {@link EvidenciaSpecifications}.
 */
interface SpringDataEvidenciaRepository extends JpaRepository<EvidenciaJpaEntity, UUID>,
        JpaSpecificationExecutor<EvidenciaJpaEntity> {

    /**
     * Bloqueo pesimista para el camino de ESCRITURA (anular veredicto) — mismo patrón
     * que {@code SpringDataRocaDiariaRepository.findByIdParaEscritura}. Sin él, dos
     * admins concurrentes (o un doble clic) leen la misma evidencia con
     * {@code penalizacionAplicada=true}, ambas pasan la validación en memoria y ambas
     * piden a {@code points} que revierta la penalización: doble reversión (C-13,
     * docs/historial/informes/auditoria-seguridad-concurrencia-2026-09-01.html).
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT e FROM EvidenciaJpaEntity e WHERE e.id = :id")
    Optional<EvidenciaJpaEntity> findByIdParaEscritura(@Param("id") UUID id);

    /**
     * {@code FOR UPDATE SKIP LOCKED} sobre {@code evidencias_cola_ia_idx} — mismo idiom
     * que {@code calendar.SpringDataRecordatorioRepository.vencidosPendientes}
     * (PESSIMISTIC_WRITE + hint de lock timeout -2, que Hibernate traduce a SKIP LOCKED
     * en el dialecto Postgres). Seguro con múltiples instancias del scheduler corriendo
     * a la vez: cada una se lleva un lote disjunto de la cola de validación IA.
     */
    /**
     * Proyecta SOLO la columna {@code registro_habito_id}, no la entidad: la pregunta que
     * responde es "cuales de estos ya tienen evidencia", asi que traer las filas enteras seria
     * cargar bytes, EXIF y notas de validacion para tirarlos. {@code DISTINCT} porque un mismo
     * registro admite varias evidencias (la tabla no lo limita, ver
     * {@code EvidenciaRegistroService.solicitarUrl}). Se resuelve contra
     * {@code evidencias_registro_idx}, el indice parcial del baseline.
     */
    @Query("SELECT DISTINCT e.registroHabitoId FROM EvidenciaJpaEntity e WHERE e.registroHabitoId IN :ids")
    List<UUID> registrosHabitoConEvidencia(@Param("ids") Collection<UUID> ids);

    /**
     * Como {@link #registrosHabitoConEvidencia} pero solo cuenta una evidencia de TEXTO de al menos
     * {@code largoMinimo} caracteres sin los espacios de los bordes. Misma proyección de una columna y mismo índice
     * parcial; el largo se mide en la base para no traer el texto al servidor.
     */
    @Query("""
            SELECT DISTINCT e.registroHabitoId FROM EvidenciaJpaEntity e
            WHERE e.registroHabitoId IN :ids AND e.tipo = :tipo AND LENGTH(TRIM(e.contenidoTexto)) >= :largoMinimo
            """)
    List<UUID> registrosHabitoConTextoDeAlMenos(@Param("ids") Collection<UUID> ids,
                                                 @Param("tipo") TipoEvidenciaJpa tipo,
                                                 @Param("largoMinimo") int largoMinimo);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints(@QueryHint(name = "jakarta.persistence.lock.timeout", value = "-2"))
    @Query("SELECT e FROM EvidenciaJpaEntity e WHERE e.estadoValidacion = :estado AND e.subidaEn <= :hasta "
            + "ORDER BY e.subidaEn ASC")
    List<EvidenciaJpaEntity> pendientesLote(@Param("estado") EstadoValidacionJpa estado, @Param("hasta") Instant hasta,
                                             Pageable pageable);

    /**
     * Entregas de esos registros, una fila por evidencia, ordenadas por fecha de subida.
     *
     * <p>La reduccion a "una entrega por obligacion" se hace en memoria y no con GROUP BY: hace
     * falta el id de la evidencia MAS TEMPRANA junto con su fecha, y eso en JPQL obliga a una
     * subconsulta correlacionada por registro. Con las 20-40 obligaciones de una semana de diez
     * alumnos, agrupar en Java sobre una lectura ordenada es mas simple y mas barato que pelear
     * el SQL. Se resuelve contra {@code evidencias_registro_idx}.
     */
    @Query("""
            SELECT e.registroHabitoId, e.id, e.subidaEn, e.estadoValidacion, e.tipo
            FROM EvidenciaJpaEntity e
            WHERE e.registroHabitoId IN :ids
            ORDER BY e.registroHabitoId, e.subidaEn ASC
            """)
    List<Object[]> entregasDeRegistros(@Param("ids") Collection<UUID> ids);

    /**
     * Las evidencias de esas rocas, la principal primero y despues la mas temprana: la reduccion a «una por roca» se
     * hace en el adaptador, sobre una lectura ordenada. Se resuelve contra {@code evidencias_roca_idx}.
     */
    @Query("""
            SELECT e.rocaDiariaId, e.id
            FROM EvidenciaJpaEntity e
            WHERE e.rocaDiariaId IN :ids
            ORDER BY e.rocaDiariaId, e.esPrincipal DESC, e.subidaEn ASC
            """)
    List<Object[]> evidenciasDeRocas(@Param("ids") Collection<UUID> ids);
}
