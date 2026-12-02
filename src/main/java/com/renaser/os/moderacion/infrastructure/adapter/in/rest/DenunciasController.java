package com.renaser.os.moderacion.infrastructure.adapter.in.rest;

import com.renaser.os.moderacion.application.ports.in.DenunciarUseCase;
import com.renaser.os.moderacion.application.ports.in.DenunciarUseCase.DenunciarCommand;
import com.renaser.os.moderacion.domain.model.MotivoDeDenuncia;
import com.renaser.os.moderacion.domain.model.TipoDeObjetoDenunciado;
import com.renaser.os.shared.domain.Permission;
import com.renaser.os.shared.domain.UserId;
import com.renaser.os.shared.web.security.ActorAutenticado;
import com.renaser.os.shared.web.security.Funcionalidad;
import com.renaser.os.shared.web.security.RequiresPermission;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.UUID;

/**
 * Denunciar (spec 061). La respuesta es la misma tenga o no tenga el caso otras denuncias: nunca dice quién ni cuántas (FR-007).
 */
@RestController
@RequestMapping("/api/v1/reports")
@Funcionalidad("muro.denuncias")
public class DenunciasController {

    private static final String ALCANCE = "cualquier cuenta activa; solo puede denunciar lo que ve";

    private final DenunciarUseCase denunciarUseCase;

    public DenunciasController(DenunciarUseCase denunciarUseCase) {
        this.denunciarUseCase = denunciarUseCase;
    }

    /** 201 {@code {estado:"enviada", yaDenunciada:false}}; 200 con {@code yaDenunciada:true} si ya la había denunciado (idempotente). */
    @RequiresPermission(value = Permission.USE_APP, scope = ALCANCE)
    @PostMapping
    public ResponseEntity<Map<String, Object>> denunciar(@ActorAutenticado UserId actorId, @RequestBody @Valid DenunciaRequest request) {
        var resultado = denunciarUseCase.denunciar(new DenunciarCommand(actorId, request.tipo(), request.objetivoId(), request.motivo(), request.detalle()));
        return ResponseEntity.status(resultado.yaDenunciada() ? HttpStatus.OK : HttpStatus.CREATED)
                .body(Map.of("estado", "enviada", "yaDenunciada", resultado.yaDenunciada()));
    }

    /** {@code {denunciada:boolean}}: solo lo que la propia persona hizo. */
    @RequiresPermission(value = Permission.USE_APP, scope = "solo las denuncias de quien pregunta")
    @GetMapping("/mine/status")
    public Map<String, Boolean> estado(@ActorAutenticado UserId actorId, @RequestParam TipoDeObjetoDenunciado tipo, @RequestParam UUID objetivoId) {
        return Map.of("denunciada", denunciarUseCase.yaDenuncio(actorId, tipo, objetivoId));
    }

    /** {@code conversacionId} se acepta y se ignora: el servidor lo saca del mensaje (una persona no puede apuntar a otra conversación). */
    public record DenunciaRequest(@NotNull TipoDeObjetoDenunciado tipo, @NotNull UUID objetivoId, UUID conversacionId, @NotNull MotivoDeDenuncia motivo,
                                  @Size(max = 500) String detalle) {
    }
}
