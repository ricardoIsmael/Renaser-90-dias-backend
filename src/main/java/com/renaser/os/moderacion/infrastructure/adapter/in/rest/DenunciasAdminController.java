package com.renaser.os.moderacion.infrastructure.adapter.in.rest;

import com.renaser.os.moderacion.application.ports.in.BandejaDeDenunciasUseCase;
import com.renaser.os.moderacion.application.ports.in.BandejaDeDenunciasUseCase.DetalleDeDenuncia;
import com.renaser.os.moderacion.application.ports.in.BandejaDeDenunciasUseCase.ResumenDeDenuncia;
import com.renaser.os.moderacion.application.ports.in.ResolverDenunciaUseCase;
import com.renaser.os.moderacion.domain.model.AccionDeResolucion;
import com.renaser.os.moderacion.domain.model.ContextoDeMensaje;
import com.renaser.os.moderacion.domain.model.MotivoConCantidad;
import com.renaser.os.shared.domain.Permission;
import com.renaser.os.shared.domain.UserId;
import com.renaser.os.shared.web.security.ActorAutenticado;
import com.renaser.os.shared.web.security.Funcionalidad;
import com.renaser.os.shared.web.security.RequiresPermission;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * La bandeja «Denuncias» de Administración (spec 061). <b>Ningún campo identifica a quien denunció</b>: el contexto de un mensaje va con etiquetas
 * («Persona denunciada», «Otra persona»), y en un 1 a 1 el servidor solo manda lo que escribió la persona denunciada.
 */
@RestController
@RequestMapping("/api/v1/admin/reports")
@Funcionalidad("muro.denuncias")
public class DenunciasAdminController {

    private static final String ALCANCE = "ADMIN, ALCHEMIST o IT_SUPPORT activos; sin los casos propios (denunciado o denunciante)";

    private final BandejaDeDenunciasUseCase bandejaUseCase;
    private final ResolverDenunciaUseCase resolverUseCase;

    public DenunciasAdminController(BandejaDeDenunciasUseCase bandejaUseCase, ResolverDenunciaUseCase resolverUseCase) {
        this.bandejaUseCase = bandejaUseCase;
        this.resolverUseCase = resolverUseCase;
    }

    /** {@code {items:[...], nextCursor}}. {@code estado}: ABIERTA (por omisión) o RESUELTA (las ya cerradas). {@code cursor}: el de la respuesta anterior. */
    @RequiresPermission(value = Permission.HANDLE_REPORTS, scope = ALCANCE)
    @GetMapping
    public Map<String, Object> listar(@ActorAutenticado UserId actorId, @RequestParam(required = false) String estado,
                                      @RequestParam(required = false) String formacion, @RequestParam(required = false) String cursor) {
        int pagina = paginaDe(cursor);
        List<ResumenDeDenuncia> filas = bandejaUseCase.listar(actorId, !"RESUELTA".equalsIgnoreCase(estado), vacioANulo(formacion), pagina);
        Map<String, Object> respuesta = new LinkedHashMap<>();
        respuesta.put("items", filas.stream().map(DenunciasAdminController::fila).toList());
        respuesta.put("nextCursor", filas.size() >= 30 ? String.valueOf(pagina + 1) : null);
        return respuesta;
    }

    @RequiresPermission(value = Permission.HANDLE_REPORTS, scope = ALCANCE)
    @GetMapping("/{id}")
    public Map<String, Object> ver(@ActorAutenticado UserId actorId, @PathVariable UUID id) {
        DetalleDeDenuncia detalle = bandejaUseCase.ver(actorId, id);
        Map<String, Object> respuesta = fila(detalle.resumen());
        respuesta.put("copiaTexto", detalle.texto());
        respuesta.put("copiaMediaUrl", detalle.mediaUrl());
        respuesta.put("autorNombre", detalle.resumen().denunciado() == null ? null : detalle.resumen().denunciado().nombre());
        respuesta.put("autorId", detalle.resumen().denunciado() == null ? null : detalle.resumen().denunciado().id().toString());
        respuesta.put("motivos", detalle.resumen().motivos().stream().map(DenunciasAdminController::motivo).toList());
        respuesta.put("contexto", detalle.contexto().stream().map(DenunciasAdminController::contexto).toList());
        respuesta.put("detalles", detalle.detalles());
        respuesta.put("denuncianteMarcado", detalle.denuncianteMarcado());
        respuesta.put("accion", detalle.resumen().accion() == null ? null : detalle.resumen().accion().name());
        respuesta.put("resueltaEn", detalle.resueltaEn() == null ? null : detalle.resueltaEn().toString());
        return respuesta;
    }

    /** 200 {@code {accion}} con la acción con que quedó (puede ser YA_OCULTO si ya estaba oculto). */
    @RequiresPermission(value = Permission.HANDLE_REPORTS, scope = ALCANCE)
    @PostMapping("/{id}/resolve")
    public Map<String, String> resolver(@ActorAutenticado UserId actorId, @PathVariable UUID id, @RequestBody @Valid ResolverRequest request) {
        return Map.of("accion", resolverUseCase.resolver(actorId, id, request.accion()).name());
    }

    private static Map<String, Object> fila(ResumenDeDenuncia r) {
        Map<String, Object> fila = new LinkedHashMap<>();
        fila.put("id", r.id().toString());
        fila.put("tipo", r.tipo().name());
        fila.put("motivoPrincipal", r.motivos().isEmpty() ? null : r.motivos().get(0).motivo().etiqueta());
        fila.put("personas", r.personas());
        fila.put("venceEn", r.venceEn().toString());
        fila.put("vencida", r.vencida());
        fila.put("prioridad", r.prioridad());
        fila.put("formacion", r.formacion());
        fila.put("estado", r.estado());
        fila.put("ocultadaSola", r.ocultadaSola());
        fila.put("extracto", r.extracto());
        return fila;
    }

    private static Map<String, Object> motivo(MotivoConCantidad m) {
        return Map.of("motivo", m.motivo().etiqueta(), "codigo", m.motivo().name(), "cantidad", m.cantidad());
    }

    private static Map<String, Object> contexto(ContextoDeMensaje c) {
        Map<String, Object> fila = new LinkedHashMap<>();
        fila.put("autor", c.delDenunciado() ? "Persona denunciada" : "Otra persona");
        fila.put("texto", c.texto());
        fila.put("creadoEn", c.creadoEn().toString());
        return fila;
    }

    private static int paginaDe(String cursor) {
        if (cursor == null || cursor.isBlank()) {
            return 0;
        }
        try {
            return Integer.parseInt(cursor.strip());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("El cursor no es válido.");
        }
    }

    private static String vacioANulo(String texto) {
        return texto == null || texto.isBlank() ? null : texto.strip().toUpperCase(java.util.Locale.ROOT);
    }

    public record ResolverRequest(@NotNull AccionDeResolucion accion) {
    }
}
