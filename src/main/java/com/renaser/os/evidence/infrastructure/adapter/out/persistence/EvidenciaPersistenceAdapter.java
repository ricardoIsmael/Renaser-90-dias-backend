package com.renaser.os.evidence.infrastructure.adapter.out.persistence;

import com.renaser.os.evidence.api.EntregaDeEvidencia;
import com.renaser.os.evidence.api.EntregaDeEvidencia.ArchivoEntregado;
import com.renaser.os.evidence.api.EstadoValidacion;
import com.renaser.os.evidence.api.TipoEvidencia;
import com.renaser.os.evidence.application.ports.out.evidencia.LoadEvidenciaPort;
import com.renaser.os.evidence.application.ports.out.evidencia.SaveEvidenciaPort;
import com.renaser.os.evidence.domain.model.evidencia.Evidencia;
import com.renaser.os.evidence.domain.model.evidencia.EvidenciaId;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Component
class EvidenciaPersistenceAdapter implements LoadEvidenciaPort, SaveEvidenciaPort {

    private final SpringDataEvidenciaRepository repository;
    private final EvidenciaPersistenceMapper mapper;

    EvidenciaPersistenceAdapter(SpringDataEvidenciaRepository repository, EvidenciaPersistenceMapper mapper) {
        this.repository = repository;
        this.mapper = mapper;
    }

    @Override
    public Optional<Evidencia> byId(EvidenciaId id) {
        return repository.findById(id.value()).map(mapper::toDomain);
    }

    @Override
    public Optional<Evidencia> byIdParaEscritura(EvidenciaId id) {
        return repository.findByIdParaEscritura(id.value()).map(mapper::toDomain);
    }

    /**
     * C-4 (docs/historial/informes/auditoria-seguridad-concurrencia-2026-09-01.html): {@code @Transactional}
     * explícito y propio, a diferencia del resto de los métodos de lectura de esta clase.
     * {@code EvidenciaService.procesarLote} ya NO envuelve esta llamada en una transacción
     * externa (para no volver a atar el lock a las llamadas de IA que siguen después) —
     * sin esta anotación, un método de consulta sin anotación propia caería en el
     * {@code @Transactional(readOnly = true)} que Spring Data JPA aplica por defecto, y
     * Postgres no permite {@code SELECT ... FOR UPDATE} dentro de una transacción de solo
     * lectura. Sigue siendo una transacción corta: solo cubre el SELECT del lote, nunca
     * la IA.
     */
    @Override
    @Transactional
    public List<Evidencia> pendientesLote(Instant hasta, int limite) {
        return repository.pendientesLote(EstadoValidacionJpa.PENDIENTE, hasta, PageRequest.of(0, limite)).stream()
                .map(mapper::toDomain)
                .toList();
    }

    /**
     * Corta en seco con la coleccion vacia: un {@code IN ()} sin elementos no es SQL valido y
     * Hibernate lo traduce a un predicado siempre falso, pero igual va y vuelve a la base para
     * nada. Este metodo corre en cada carga de {@code GET /habit-tracks/today} — el dia que un
     * aprendiz no tenga ningun habito, que no cueste una consulta.
     */
    @Override
    public Set<UUID> registrosHabitoConEvidencia(Collection<UUID> registrosHabitoIds) {
        if (registrosHabitoIds == null || registrosHabitoIds.isEmpty()) {
            return Set.of();
        }
        return Set.copyOf(repository.registrosHabitoConEvidencia(registrosHabitoIds));
    }

    /** Mismo corte en seco con la colección vacía que {@link #registrosHabitoConEvidencia}. */
    @Override
    public Set<UUID> registrosHabitoConTextoDeAlMenos(Collection<UUID> registrosHabitoIds, int largoMinimo) {
        if (registrosHabitoIds == null || registrosHabitoIds.isEmpty()) {
            return Set.of();
        }
        return Set.copyOf(repository.registrosHabitoConTextoDeAlMenos(registrosHabitoIds, TipoEvidenciaJpa.TEXTO,
                largoMinimo));
    }

    @Override
    public Evidencia save(Evidencia evidencia) {
        var saved = repository.saveAndFlush(mapper.toEntity(evidencia));
        return mapper.toDomain(saved);
    }

