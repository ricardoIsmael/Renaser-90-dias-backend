package com.renaser.os.users.infrastructure.adapter.in.rest.participante;

import com.renaser.os.shared.domain.Permission;
import com.renaser.os.shared.domain.UserId;
import com.renaser.os.shared.web.security.ActorAutenticado;
import com.renaser.os.shared.web.security.Funcionalidad;
import com.renaser.os.shared.web.security.RequiresPermission;
import com.renaser.os.users.application.ports.in.participante.ActivateProgramUseCase;
import com.renaser.os.users.application.ports.in.participante.ActivateProgramUseCase.ActivateProgramCommand;
import com.renaser.os.users.application.ports.in.participante.ActivateSelfTrackingUseCase;
import com.renaser.os.users.application.ports.in.participante.ActivateSelfTrackingUseCase.ActivateSelfTrackingCommand;
import com.renaser.os.users.application.ports.in.participante.AssignMentorToTraineeUseCase;
import com.renaser.os.users.application.ports.in.participante.AssignMentorToTraineeUseCase.AssignMentorCommand;
import com.renaser.os.users.application.ports.in.participante.ConsultarActivacionProgramaUseCase;
import com.renaser.os.users.application.ports.in.participante.ConsultarActivacionProgramaUseCase.ConsultarActivacionProgramaQuery;
import com.renaser.os.users.application.ports.in.participante.ConsultarSelfTrackingUseCase;
import com.renaser.os.users.application.ports.in.participante.ConsultarSelfTrackingUseCase.ConsultarSelfTrackingQuery;
import com.renaser.os.users.application.ports.in.participante.DeactivateSelfTrackingUseCase;
import com.renaser.os.users.application.ports.in.participante.DeactivateSelfTrackingUseCase.DeactivateSelfTrackingCommand;
import com.renaser.os.users.application.ports.in.participante.UpdateTraineeProfileUseCase;
import com.renaser.os.users.application.ports.in.participante.UpdateTraineeProfileUseCase.UpdateTraineeProfileCommand;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * Ruta {@code /api/v1/mentor/activate-tracking} preservada TAL CUAL la consume la app
 * movil hoy (RenaserPlayStoreCopy/src/features/mentor/services/mentorService.ts) y tal
 * como la sirve el backend viejo (src/app/api/v1/mentor/activate-tracking/route.ts) —
 * vive en el paquete `participante` de `users` (el 4to agregado de este modulo, dueño
 * real de `participantes_programa`) aunque el path siga hablando de "mentor": el
 * contrato HTTP con el cliente no cambia solo porque el backend se reorganizo.
 *
 * <p>Autorizacion (self-only, roles MENTOR/MENTOR_LEAD/ADMIN/ALCHEMIST) es guard clause
 * DENTRO de {@code ParticipacionProgramaService} — el controller no decide nada de
 * negocio (CLAUDE.MD §5.4.6).
 *
 * <p>Actor: resuelto desde la sesion, con respaldo temporal por el header {@code X-Actor-Id}
 * — ver nota de AccountRequestController.
 */
@RestController
@Funcionalidad("dia_uno")
public class ParticipacionProgramaController {

    private final ActivateSelfTrackingUseCase activateUseCase;
    private final DeactivateSelfTrackingUseCase deactivateUseCase;
    private final ConsultarSelfTrackingUseCase consultarUseCase;
    private final AssignMentorToTraineeUseCase assignMentorUseCase;
    private final UpdateTraineeProfileUseCase updateTraineeProfileUseCase;
    private final ActivateProgramUseCase activateProgramUseCase;
    private final ConsultarActivacionProgramaUseCase consultarActivacionProgramaUseCase;

    public ParticipacionProgramaController(ActivateSelfTrackingUseCase activateUseCase,
                                            DeactivateSelfTrackingUseCase deactivateUseCase,
                                            ConsultarSelfTrackingUseCase consultarUseCase,
                                            AssignMentorToTraineeUseCase assignMentorUseCase,
                                            UpdateTraineeProfileUseCase updateTraineeProfileUseCase,
                                            ActivateProgramUseCase activateProgramUseCase,
                                            ConsultarActivacionProgramaUseCase consultarActivacionProgramaUseCase) {
        this.activateUseCase = activateUseCase;
        this.deactivateUseCase = deactivateUseCase;
        this.consultarUseCase = consultarUseCase;
        this.assignMentorUseCase = assignMentorUseCase;
        this.updateTraineeProfileUseCase = updateTraineeProfileUseCase;
        this.activateProgramUseCase = activateProgramUseCase;
        this.consultarActivacionProgramaUseCase = consultarActivacionProgramaUseCase;
    }

    @RequiresPermission(value = Permission.USE_APP, scope = "a proposito sin guard de rol staff, para que la app pueda consultar el estado antes de ofrecer la activacion")
    @GetMapping("/api/v1/mentor/activate-tracking")
    public SelfTrackingStatusResponse status(@ActorAutenticado UserId actor) {
        boolean active = consultarUseCase.estaActivo(new ConsultarSelfTrackingQuery(actor));
        return new SelfTrackingStatusResponse(active);
    }

    @RequiresPermission(Permission.TRACK_PROGRAM_AS_STAFF)
    @PostMapping("/api/v1/mentor/activate-tracking")
    public ActivateSelfTrackingResponse activate(@ActorAutenticado UserId actor) {
        var participacion = activateUseCase.activate(new ActivateSelfTrackingCommand(actor));
        return ActivateSelfTrackingResponse.from(participacion);
    }

