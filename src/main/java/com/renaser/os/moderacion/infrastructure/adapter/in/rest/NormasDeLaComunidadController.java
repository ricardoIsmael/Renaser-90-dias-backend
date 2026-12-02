package com.renaser.os.moderacion.infrastructure.adapter.in.rest;

import com.renaser.os.moderacion.application.ports.in.NormasDeLaComunidadUseCase;
import com.renaser.os.moderacion.application.ports.in.NormasDeLaComunidadUseCase.NormasVigentes;
import com.renaser.os.shared.domain.Permission;
import com.renaser.os.shared.domain.UserId;
import com.renaser.os.shared.web.security.ActorAutenticado;
import com.renaser.os.shared.web.security.Funcionalidad;
import com.renaser.os.shared.web.security.RequiresPermission;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Las normas de la comunidad y su aceptación (spec 061). */
@RestController
@RequestMapping("/api/v1/community/rules")
@Funcionalidad("muro.denuncias")
public class NormasDeLaComunidadController {

    private final NormasDeLaComunidadUseCase normasUseCase;

    public NormasDeLaComunidadController(NormasDeLaComunidadUseCase normasUseCase) {
        this.normasUseCase = normasUseCase;
    }

    @RequiresPermission(value = Permission.USE_APP, scope = "las normas son iguales para todos; {aceptada} es de quien pregunta")
    @GetMapping
    public NormasVigentes vigentes(@ActorAutenticado UserId actorId) {
        return normasUseCase.vigentes(actorId);
    }

    /** 204, idempotente. 409 {@code VERSION_DE_NORMAS_VIEJA} si no es la vigente. */
    @RequiresPermission(value = Permission.USE_APP, scope = "solo acepta quien pregunta")
    @PostMapping("/accept")
    public ResponseEntity<Void> aceptar(@ActorAutenticado UserId actorId, @RequestBody @Valid AceptarRequest request) {
        normasUseCase.aceptar(actorId, request.version());
        return ResponseEntity.noContent().build();
    }

    public record AceptarRequest(@NotNull Integer version) {
    }
}
