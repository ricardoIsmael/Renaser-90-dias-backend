package com.renaser.os.shared.web;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.http.converter.autoconfigure.HttpMessageConvertersAutoConfiguration;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.tomcat.autoconfigure.servlet.TomcatServletWebServerAutoConfiguration;
import org.springframework.boot.webmvc.autoconfigure.DispatcherServletAutoConfiguration;
import org.springframework.boot.webmvc.autoconfigure.WebMvcAutoConfiguration;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import java.util.zip.GZIPInputStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * E-714 (issue #240): las respuestas JSON salen con gzip a quien lo acepta. Contra un Tomcat real y con el bloque
 * {@code server.compression} del {@code application.yaml} de main (el de test lo reemplaza en el classpath, por eso se lee por ruta),
 * sin base de datos ni el resto de la aplicacion.
 */
@SpringBootTest(classes = RespuestasComprimidasTest.SoloLaWeb.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class RespuestasComprimidasTest {

    private static final List<String> CLAVES = List.of("enabled", "mime-types", "min-response-size");

    private final HttpClient http = HttpClient.newHttpClient();

    @LocalServerPort
    private int puerto;

    @DynamicPropertySource
    static void lasDeMain(DynamicPropertyRegistry registro) throws Exception {
        List<PropertySource<?>> fuentes = new YamlPropertySourceLoader()
                .load("main", new FileSystemResource("src/main/resources/application.yaml"));
        for (String clave : CLAVES) {
            String nombre = "server.compression." + clave;
            Object valor = fuentes.stream().map(f -> f.getProperty(nombre)).filter(v -> v != null).findFirst().orElse("enabled".equals(clave) ? "false" : null);
            if (valor != null) registro.add(nombre, () -> valor);
        }
    }

    @Test
    @DisplayName("un JSON grande sale con gzip, pesa mucho menos y trae los mismos datos")
    void unJsonGrandeSaleComprimido() throws Exception {
        HttpResponse<byte[]> normal = get("/grande", null);
        HttpResponse<byte[]> comprimida = get("/grande", "gzip");

        assertThat(comprimida.headers().firstValue("Content-Encoding")).contains("gzip");
        assertThat(comprimida.body().length).isLessThan(normal.body().length / 5);
        try (GZIPInputStream gzip = new GZIPInputStream(new ByteArrayInputStream(comprimida.body()))) {
            assertThat(gzip.readAllBytes()).isEqualTo(normal.body());
        }
    }

    @Test
    @DisplayName("quien no pide gzip recibe el JSON tal cual")
    void sinPedirloNoSeComprime() throws Exception {
        HttpResponse<byte[]> normal = get("/grande", null);

        assertThat(normal.headers().firstValue("Content-Encoding")).isEmpty();
        assertThat(new String(normal.body(), StandardCharsets.UTF_8)).startsWith("[{").contains("Hábito 199");
    }

    @Test
    @DisplayName("el chat de SER (text/event-stream) no se comprime: sus trozos llegan apenas salen")
    void elStreamNoSeComprime() throws Exception {
        assertThat(get("/stream", "gzip").headers().firstValue("Content-Encoding")).isEmpty();
    }

    private HttpResponse<byte[]> get(String ruta, String acepta) throws Exception {
        HttpRequest.Builder pedido = HttpRequest.newBuilder(URI.create("http://localhost:" + puerto + ruta));
        if (acepta != null) pedido.header("Accept-Encoding", acepta);
        return http.send(pedido.build(), HttpResponse.BodyHandlers.ofByteArray());
    }

    @Configuration(proxyBeanMethods = false)
    @ImportAutoConfiguration({TomcatServletWebServerAutoConfiguration.class, DispatcherServletAutoConfiguration.class,
            WebMvcAutoConfiguration.class, HttpMessageConvertersAutoConfiguration.class, JacksonAutoConfiguration.class})
    @RestController
    static class SoloLaWeb {

        @GetMapping("/grande")
        List<Map<String, Object>> grande() {
            return IntStream.range(0, 200).mapToObj(i -> Map.<String, Object>of("habito", "Hábito " + i)).toList();
        }

        @GetMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
        String stream() {
            return "data: hola\n\n".repeat(400);
        }
    }
}
