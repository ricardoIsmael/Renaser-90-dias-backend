package com.renaser.os.habits.infrastructure.adapter.out.persistence.registro;

import com.renaser.os.users.api.HabitoLogrosFinder;
import com.renaser.os.habits.application.ports.out.registro.LoadRegistroHabitoPort;
import com.renaser.os.habits.application.ports.out.registro.RetirarObligacionesPausadasPort;
import com.renaser.os.habits.application.ports.out.registro.SaveRegistroHabitoPort;
import com.renaser.os.habits.domain.model.habito.HabitoId;
import com.renaser.os.habits.domain.model.registro.RegistroHabito;
import com.renaser.os.habits.domain.model.registro.RegistroHabitoId;
import com.renaser.os.shared.domain.UserId;
import jakarta.persistence.EntityManager;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.stereotype.Component;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

/** Implementa ademas {@link HabitoLogrosFinder}, el contrato PUBLICO hacia otros modulos
 * — mismo patron que {@code EntradaDiarioPersistenceAdapter} de este mismo modulo. */
@Component
class RegistroHabitoPersistenceAdapter implements LoadRegistroHabitoPort, SaveRegistroHabitoPort, HabitoLogrosFinder, RetirarObligacionesPausadasPort {

    /**
     * Foco 7 (E-707): los tracks nuevos de un día en UNA sentencia, con las MISMAS columnas y el mismo {@code ON CONFLICT} que
     * {@link SpringDataRegistroHabitoRepository#insertarSiNoExiste}. Cada columna viaja como un arreglo de texto y {@code unnest} las empareja
     * posición a posición (como {@code NotificacionPersistenceAdapter}); el texto se convierte al tipo de la columna en la misma sentencia, así
     * que los valores son los mismos que guardaba el INSERT de a uno. {@code RETURNING} devuelve solo los que entraron.
     */
    static final String INSERTAR_LOS_QUE_FALTEN = """
            INSERT INTO renaser.registros_habito (id, participante_id, habito_id, fecha_ejecucion, dia_programa,
                tipo_dia, es_opcional, estado, puntos_otorgados, respuesta_texto, calificacion_productividad,
                entrada_diario_id, completado_en, creado_en, actualizado_en)
            SELECT f.id, f.participante_id, f.habito_id, f.fecha_ejecucion, f.dia_programa,
                CAST(f.tipo_dia AS renaser.tipo_dia), f.es_opcional, CAST(f.estado AS renaser.estado_registro), f.puntos_otorgados,
                f.respuesta_texto, f.calificacion_productividad, f.entrada_diario_id, f.completado_en, f.creado_en, f.actualizado_en
            FROM unnest(?::uuid[], ?::uuid[], ?::uuid[], ?::date[], ?::smallint[], ?::text[], ?::boolean[], ?::text[], ?::smallint[],
                        ?::text[], ?::smallint[], ?::uuid[], ?::timestamptz[], ?::timestamptz[], ?::timestamptz[])
                AS f(id, participante_id, habito_id, fecha_ejecucion, dia_programa, tipo_dia, es_opcional, estado, puntos_otorgados,
                     respuesta_texto, calificacion_productividad, entrada_diario_id, completado_en, creado_en, actualizado_en)
            ON CONFLICT (participante_id, habito_id, fecha_ejecucion) DO NOTHING
            RETURNING id
            """;

    private final SpringDataRegistroHabitoRepository repository;
    private final RegistroHabitoPersistenceMapper mapper;
    private final JdbcTemplate jdbcTemplate;
    private final EntityManager entityManager;

    RegistroHabitoPersistenceAdapter(SpringDataRegistroHabitoRepository repository,
                                      RegistroHabitoPersistenceMapper mapper, JdbcTemplate jdbcTemplate,
                                      EntityManager entityManager) {
        this.repository = repository;
        this.mapper = mapper;
        this.jdbcTemplate = jdbcTemplate;
        this.entityManager = entityManager;
    }

