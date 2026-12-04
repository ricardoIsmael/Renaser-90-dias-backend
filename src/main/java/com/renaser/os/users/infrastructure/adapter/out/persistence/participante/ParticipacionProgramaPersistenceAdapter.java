package com.renaser.os.users.infrastructure.adapter.out.persistence.participante;

import com.renaser.os.shared.infrastructure.pedido.LecturasDelPedido;
import com.renaser.os.shared.domain.UserId;
import com.renaser.os.users.application.ports.out.participante.CargarParticipacionesPort;
import com.renaser.os.users.application.ports.out.participante.DeleteParticipacionProgramaPort;
import com.renaser.os.users.application.ports.out.participante.GuardarAvanceDelRelojPort;
import com.renaser.os.users.application.ports.out.participante.ListarParticipantesConProgramaActivoPort;
import com.renaser.os.users.application.ports.out.participante.LoadParticipacionProgramaPort;
import com.renaser.os.users.application.ports.out.participante.SaveParticipacionProgramaPort;
import com.renaser.os.users.domain.model.participante.ParticipacionPrograma;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Component
class ParticipacionProgramaPersistenceAdapter implements LoadParticipacionProgramaPort, SaveParticipacionProgramaPort,
        DeleteParticipacionProgramaPort, ListarParticipantesConProgramaActivoPort, CargarParticipacionesPort,
        GuardarAvanceDelRelojPort {

    private final SpringDataParticipacionProgramaRepository repository;
    private final ParticipacionProgramaPersistenceMapper mapper;

    ParticipacionProgramaPersistenceAdapter(SpringDataParticipacionProgramaRepository repository,
                                             ParticipacionProgramaPersistenceMapper mapper) {
        this.repository = repository;
        this.mapper = mapper;
    }

    @Override
    public Optional<ParticipacionPrograma> byParticipanteId(UserId participanteId) {
        return repository.findById(participanteId.value()).map(mapper::toDomain);
    }

    @Override
    public List<ParticipacionPrograma> deVarios(Collection<UserId> participantes) {
        if (participantes.isEmpty()) {
            return List.of();
        }
        return repository.findAllById(participantes.stream().map(UserId::value).distinct().toList()).stream()
                .map(mapper::toDomain)
                .toList();
    }

    @Override
    public ParticipacionPrograma save(ParticipacionPrograma participacion) {
        LecturasDelPedido.olvidarTodo();
        var saved = repository.save(mapper.toEntity(participacion));
        return mapper.toDomain(saved);
    }

    @Override
    public boolean guardarSiNoSeAjusto(ParticipacionPrograma participacion) {
        LecturasDelPedido.olvidarTodo();
        return repository.guardarAvanceDelRelojSiNoSeAjusto(mapper.toEntity(participacion)) == 1;
    }

    @Override
    public boolean deleteByParticipanteId(UserId participanteId) {
        LecturasDelPedido.olvidarTodo();
        if (!repository.existsById(participanteId.value())) {
            return false;
        }
        repository.deleteById(participanteId.value());
        return true;
    }

    @Override
    public List<ParticipacionPrograma> pagina(int offset, int limit) {
        int numeroDePagina = offset / limit;
        var pagina = repository.findByProgramaActivadoEnIsNotNull(
                PageRequest.of(numeroDePagina, limit, Sort.by("usuarioId")));
        return pagina.map(mapper::toDomain).getContent();
    }
}
