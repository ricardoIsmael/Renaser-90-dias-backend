package com.renaser.os.notifications.infrastructure.adapter.out.whatsapp;

import java.util.List;
import java.util.Map;

/**
 * El bloque {@code template} de la Cloud API de Meta, que es el mismo para YCloud (spec 041 y 043) y para AWS (spec 064): cambia el sobre, no la plantilla.
 */
final class PlantillasDeWhatsApp {

    private PlantillasDeWhatsApp() {
    }

    /** La plantilla de AUTENTICACION (spec 043, FR-004): el codigo en el unico hueco del cuerpo y otra vez en el boton «Copiar código», que Meta exige como {@code url}. */
    static Map<String, Object> delCodigo(String nombre, String idioma, String codigo) {
        List<Map<String, Object>> componentes = List.of(
                Map.of("type", "body", "parameters", List.of(Map.of("type", "text", "text", codigo))),
                Map.of("type", "button", "sub_type", "url", "index", "0",
                        "parameters", List.of(Map.of("type", "text", "text", codigo))));
        return plantilla(nombre, idioma, componentes);
    }

    /** El recordatorio (spec 041): los huecos en el cuerpo y la carga del boton «No recibir más», un boton de respuesta rapida. */
    static Map<String, Object> delRecordatorio(String nombre, String idioma, List<String> huecos, String cargaDelBoton) {
        List<Map<String, Object>> parametros = huecos.stream().map(hueco -> Map.<String, Object>of("type", "text", "text", hueco)).toList();
        List<Map<String, Object>> componentes = List.of(
                Map.of("type", "body", "parameters", parametros),
                Map.of("type", "button", "sub_type", "quick_reply", "index", 0,
                        "parameters", List.of(Map.of("type", "payload", "payload", cargaDelBoton))));
        return plantilla(nombre, idioma, componentes);
    }

    private static Map<String, Object> plantilla(String nombre, String idioma, List<Map<String, Object>> componentes) {
        return Map.of("name", nombre, "language", Map.of("code", idioma), "components", componentes);
    }
}
