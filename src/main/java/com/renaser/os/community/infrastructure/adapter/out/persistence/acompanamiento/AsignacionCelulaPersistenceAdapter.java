package com.renaser.os.community.infrastructure.adapter.out.persistence.acompanamiento;

import com.renaser.os.community.application.ports.out.acompanamiento.LoadAsignacionesPort;
import com.renaser.os.community.application.ports.out.acompanamiento.SaveAsignacionPort;
import com.renaser.os.community.domain.model.acompanamiento.AsignacionCelula;
import com.renaser.os.community.domain.model.celula.CelulaId;
import com.renaser.os.shared.domain.UserId;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;

@Component
class AsignacionCelulaPersistenceAdapter implements LoadAsignacionesPort, SaveAsignacionPort {

    private final SpringDataAsignacionCelulaRepository repository;
    private final AsignacionCelulaPersistenceMapper mapper;

    AsignacionCelulaPersistenceAdapter(SpringDataAsignacionCelulaRepository repository,
                                        AsignacionCelulaPersistenceMapper mapper) {
        this.repository = repository;
        this.mapper = mapper;
    }

    @Override
    public List<AsignacionCelula> porUsuario(UserId usuarioId) {
        return repository.findByUsuarioIdOrderByInicioDesc(usuarioId.value()).stream().map(mapper::toDomain).toList();
    }

    @Override
    public List<AsignacionCelula> porCelula(CelulaId celulaId) {
        return repository.findByCelulaIdOrderByInicioDesc(celulaId.value()).stream().map(mapper::toDomain).toList();
    }

    @Override
    public java.util.Map<CelulaId, List<AsignacionCelula>> porCelulas(java.util.Collection<CelulaId> celulaIds) {
        java.util.Map<CelulaId, List<AsignacionCelula>> resultado = new java.util.LinkedHashMap<>();
        celulaIds.forEach(id -> resultado.put(id, new java.util.ArrayList<>()));
        if (celulaIds.isEmpty()) {
            return resultado;
        }
        repository.findByCelulaIdInOrderByInicioDesc(celulaIds.stream().map(CelulaId::value).toList())
                .forEach(fila -> resultado.get(CelulaId.of(fila.getCelulaId())).add(mapper.toDomain(fila)));
        return resultado;
    }

    @Override
    public java.util.Map<UserId, List<AsignacionCelula>> porUsuarios(java.util.Collection<UserId> usuarioIds) {
        java.util.Map<UserId, List<AsignacionCelula>> resultado = new java.util.LinkedHashMap<>();
        usuarioIds.forEach(id -> resultado.put(id, new java.util.ArrayList<>()));
        if (usuarioIds.isEmpty()) {
            return resultado;
        }
        repository.findByUsuarioIdInOrderByInicioDesc(usuarioIds.stream().map(UserId::value).distinct().toList())
                .forEach(fila -> resultado.get(UserId.of(fila.getUsuarioId())).add(mapper.toDomain(fila)));
        return resultado;
    }

    @Override
    public Optional<AsignacionCelula> porClaveOperacion(String claveOperacion) {
        return repository.findFirstByClaveOperacion(claveOperacion).map(mapper::toDomain);
    }

    @Override
    public AsignacionCelula save(AsignacionCelula asignacion) {
        // saveAndFlush: las restricciones EXCLUDE de V45 tienen que fallar aca dentro de la
        // transaccion del caso de uso, no al cerrar la sesion de Hibernate mas tarde.
        return mapper.toDomain(repository.saveAndFlush(mapper.toEntity(asignacion)));
    }
}
