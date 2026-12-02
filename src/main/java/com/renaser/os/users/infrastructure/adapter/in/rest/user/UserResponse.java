package com.renaser.os.users.infrastructure.adapter.in.rest.user;

import com.renaser.os.users.application.ports.in.user.GetMyFullProfileUseCase.MyProfile;
import com.renaser.os.users.infrastructure.adapter.in.rest.formacion.FormacionDeLaSesionResponse;
import com.renaser.os.users.application.ports.in.user.GetMyFullProfileUseCase.TraineeProfileSummary;
import com.renaser.os.users.domain.model.user.User;
import com.renaser.os.users.api.UserRole;
import com.renaser.os.users.api.UserStatus;

/**
 * Proyeccion a mano, no la entidad serializada (CLAUDE.MD §5.4.5/§8: evita fugas de campos).
 *
 * <p>{@code rolPersonalizado} (spec 002, fase 2; D-272): {@code { id, nombre }} si la cuenta tiene un rol personalizado
 * vigente, o {@code null}. Va al final y es aditivo; {@code role} sigue siendo el rol base.
 *
 * <p>{@code formacion} (spec 022, D-295): la formación de la sesión (a cuál pertenece, entre cuáles elige el personal, las fases según su duración).
 * Aditivo y al final; un cliente anterior lo ignora y uno nuevo lo trata como Escuela si falta.
 */
public record UserResponse(String id, String email, UserRole role, UserStatus status, String fullName,
                            String avatarUrl, String bio, String department,
                            TraineeProfileResponse traineeProfile, RolPersonalizadoResponse rolPersonalizado,
                            FormacionDeLaSesionResponse formacion) {

    /** Firma de antes de las formaciones: sin el campo. */
    public UserResponse(String id, String email, UserRole role, UserStatus status, String fullName, String avatarUrl, String bio,
                        String department, TraineeProfileResponse traineeProfile, RolPersonalizadoResponse rolPersonalizado) {
        this(id, email, role, status, fullName, avatarUrl, bio, department, traineeProfile, rolPersonalizado, null);
    }

    /** La misma respuesta con la formación de la sesión (spec 022, FR-012). La arma {@code ArmadorDeLaSesion}. */
    public UserResponse conFormacion(FormacionDeLaSesionResponse formacionDeLaSesion) {
        return new UserResponse(id, email, role, status, fullName, avatarUrl, bio, department, traineeProfile, rolPersonalizado,
                formacionDeLaSesion);
    }

    /** Usado por el flujo de login (AutenticacionController) — sin enriquecer con
     * `traineeProfile`, que es exclusivo de {@code POST /api/v1/users/me}. */
    public static UserResponse from(User user) {
        return new UserResponse(user.id().toString(), user.email().value(), user.role(), user.status(),
                user.fullName(), user.avatarUrl(), user.bio(), user.department(), null,
                RolPersonalizadoResponse.de(user.rolPersonalizado().orElse(null)));
    }

    /** Hueco #1 (docs/historial/PLAN_INTEGRACION_FRONTEND.md): version enriquecida para
     * {@code POST /api/v1/users/me} — ver
     * {@link com.renaser.os.users.application.ports.in.user.GetMyFullProfileUseCase}. */
    public static UserResponse from(MyProfile profile) {
        User user = profile.user();
        return new UserResponse(user.id().toString(), user.email().value(), user.role(), user.status(),
                user.fullName(), user.avatarUrl(), user.bio(), user.department(),
                TraineeProfileResponse.from(profile.traineeProfile()),
                RolPersonalizadoResponse.de(user.rolPersonalizado().orElse(null)));
    }

    /** Nombre distinto de {@code participante.TraineeProfileResponse} (que representa
     * {@code PATCH .../trainee-profile}, un contrato HTTP diferente) a proposito: este es
     * solo el bloque anidado dentro de {@code UserResponse}. */
    public record TraineeProfileResponse(String personalChallengeName, String startDate, String goalType,
                                          boolean isProgramCompleted, String programCompletedAt,
                                          int postProgramDay) {

        static TraineeProfileResponse from(TraineeProfileSummary summary) {
            if (summary == null) {
                return null;
            }
            return new TraineeProfileResponse(summary.personalChallengeName(),
                    summary.startDate() == null ? null : summary.startDate().toString(), summary.goalType(),
                    summary.isProgramCompleted(),
                    summary.programCompletedAt() == null ? null : summary.programCompletedAt().toString(),
                    summary.postProgramDay());
        }
    }
}
