package com.renaser.os.users.infrastructure.adapter.out.persistence.user;

import com.renaser.os.shared.infrastructure.pedido.LecturasDelPedido;
import org.springframework.data.domain.Limit;
import java.util.Set;
import java.util.stream.Collectors;

import com.renaser.os.shared.domain.UserId;
import com.renaser.os.users.api.UserRole;
import com.renaser.os.users.api.UserStatus;
import com.renaser.os.users.application.ports.out.user.DeleteUserPort;
import com.renaser.os.users.application.ports.out.user.LoadUserPort;
import com.renaser.os.users.application.ports.out.user.SaveUserPort;
import com.renaser.os.users.domain.model.user.Email;
import com.renaser.os.users.domain.model.user.User;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Component
class UserPersistenceAdapter implements LoadUserPort, SaveUserPort, DeleteUserPort {
    /**
     * Tope duro de filas por pagina (2026-09-18).
     *
     * <p>`page` y `size` viajaban crudos desde la query hasta `PageRequest.of`. Un solo
     * `?size=1000000` devolvia el padron entero —nombre, correo, rol, estado— en una sola
     * respuesta: eso no es una consulta paginada, es una exportacion de datos personales. El chat y
     * el muro ya acotaban lo suyo (`MiembroService.LIMITE_MAXIMO`); estas dos lecturas, que son las
     * que mas PII devuelven, no.
     *
     * <p>Se acota en el ADAPTADOR y no en el controller a proposito: es el ultimo punto por el que
     * pasan todos los llamadores de esta consulta, asi que ningun camino nuevo puede saltearselo.
     */
    private static final int TAMANO_PAGINA_MAXIMO = 200;
    private static final int TAMANO_PAGINA_POR_DEFECTO = 20;


    private final SpringDataUserRepository repository;
    private final UserPersistenceMapper mapper;

    UserPersistenceAdapter(SpringDataUserRepository repository, UserPersistenceMapper mapper) {
        this.repository = repository;
        this.mapper = mapper;
    }

    /** Espacio de {@link LecturasDelPedido}: la fila de la cuenta por id. */
    static final String LECTURA_POR_ID = "usuarios.porId";

    /**
     * E-703: una vez por pedido. Se recuerda la ENTIDAD leída (separada de la sesión, nadie más la toca) y se mapea en cada
     * llamada: cada llamador recibe su propio {@link User}, que es mutable.
     */
    @Override
    public Optional<User> byId(UserId id) {
        return LecturasDelPedido.recordar(LECTURA_POR_ID, id, () -> repository.findById(id.value()))
                .map(mapper::toDomain);
    }

    @Override
    public Optional<User> byEmail(Email email) {
        return repository.findByEmail(email.value()).map(mapper::toDomain);
    }

    /** `findAllById` de Spring Data: un solo `WHERE id IN (...)`, no una consulta por id. */
    @Override
    public List<User> byIds(Collection<UserId> ids) {
        List<UUID> valores = ids.stream().map(UserId::value).toList();
        List<UserJpaEntity> entidades = repository.findAllById(valores);
        entidades.forEach(e -> LecturasDelPedido.anotar(LECTURA_POR_ID, UserId.of(e.getId()), Optional.of(e)));
        return entidades.stream().map(mapper::toDomain).toList();
    }

    /**
     * Panel admin de staff (gap #6). `statusFilter == null` = cualquier estado. Sin las cuentas de prueba de «ver como»
     * (D-273), igual que {@link #countByRoles}.
     */
    @Override
    public List<User> byRoles(Collection<UserRole> roles, UserStatus statusFilter, int page, int size) {
        List<RolUsuarioJpa> rolesJpa = roles.stream().map(mapper::toJpaRolePublic).toList();
        var pageable = PageRequest.of(page, tamanoAcotado(size), Sort.by("nombreCompleto"));
        var entidades = statusFilter == null
                ? repository.findByRolInAndEsCuentaDePruebaFalse(rolesJpa, pageable)
                : repository.findByRolInAndEstadoAndEsCuentaDePruebaFalse(rolesJpa,
                        mapper.toJpaStatusPublic(statusFilter), pageable);
        return entidades.stream().map(mapper::toDomain).toList();
    }