    /** Un {@code persist} y no un {@code merge} ({@link EvidenciaJpaEntity#isNew()}, E-711): solo el INSERT, ahora (saveAndFlush, como {@link #save}). */
    @Override
    public Evidencia guardarNueva(Evidencia evidencia) {
        EvidenciaJpaEntity entidad = mapper.toEntity(evidencia);
        entidad.setNueva(true);
        return mapper.toDomain(repository.saveAndFlush(entidad));
    }

    /**
     * {@code limite + 1} filas (mismo truco que {@code community.PublicacionPersistenceAdapter.paginaDe}):
     * el llamador sabe si hay página siguiente sin un COUNT aparte.
     */
    @Override
    public List<Evidencia> buscar(FiltroEvidencia filtro, Instant cursor, int limite) {
        Specification<EvidenciaJpaEntity> spec = EvidenciaSpecifications.filtro(filtro, cursor);
        Pageable pageable = PageRequest.of(0, limite + 1, Sort.by(Sort.Direction.DESC, "creadoEn"));
        return repository.findAll(spec, pageable).getContent().stream().map(mapper::toDomain).toList();
    }

    /**
     * Reduce la lectura ordenada a una entrega por obligacion: se queda con la PRIMERA subida y,
     * si alguna de las filas de ese registro esta aprobada, propaga esa aprobacion. Reenviar tres
     * veces el mismo archivo sigue siendo una entrega (plan.md §8). Cada fila viaja ademas en
     * {@code evidencias}, para que la ficha de seguimiento pueda abrirla (spec 005).
     */
    @Override
    public Map<UUID, EntregaDeEvidencia> entregasDeRegistros(Collection<UUID> registrosHabitoIds) {
        if (registrosHabitoIds.isEmpty()) {
            return Map.of();
        }
        Map<UUID, List<Object[]>> filasPorRegistro = new LinkedHashMap<>();
        for (Object[] fila : repository.entregasDeRegistros(registrosHabitoIds)) {
            filasPorRegistro.computeIfAbsent((UUID) fila[0], registro -> new ArrayList<>()).add(fila);
        }
        Map<UUID, EntregaDeEvidencia> porRegistro = new LinkedHashMap<>();
        filasPorRegistro.forEach((registroId, filas) -> porRegistro.put(registroId, entregaDe(registroId, filas)));
        return porRegistro;
    }

    /** La consulta viene ordenada por subidaEn, asi que la primera fila ya es la mas temprana. */
    private static EntregaDeEvidencia entregaDe(UUID registroId, List<Object[]> filas) {
        Object[] primera = filas.getFirst();
        boolean aprobada = filas.stream().anyMatch(fila -> traducirEstadoValidacion(fila[3]) == EstadoValidacion.VALIDA);
        EstadoValidacion estado = aprobada ? EstadoValidacion.VALIDA : traducirEstadoValidacion(primera[3]);
        List<ArchivoEntregado> archivos = filas.stream()
                .map(fila -> new ArchivoEntregado((UUID) fila[1], TipoEvidencia.valueOf(String.valueOf(fila[4])),
                        (Instant) fila[2]))
                .toList();
        return new EntregaDeEvidencia(registroId, (UUID) primera[1], (Instant) primera[2], estado, filas.size(),
                archivos);
    }

    @Override
    public Map<UUID, UUID> evidenciasPrincipalesDeRocas(Collection<UUID> rocasDiariasIds) {
        if (rocasDiariasIds.isEmpty()) {
            return Map.of();
        }
        Map<UUID, UUID> porRoca = new LinkedHashMap<>();
        for (Object[] fila : repository.evidenciasDeRocas(rocasDiariasIds)) {
            // La lectura viene ordenada con la principal primero: la primera fila de cada roca es la que cuenta.
            porRoca.putIfAbsent((UUID) fila[0], (UUID) fila[1]);
        }
        return porRoca;
    }

    private static EstadoValidacion traducirEstadoValidacion(Object valor) {
        return EstadoValidacion.valueOf(String.valueOf(valor));
    }
}