    @Override
    public java.util.Set<UserId> participantesConRegistrosSinTerminarEntre(LocalDate desde, LocalDate hasta) {
        return repository.participantesConRegistrosSinTerminarEntre(desde, hasta).stream().map(UserId::of)
                .collect(java.util.stream.Collectors.toSet());
    }

    @Override
    public Optional<RegistroHabito> byIdParaEscritura(RegistroHabitoId id) {
        return repository.findByIdParaEscritura(id.value()).map(mapper::toDomain);
    }

    @Override
    public Optional<RegistroHabito> byId(RegistroHabitoId id) {
        return repository.findById(id.value()).map(mapper::toDomain);
    }

    @Override
    public Optional<RegistroHabito> porParticipanteHabitoYFecha(UserId participanteId, HabitoId habitoId,
                                                                  LocalDate fecha) {
        return repository.findByParticipanteIdAndHabitoIdAndFechaEjecucion(participanteId.value(), habitoId.value(),
                fecha).map(mapper::toDomain);
    }

    @Override
    public Optional<RegistroHabito> porParticipanteHabitoYFechaParaEscritura(UserId participanteId, HabitoId habitoId,
                                                                               LocalDate fecha) {
        return repository.findByParticipanteHabitoYFechaParaEscritura(participanteId.value(), habitoId.value(), fecha)
                .map(mapper::toDomain);
    }

    @Override
    public List<RegistroHabito> porParticipanteYFecha(UserId participanteId, LocalDate fecha) {
        return repository.findByParticipanteIdAndFechaEjecucion(participanteId.value(), fecha).stream()
                .map(mapper::toDomain).toList();
    }

    @Override
    public Map<HabitoId, Integer> diaProgramaMasAltoGeneradoPorHabito(UserId participanteId,
                                                                      Collection<HabitoId> habitos) {
        if (habitos.isEmpty()) {
            return Map.of();
        }
        Map<HabitoId, Integer> resultado = new HashMap<>();
        repository.diaProgramaMasAltoPorHabito(participanteId.value(),
                        habitos.stream().map(HabitoId::value).distinct().toList())
                .forEach(fila -> resultado.put(HabitoId.of((UUID) fila[0]), ((Number) fila[1]).intValue()));
        return resultado;
    }

    @Override
    public Map<UserId, Integer> diaProgramaMasAltoGeneradoDeVarios(Collection<UserId> participantes, HabitoId habito) {
        if (participantes.isEmpty()) {
            return Map.of();
        }
        Map<UserId, Integer> resultado = new HashMap<>();
        repository.diaProgramaMasAltoDeVariosParaUnHabito(participantes.stream().map(UserId::value).distinct().toList(), habito.value())
                .forEach(fila -> resultado.put(UserId.of((UUID) fila[0]), ((Number) fila[1]).intValue()));
        return resultado;
    }

    @Override
    public List<RegistroHabito> pendientesDeParticipanteAnterioresA(UserId participanteId, LocalDate fecha) {
        return repository.findByParticipanteIdAndEstadoAndFechaEjecucionLessThan(participanteId.value(),
                EstadoRegistroJpa.PENDIENTE, fecha).stream().map(mapper::toDomain).toList();
    }

    @Override
    public RegistroHabito save(RegistroHabito registro) {
        return mapper.toDomain(repository.saveAndFlush(mapper.toEntity(registro)));
    }

    @Override
    public boolean insertarSiNoExiste(RegistroHabito registro) {
        return repository.insertarSiNoExiste(mapper.toEntity(registro)) == 1;
    }

