package com.renaser.os.moderacion.infrastructure.adapter.out.recursos;

import com.renaser.os.moderacion.application.ports.out.RecursosDeModeracionPort;
import com.renaser.os.moderacion.domain.model.NormalizadorDeTexto;
import com.renaser.os.moderacion.infrastructure.config.ModeracionProperties;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * El texto de las normas ({@code moderacion/normas.md}, aprobado por el dueño el 30/11) sale de un recurso y la lista de palabras no permitidas, <b>solo de la
 * configuración</b> ({@code renaser.moderacion.palabras}): el repositorio es público y la lista no se publica en él (spec 061). Se leen una sola vez, al arrancar.
 */
@Component
class RecursosDeModeracionAdapter implements RecursosDeModeracionPort {

    private final String normas;
    private final Set<String> palabras;

    RecursosDeModeracionAdapter(ModeracionProperties propiedades) {
        this.normas = leer("moderacion/normas.md").lines().filter(linea -> !linea.startsWith("<!--")).collect(Collectors.joining("\n")).strip();
        this.palabras = propiedades.palabras().stream()
                .map(String::strip).filter(palabra -> !palabra.isEmpty())
                .map(NormalizadorDeTexto::normalizada).filter(palabra -> !palabra.isEmpty()).collect(Collectors.toUnmodifiableSet());
    }

    @Override
    public String textoDeLasNormas() {
        return normas;
    }

    @Override
    public Set<String> palabrasNoPermitidas() {
        return palabras;
    }

    private static String leer(String ruta) {
        try (var entrada = new ClassPathResource(ruta).getInputStream()) {
            return new String(entrada.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("Falta el recurso de moderación " + ruta, e);
        }
    }
}
