package com.renaser.os.users.infrastructure.adapter.in.rest.admin;

import com.renaser.os.shared.domain.Formacion;
import com.renaser.os.shared.web.security.Funcionalidad;
import com.renaser.os.users.api.UserRole;
import com.renaser.os.shared.domain.Permission;
import com.renaser.os.shared.domain.UserId;
import com.renaser.os.shared.web.security.ActorAutenticado;
import com.renaser.os.shared.web.security.RequiresPermission;
import com.renaser.os.users.application.ports.in.accountrequest.ConsultarAceptacionDeLaPersonaUseCase;
import com.renaser.os.users.application.ports.in.participante.GetTraineeDetailUseCase;
import com.renaser.os.users.application.ports.in.participante.GetTraineeDetailUseCase.GetTraineeDetailCommand;
import com.renaser.os.users.application.ports.in.participante.ListTraineesUseCase;
import com.renaser.os.users.application.ports.in.participante.ListTraineesUseCase.ListTraineesCommand;
import com.renaser.os.users.application.ports.in.participante.SetTraineeProgramDayUseCase;
import com.renaser.os.users.application.ports.in.participante.SetTraineeProgramDayUseCase.SetProgramDayCommand;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * Panel admin de personas (gap #7 de docs/historial/PLAN_INTEGRACION_FRONTEND.md): listar,
 * detalle, editar dia de programa. Solo ADMIN/ALCHEMIST — gate DENTRO del servicio
 * (CLAUDE.MD §5.4.6). Actor: resuelto desde la sesion, con respaldo temporal por el header
 * {@code X-Actor-Id} — ver nota de AccountRequestController.
 *
 * <p><b>La ruta sigue siendo {@code /admin/trainees} aunque ya devuelva todos los roles</b>
 * (D-138, 2026-09-16). El nombre quedo corto, pero renombrar una ruta publicada rompe al cliente
 * que la usa hoy, y el campo {@code role} de cada fila dice de quien se trata sin necesidad de
 * adivinarlo por la URL.
 */
@RestController
@RequestMapping("/api/v1/admin/trainees")
@Funcionalidad("admin.personas")
public class TraineeAdminController {

    private final ListTraineesUseCase listTraineesUseCase;
    private final GetTraineeDetailUseCase getTraineeDetailUseCase;
    private final SetTraineeProgramDayUseCase setTraineeProgramDayUseCase;
    private final ConsultarAceptacionDeLaPersonaUseCase aceptacionDeLaPersona;

    public TraineeAdminController(ListTraineesUseCase listTraineesUseCase,
                                   GetTraineeDetailUseCase getTraineeDetailUseCase,
                                   SetTraineeProgramDayUseCase setTraineeProgramDayUseCase,
                                   ConsultarAceptacionDeLaPersonaUseCase aceptacionDeLaPersona) {
        this.listTraineesUseCase = listTraineesUseCase;
        this.getTraineeDetailUseCase = getTraineeDetailUseCase;
        this.setTraineeProgramDayUseCase = setTraineeProgramDayUseCase;
        this.aceptacionDeLaPersona = aceptacionDeLaPersona;
    }

    @RequiresPermission(Permission.MANAGE_TRAINEES)
    @GetMapping
    public TraineePageResponse listar(@ActorAutenticado UserId actor,
                                       @RequestParam(defaultValue = "0") int page,
                                       @RequestParam(defaultValue = "20") int size,
                                       @RequestParam(required = false) String q,
                                       @RequestParam(defaultValue = "false") boolean withoutGroup,
                                       @RequestParam(required = false) UserRole role,
                                       @RequestParam(required = false) String formation,
                                       @RequestParam(defaultValue = "false") boolean activeOnly) {
        // q y withoutGroup se resuelven en la BASE, no sobre la pagina: buscar sobre los veinte
        // ya descargados esconde al que esta mas atras (SDD 003, ARF-02 / V28).
        // withoutGroup=true sigue devolviendo SOLO aprendices sin celula (D-138): es la cola de
        // "a quien hay que ubicar", y el staff no se ubica en ningun grupo.
        // role (E-605): opcional; «Equipo y roles» pide role=TRAINEE para su sección de aprendices. Sin él, todos.
        // formation (spec 022): el filtro «Formación» de Administración; vacío = «Todas».
        // activeOnly: solo las cuentas ACTIVAS, sin las solicitudes que esperan aprobación (E2E de las formaciones, J2-1: «Asignar a varias personas»).
        Formacion formacion = formation == null || formation.isBlank() ? null : Formacion.desde(formation);
        var pagina = listTraineesUseCase.listar(new ListTraineesCommand(actor, page, size, q, withoutGroup, role, formacion, activeOnly));
        return TraineePageResponse.from(pagina);
    }

    @RequiresPermission(Permission.MANAGE_TRAINEES)
    @GetMapping("/{id}")
    public TraineeDetailResponse detalle(@PathVariable UUID id, @ActorAutenticado UserId actor) {
        var detalle = getTraineeDetailUseCase.obtener(new GetTraineeDetailCommand(actor, UserId.of(id)));
        return TraineeDetailResponse.from(detalle, aceptacionDeLaPersona.de(actor, UserId.of(id)));
    }

    @RequiresPermission(Permission.MANAGE_TRAINEES)
    @PutMapping("/{id}/program-day")
    public ResponseEntity<Void> setProgramDay(@PathVariable UUID id, @ActorAutenticado UserId actor,
                                               @RequestBody @Valid SetProgramDayRequest request) {
        setTraineeProgramDayUseCase.fijarDia(new SetProgramDayCommand(actor, UserId.of(id),
                request.programDay(), request.motivo()));
        return ResponseEntity.noContent().build();
    }
}
