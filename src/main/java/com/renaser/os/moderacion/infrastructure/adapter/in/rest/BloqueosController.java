package com.renaser.os.moderacion.infrastructure.adapter.in.rest;

import com.renaser.os.moderacion.application.ports.in.AdministrarBloqueosUseCase;
import com.renaser.os.moderacion.domain.model.TipoDeBloqueo;
import com.renaser.os.shared.domain.Permission;
import com.renaser.os.shared.domain.UserId;
import com.renaser.os.shared.web.security.ActorAutenticado;
import com.renaser.os.shared.web.security.Funcionalidad;
import com.renaser.os.shared.web.security.RequiresPermission;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Bloquear y silenciar (spec 061). Solo toca lo de quien lo pide: el {@code actorId} sale de la sesión, nunca del pedido. */
@RestController
@RequestMapping("/api/v1/me/blocks")
@Funcionalidad("muro.denuncias")
public class BloqueosController {

    private static final String ALCANCE = "solo los bloqueos de quien pregunta";

    private final AdministrarBloqueosUseCase bloqueosUseCase;

    public BloqueosController(AdministrarBloqueosUseCase bloqueosUseCase) {
        this.bloqueosUseCase = bloqueosUseCase;
    }

    /** 204, idempotente. 409 {@code RELACION_PROTEGIDA} si es quien te acompaña (se puede silenciar). Body opcional {@code {"tipo":"BLOQUEO"|"SILENCIO"}}. */
    @RequiresPermission(value = Permission.USE_APP, scope = ALCANCE)
    @PutMapping("/{userId}")
    public ResponseEntity<Void> bloquear(@ActorAutenticado UserId actorId, @PathVariable UUID userId, @RequestBody(required = false) BloqueoRequest request) {
        bloqueosUseCase.bloquear(actorId, UserId.of(userId), tipoDe(request == null ? null : request.tipo()));
        return ResponseEntity.noContent().build();
    }

    /** 204, idempotente; {@code tipo} por omisión {@code BLOQUEO}. */
    @RequiresPermission(value = Permission.USE_APP, scope = ALCANCE)
    @DeleteMapping("/{userId}")
    public ResponseEntity<Void> deshacer(@ActorAutenticado UserId actorId, @PathVariable UUID userId, @RequestParam(required = false) String tipo) {
        bloqueosUseCase.deshacer(actorId, UserId.of(userId), tipoDe(tipo));
        return ResponseEntity.noContent().build();
    }

    /** {@code {bloqueos:[{userId,nombre,avatarUrl,tipo,estado,desde}]}}; {@code estado}: ACTIVO, EN_PAUSA o SILENCIADA. */
    @RequiresPermission(value = Permission.USE_APP, scope = ALCANCE)
    @GetMapping
    public Map<String, List<Map<String, Object>>> listar(@ActorAutenticado UserId actorId) {
        List<Map<String, Object>> filas = bloqueosUseCase.listar(actorId).stream().map(persona -> {
            Map<String, Object> fila = new LinkedHashMap<>();
            fila.put("userId", persona.id().value().toString());
            fila.put("nombre", persona.nombre());
            fila.put("avatarUrl", persona.avatarUrl());
            fila.put("tipo", "SILENCIADA".equals(persona.estado()) ? "SILENCIO" : "BLOQUEO");
            fila.put("estado", persona.estado());
            fila.put("desde", persona.desde().toString());
            return fila;
        }).toList();
        return Map.of("bloqueos", filas);
    }

    private static TipoDeBloqueo tipoDe(String tipo) {
        if (tipo == null || tipo.isBlank()) {
            return TipoDeBloqueo.BLOQUEO;
        }
        try {
            return TipoDeBloqueo.valueOf(tipo.strip().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("El tipo tiene que ser BLOQUEO o SILENCIO.");
        }
    }

    public record BloqueoRequest(String tipo) {
    }
}