    /**
     * Ver {@link #INSERTAR_LOS_QUE_FALTEN}. Antes de escribir vacía lo pendiente de JPA en la transacción, como hacía la consulta nativa de
     * Spring Data que reemplaza: un hábito recién creado con JPA en el mismo pedido ya está en la base cuando llega su track (la FK).
     */
    @Override
    public Set<RegistroHabitoId> insertarLosQueFalten(List<RegistroHabito> registros) {
        Set<RegistroHabitoId> guardados = new LinkedHashSet<>();
        if (registros.isEmpty()) {
            return guardados;
        }
        if (entityManager.isJoinedToTransaction()) {
            entityManager.flush();
        }
        List<RegistroHabitoJpaEntity> filas = registros.stream().map(mapper::toEntity).toList();
        jdbcTemplate.query(conexion -> {
            PreparedStatement sentencia = conexion.prepareStatement(INSERTAR_LOS_QUE_FALTEN);
            int i = 1;
            sentencia.setArray(i++, columna(conexion, filas, RegistroHabitoJpaEntity::getId));
            sentencia.setArray(i++, columna(conexion, filas, RegistroHabitoJpaEntity::getParticipanteId));
            sentencia.setArray(i++, columna(conexion, filas, RegistroHabitoJpaEntity::getHabitoId));
            sentencia.setArray(i++, columna(conexion, filas, RegistroHabitoJpaEntity::getFechaEjecucion));
            sentencia.setArray(i++, columna(conexion, filas, RegistroHabitoJpaEntity::getDiaPrograma));
            sentencia.setArray(i++, columna(conexion, filas, f -> f.getTipoDia().name()));
            sentencia.setArray(i++, columna(conexion, filas, RegistroHabitoJpaEntity::isEsOpcional));
            sentencia.setArray(i++, columna(conexion, filas, f -> f.getEstado().name()));
            sentencia.setArray(i++, columna(conexion, filas, RegistroHabitoJpaEntity::getPuntosOtorgados));
            sentencia.setArray(i++, columna(conexion, filas, RegistroHabitoJpaEntity::getRespuestaTexto));
            sentencia.setArray(i++, columna(conexion, filas, RegistroHabitoJpaEntity::getCalificacionProductividad));
            sentencia.setArray(i++, columna(conexion, filas, RegistroHabitoJpaEntity::getEntradaDiarioId));
            sentencia.setArray(i++, columna(conexion, filas, RegistroHabitoJpaEntity::getCompletadoEn));
            sentencia.setArray(i++, columna(conexion, filas, RegistroHabitoJpaEntity::getCreadoEn));
            sentencia.setArray(i, columna(conexion, filas, RegistroHabitoJpaEntity::getActualizadoEn));
            return sentencia;
        }, fila -> {
            guardados.add(RegistroHabitoId.of(fila.getObject("id", UUID.class)));
        });
        return guardados;
    }

    /**
     * Una columna del lote como {@code text[]}: {@link Instant#toString()} lleva la zona (UTC), así que Postgres no la reinterpreta con la de la
     * sesión; el resto ({@code UUID}, fecha ISO, números, booleanos) se lee igual en texto que como parámetro tipado. {@code null} sigue siendo NULL.
     */
    private static java.sql.Array columna(Connection conexion, List<RegistroHabitoJpaEntity> filas,
                                          Function<RegistroHabitoJpaEntity, Object> valor) throws SQLException {
        return conexion.createArrayOf("text", filas.stream().map(valor)
                .map(v -> v == null ? null : Objects.toString(v)).toArray(String[]::new));
    }

    @Override
    public long totalHabitosCompletados(UserId participanteId) {
        return repository.countByParticipanteIdAndEstado(participanteId.value(), EstadoRegistroJpa.COMPLETADO);
    }

    @Override
    public Optional<Instant> primerHabitoCompletadoEn(UserId participanteId) {
        return Optional.ofNullable(
                repository.minCompletadoEnPorParticipanteYEstado(participanteId.value(), EstadoRegistroJpa.COMPLETADO));
    }

    @Override
    @Transactional
    public int retirarPendientes(UserId participanteId, HabitoId habitoId, LocalDate desde, LocalDate hasta) {
        return repository.borrarPendientesEnRango(participanteId.value(), habitoId.value(), desde, hasta);
    }
}
