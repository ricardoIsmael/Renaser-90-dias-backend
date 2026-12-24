package com.renaser.os.notifications.infrastructure.adapter.out.whatsapp;

import com.renaser.os.notifications.domain.model.whatsapp.EstadoDeEntrega;
import com.renaser.os.notifications.infrastructure.config.WhatsAppAwsProperties;
import com.renaser.os.notifications.infrastructure.config.WhatsAppProperties;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.services.socialmessaging.SocialMessagingClient;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/** El cliente de verdad del SDK contra un AWS falso local: que no reintente y que el tiempo maximo corte (spec 064). */
class AwsSocialSinReintentosTest {

    // spec 064 FR-004
    @ParameterizedTest
    @ValueSource(ints = {500, 503, 0})
    @DisplayName("ante un 5xx o un tiempo agotado (0) el pedido sale una sola vez y queda «no se supo»")
    void unSoloPedido(int http) throws IOException {
        var pedidos = new AtomicInteger();
        HttpServer servidor = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        servidor.createContext("/", intercambio -> {
            pedidos.incrementAndGet();
            if (http != 0) {
                intercambio.sendResponseHeaders(http, -1);
                intercambio.close();
            }
        });
        servidor.start();
        try (SocialMessagingClient cliente = AwsSocialConfig.constructor("us-east-1", Duration.ofMillis(1500))
                .endpointOverride(URI.create("http://127.0.0.1:" + servidor.getAddress().getPort()))
                .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create("de", "mentira")))
                .build()) {
            var comunes = new WhatsAppProperties("", "", "", "plantilla", "es", "http://no-se-usa", 1500, "codigo");
            var adaptador = new AwsSocialAdapter(cliente, comunes, new WhatsAppAwsProperties("phone-number-id-de-prueba", "v23.0", "us-east-1"));

            assertThat(adaptador.enviarCodigo("+51987654321", "482913").estado()).isEqualTo(EstadoDeEntrega.NO_SE_SUPO);
            assertThat(pedidos).hasValue(1);
        } finally {
            servidor.stop(0);
        }
    }
}
