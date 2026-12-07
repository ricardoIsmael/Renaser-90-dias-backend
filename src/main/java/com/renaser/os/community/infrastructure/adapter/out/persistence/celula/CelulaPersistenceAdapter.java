package com.renaser.os.community.infrastructure.adapter.out.persistence.celula;

import com.renaser.os.shared.infrastructure.pedido.LecturasDelPedido;
import com.renaser.os.community.application.ports.out.celula.EliminarCelulaPort;
import com.renaser.os.community.application.ports.out.celula.LoadCelulaPort;
import com.renaser.os.community.application.ports.out.celula.SaveCelulaPort;
import com.renaser.os.community.domain.model.celula.Celula;
import com.renaser.os.community.domain.model.celula.CelulaId;
import com.renaser.os.community.domain.model.celula.GrupoDePrueba;
import com.renaser.os.community.domain.model.cohorte.CohorteId;
import com.renaser.os.shared.domain.UserId;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;

@Component
class CelulaPersistenceAdapter implements LoadCelulaPort, SaveCelulaPort, EliminarCelulaPort {

    private final SpringDataCelulaRepository repository;
    private final CelulaPersistenceMapper mapper;

    CelulaPersistenceAdapter(SpringDataCelulaRepository repository, CelulaPersistenceMapper mapper) {
        this.repository = repository;
        this.mapper = mapper;
    }

    @Override
    public Optional<Celula> porId(CelulaId id) {
        return repository.findById(id.value()).map(mapper::toDomain);
    }

    /**
     * Foco 3a: una consulta para todos los ids; el mapa sigue el orden de los ids pedidos, como el cuerpo por defecto. Con un solo id
     * va por {@link #porId}: dentro de una transacción, {@code findById} reusa el grupo ya leído sin volver a la base, y
     * {@code findAllById} siempre consulta (la evaluación propia del mentor subía de 8 a 9 sentencias).
     */
    @Override
    public java.util.Map<CelulaId, Celula> porIds(java.util.Collection<CelulaId> ids) {
        java.util.Map<CelulaId, Celula> resultado = new java.util.LinkedHashMap<>();
        if (ids.isEmpty()) {
            return resultado;
        }
        if (new java.util.HashSet<>(ids).size() == 1) {
            CelulaId unico = ids.iterator().next();
            porId(unico).ifPresent(celula -> resultado.put(unico, celula));
            return resultado;
        }
        java.util.Map<java.util.UUID, Celula> leidas = new java.util.HashMap<>();
        repository.findAllById(ids.stream().map(CelulaId::value).distinct().toList())
                .forEach(fila -> leidas.put(fila.getId(), mapper.toDomain(fila)));
        for (CelulaId id : ids) {
            Celula celula = leidas.get(id.value());
            if (celula != null) {
                resultado.put(id, celula);
            }
        }
        return resultado;
    }

    @Override
    public List<Celula> porCohorte(CohorteId cohorteId) {
        return repository.findByCohorteIdOrderByNombreAsc(cohorteId.value()).stream().map(mapper::toDomain).toList();
    }

    /**
     * <b>Sin el «Grupo de prueba (ver como)»</b> (D-273): de esta lista salen el panel de grupos de Administración, los
     * semáforos y rankings por grupo, la vista del administrador sobre los chats de grupo, los avisos de grupos sin
     * mentor, la rotación y el traslado. El grupo de prueba se lee solo por su id ({@link #porId}) o por su mentor.
     */
    @Override
    public List<Celula> todas() {
        return repository.findByCohorteIdNotOrderByNombreAsc(GrupoDePrueba.COHORTE.value()).stream()
                .map(mapper::toDomain).toList();
    }

    @Override
    public List<Celula> porMentor(UserId mentorId) {
        return repository.findByMentorIdOrderByNombreAsc(mentorId.value()).stream().map(mapper::toDomain).toList();
    }

    @Override
    public Celula save(Celula celula) {
        var guardada = repository.saveAndFlush(mapper.toEntity(celula));
        return mapper.toDomain(guardada);
    }

    @Override
    public void eliminar(CelulaId id) {
        // E-703: borrar el grupo deja en NULL el celula_id de sus integrantes (ON DELETE SET NULL): lo leído en este
        // pedido sobre su participación ya no vale.
        LecturasDelPedido.olvidarTodo();
        repository.deleteById(id.value());
    }
}