    @RequiresPermission(Permission.TRACK_PROGRAM_AS_STAFF)
    @DeleteMapping("/api/v1/mentor/activate-tracking")
    public DeactivateSelfTrackingResponse deactivate(@ActorAutenticado UserId actor) {
        boolean deactivated = deactivateUseCase.deactivate(new DeactivateSelfTrackingCommand(actor));
        return new DeactivateSelfTrackingResponse(deactivated);
    }

    /** Administrativo (ADMIN/ALCHEMIST) — "nadie activa/desactiva el programa de otro
     * salvo administrativo" (CLAUDE.MD) se extiende a la reasignacion de mentor. */
    @RequiresPermission(Permission.ASSIGN_MENTOR)
    @Funcionalidad("admin.grupos")
    @PutMapping("/api/v1/participants/{traineeId}/mentor")
    public ResponseEntity<Void> assignMentor(@PathVariable UUID traineeId,
                                              @ActorAutenticado UserId actor,
                                              @RequestBody @Valid AssignMentorRequest request) {
        assignMentorUseCase.assignMentor(new AssignMentorCommand(actor, UserId.of(traineeId),
                UserId.of(request.mentorId())));
        return ResponseEntity.noContent().build();
    }

    /**
     * Hueco #1 (docs/historial/PLAN_INTEGRACION_FRONTEND.md): {@code services/profile.ts#updateTraineeProfile}
     * del frontend real ya le pega a esta ruta exacta. Vive aca, no en {@code UserController},
     * porque el campo pertenece al 4to agregado de `users` (`participantes_programa`), no a
     * `usuarios` — mismo criterio que el resto de este controller.
     */
    @RequiresPermission(value = Permission.USE_APP, scope = "self por construccion: el endpoint no recibe traineeId")
    @Funcionalidad("perfil")
    @PatchMapping("/api/v1/users/me/trainee-profile")
    public TraineeProfileResponse updateTraineeProfile(@ActorAutenticado UserId actor,
                                                         @RequestBody UpdateTraineeProfileRequest request) {
        var participacion = updateTraineeProfileUseCase.updateMyTraineeProfile(
                new UpdateTraineeProfileCommand(actor, request.personalChallengeName()));
        return TraineeProfileResponse.from(participacion);
    }

    /**
     * D-66: le dice a la app si tiene que mostrar el paso de activar el programa y, si todavia no lo activo, la fecha en
     * que empieza — sin esto la app tendria que adivinar la aritmetica de {@link #activateProgram} a ciegas (ver javadoc de
     * {@link ConsultarActivacionProgramaUseCase}). <b>Spec 036 (D-309):</b> es UNA fecha, mañana en la zona de la persona;
     * ya no hay nada que elegir. Ruta bajo {@code /onboarding} porque asi la espera el cliente movil real
     * (docs/historial/GAPS_FRONTEND_BACKEND.md §7), aunque el agregado viva en `users` — mismo criterio que
     * {@code /api/v1/mentor/activate-tracking} arriba.
     */
    @RequiresPermission(value = Permission.USE_APP, scope = "self por construccion: el endpoint no recibe traineeId")
    @GetMapping("/api/v1/onboarding/activate-program")
    public EstadoActivacionProgramaResponse estadoActivacion(@ActorAutenticado UserId actor) {
        var estado = consultarActivacionProgramaUseCase.consultarEstado(new ConsultarActivacionProgramaQuery(actor));
        return EstadoActivacionProgramaResponse.from(estado);
    }

    /**
     * Activa el programa: el Dia 1 es SIEMPRE MAÑANA en la zona del participante (spec 036, D-309, cambio de gerencia del
     * 2026-11-02: la persona ya no elige). El cuerpo es opcional; si trae {@code startDate} tiene que ser mañana — la fecha
     * que la app mostro— y si no lo es responde 400 con el mensaje del dominio (la app vuelve a leer la fecha y la muestra
     * de nuevo; un APK anterior hace lo mismo con su ventana, E-594). Responde 409 si el programa ya estaba activado con otra
     * fecha (self-validating en el dominio, {@code ParticipacionPrograma.activarPrograma}) y 200 sin cambios si ya estaba
     * activado con esa misma fecha o sin fecha.
     *
     * <p><b>D-260: sin guard de rol, a proposito.</b> El personal (MENTOR, MENTOR_LEAD, ADMIN,
     * ALCHEMIST) con la fila sin activar activa su programa por aca, con la misma regla que el aprendiz
     * (la app lo abre desde «Empezar mañana»). Un guard de rol lo dejaria sin salida: no pasa por
     * el onboarding y {@code POST /mentor/activate-tracking} responde 409 a quien ya tiene fila.
     * Lo cuida {@code ElegirDiaUnoDelPersonalIT}.
     *
     * <p><b>D-261: tambien el personal SIN fila.</b> El GET le ofrece la misma fecha y este POST
     * le crea la fila ya activada (decision del dueño: «que lo haga como los demas»).
     * {@code POST /mentor/activate-tracking} (inicio hoy) queda igual para los APK
     * 1.5.0 y anteriores. Lo cuida {@code ElegirDiaUnoDelPersonalSinFilaIT}.
     */
    @RequiresPermission(value = Permission.USE_APP, scope = "self por construccion: el endpoint no recibe traineeId")
    @PostMapping("/api/v1/onboarding/activate-program")
    public ActivarProgramaResponse activateProgram(@ActorAutenticado UserId actor,
                                                    @RequestBody(required = false) @Valid ActivarProgramaRequest request) {
        var participacion = activateProgramUseCase.activarPrograma(
                new ActivateProgramCommand(actor, request == null ? null : request.startDate()));
        return ActivarProgramaResponse.from(participacion);
    }
}