    @Override
    public Set<UserId> cuentasDePruebaEntre(Collection<UserId> ids) {
        if (ids.isEmpty()) {
            return Set.of();
        }
        return repository.cuentasDePruebaEntre(ids.stream().map(UserId::value).toList()).stream().map(UserId::of)
                .collect(Collectors.toUnmodifiableSet());
    }

    @Override
    public Set<UserId> cuentasDePrueba() {
        return repository.cuentasDePrueba().stream().map(UserId::of).collect(Collectors.toUnmodifiableSet());
    }

    @Override
    public long countByRoles(Collection<UserRole> roles, UserStatus statusFilter) {
        List<RolUsuarioJpa> rolesJpa = roles.stream().map(mapper::toJpaRolePublic).toList();
        return statusFilter == null
                ? repository.countByRolInAndEsCuentaDePruebaFalse(rolesJpa)
                : repository.countByRolInAndEstadoAndEsCuentaDePruebaFalse(rolesJpa,
                        mapper.toJpaStatusPublic(statusFilter));
    }

    /**
     * {@code saveAndFlush}, no {@code save} (2026-08-27): {@code AccountRequestService.submit}
     * crea el usuario y, en la MISMA transaccion, escribe su credencial con una query nativa
     * ({@code CredencialPersistenceAdapter.actualizarHash}). Una query nativa bypasea el
     * contexto de persistencia — Hibernate no sabe que tabla toca un SQL crudo, asi que no
     * garantiza vaciar antes el INSERT pendiente. Sin el flush explicito, esa fila podria
     * no existir todavia en la base cuando corre el UPDATE, y {@code actualizarHash}
     * fallaria con 0 filas afectadas pese a que el usuario "ya se guardo". El costo es un
     * viaje a la base que de todas formas iba a pasar al hacer commit — no un round-trip
     * nuevo.
     */
    @Override
    public User save(User user) {
        LecturasDelPedido.olvidarTodo();
        var saved = repository.saveAndFlush(mapper.toEntity(user));
        return mapper.toDomain(saved);
    }

    /**
     * Un {@code persist} y no un {@code merge} ({@link UserJpaEntity#isNew()}, E-365): si ya hay una
     * fila con ese id, Postgres rechaza el INSERT y Spring Data lo traduce a
     * {@code DataIntegrityViolationException} (409), en vez de reemplazar la cuenta que ya existia.
     * {@code saveAndFlush} por el mismo motivo que {@link #save}: el INSERT sale ahora, no al commit.
     */
    @Override
    public User registrarNueva(User user) {
        LecturasDelPedido.olvidarTodo();
        UserJpaEntity entidad = mapper.toEntity(user);
        entidad.setNueva(true);
        return mapper.toDomain(repository.saveAndFlush(entidad));
    }

    @Override
    public List<UserId> cerradasVencidas(Instant corte, UserId despuesDe, int limite) {
        UUID desde = despuesDe == null ? new UUID(0L, 0L) : despuesDe.value();
        return repository.cerradasVencidas(corte, desde, Limit.of(limite)).stream().map(UserId::of).toList();
    }

    @Override
    public Set<UserId> cerradasEntre(Collection<UserId> ids) {
        if (ids == null || ids.isEmpty()) {
            return Set.of();
        }
        List<UUID> valores = ids.stream().map(UserId::value).distinct().toList();
        return repository.cerradasEntre(valores).stream().map(UserId::of).collect(Collectors.toUnmodifiableSet());
    }

    /** Hard delete real: las ~30 FK contra `usuarios` en el baseline son ON DELETE CASCADE
     * (o SET NULL en las de auditoria) - este DELETE solo se encarga de la fila raiz.
     * {@code existsById} primero porque el `deleteById` de Spring Data (`SimpleJpaRepository`)
     * lanza {@code EmptyResultDataAccessException} si el id ya no existe — idempotencia
     * real (contrato del puerto), no la que da por default Spring Data. */
    @Override
    public void deleteById(UserId id) {
        LecturasDelPedido.olvidarTodo();
        if (repository.existsById(id.value())) {
            repository.deleteById(id.value());
        }
    }

    private static int tamanoAcotado(int size) {
        return size <= 0 ? TAMANO_PAGINA_POR_DEFECTO : Math.min(size, TAMANO_PAGINA_MAXIMO);
    }
}
