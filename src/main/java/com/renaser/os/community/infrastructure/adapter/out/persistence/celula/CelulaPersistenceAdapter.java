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
