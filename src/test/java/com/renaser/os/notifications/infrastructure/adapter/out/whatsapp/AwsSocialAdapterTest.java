package com.renaser.os.notifications.infrastructure.adapter.out.whatsapp;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.renaser.os.notifications.domain.model.whatsapp.CausaDeFalla;
import com.renaser.os.notifications.domain.model.whatsapp.EstadoDeEntrega;
import com.renaser.os.notifications.domain.model.whatsapp.ResultadoDelEnvio;
import com.renaser.os.notifications.infrastructure.config.WhatsAppAwsProperties;
import com.renaser.os.notifications.infrastructure.config.WhatsAppProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import software.amazon.awssdk.awscore.exception.AwsErrorDetails;
import software.amazon.awssdk.awscore.exception.AwsServiceException;
import software.amazon.awssdk.core.exception.ApiCallTimeoutException;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.services.socialmessaging.SocialMessagingClient;
import software.amazon.awssdk.services.socialmessaging.model.AccessDeniedException;
import software.amazon.awssdk.services.socialmessaging.model.DependencyException;
import software.amazon.awssdk.services.socialmessaging.model.InternalServiceException;
import software.amazon.awssdk.services.socialmessaging.model.InvalidParametersException;
import software.amazon.awssdk.services.socialmessaging.model.SendWhatsAppMessageRequest;
import software.amazon.awssdk.services.socialmessaging.model.SendWhatsAppMessageResponse;
import software.amazon.awssdk.services.socialmessaging.model.ThrottledRequestException;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/** El adaptador de AWS (spec 064) con el cliente del SDK simulado: nunca se llama a AWS. */
@ExtendWith(OutputCaptureExtension.class)
class AwsSocialAdapterTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String DESTINO = "+51987654321";
    private static final String CODIGO = "482913";

    private final SocialMessagingClient cliente = mock(SocialMessagingClient.class);

    private AwsSocialAdapter adaptador(String numeroId) {
        var comunes = new WhatsAppProperties("", "", "", "renaser_evento_recordatorio_v2", "es", "http://no-se-usa", 2000, "renaser_codigo_v1");
        return new AwsSocialAdapter(cliente, comunes, new WhatsAppAwsProperties(numeroId, "v23.0", "us-east-1"));
    }

    private AwsSocialAdapter adaptador() {
        return adaptador("phone-number-id-de-prueba");
    }

    private void aceptaTodo() {
        doReturn(SendWhatsAppMessageResponse.builder().messageId("aws-1").build())
                .when(cliente).sendWhatsAppMessage(any(SendWhatsAppMessageRequest.class));
    }

    private SendWhatsAppMessageRequest enviado() {
        var captor = ArgumentCaptor.forClass(SendWhatsAppMessageRequest.class);
        verify(cliente).sendWhatsAppMessage(captor.capture());
        return captor.getValue();
    }

    private ResultadoDelEnvio codigoQueFallaCon(RuntimeException falla) {
        doThrow(falla).when(cliente).sendWhatsAppMessage(any(SendWhatsAppMessageRequest.class));
        return adaptador().enviarCodigo(DESTINO, CODIGO);
    }

    private static AwsServiceException error(AwsServiceException.Builder base, int http, String mensaje) {
        return base.statusCode(http).message(mensaje)
                .awsErrorDetails(AwsErrorDetails.builder().errorMessage(mensaje).build()).build();
    }

    // spec 064 FR-002, FR-003
    @Test
    @DisplayName("el codigo sale con el JSON de la Cloud API de Meta, el numero de AWS y la version configurada")
    void jsonDelCodigo() throws Exception {
        aceptaTodo();

        var resultado = adaptador().enviarCodigo(DESTINO, CODIGO);

        assertThat(resultado.estado()).isEqualTo(EstadoDeEntrega.ACEPTADO);
        assertThat(resultado.proveedorId()).isEqualTo("aws-1");
        assertThat(enviado().originationPhoneNumberId()).isEqualTo("phone-number-id-de-prueba");
        assertThat(enviado().metaApiVersion()).isEqualTo("v23.0");
        assertThat(JSON.readTree(enviado().message().asByteArray())).isEqualTo(JSON.readTree("""
                {"messaging_product":"whatsapp","to":"+51987654321","type":"template","template":{
                  "name":"renaser_codigo_v1","language":{"code":"es"},"components":[
                    {"type":"body","parameters":[{"type":"text","text":"482913"}]},
                    {"type":"button","sub_type":"url","index":"0","parameters":[{"type":"text","text":"482913"}]}]}}
                """));
    }

    // spec 064 FR-003
    @Test
    @DisplayName("el recordatorio lleva los huecos y el boton de respuesta rapida; el texto libre va como texto")
    void jsonDelRecordatorioYDelTexto() throws Exception {
        aceptaTodo();
        adaptador().enviarRecordatorio(DESTINO, UUID.randomUUID(), List.of("uno", "dos"), "BAJA:7");

        assertThat(JSON.readTree(enviado().message().asByteArray())).isEqualTo(JSON.readTree("""
                {"messaging_product":"whatsapp","to":"+51987654321","type":"template","template":{
                  "name":"renaser_evento_recordatorio_v2","language":{"code":"es"},"components":[
                    {"type":"body","parameters":[{"type":"text","text":"uno"},{"type":"text","text":"dos"}]},
                    {"type":"button","sub_type":"quick_reply","index":0,"parameters":[{"type":"payload","payload":"BAJA:7"}]}]}}
                """));

        org.mockito.Mockito.clearInvocations(cliente);
        adaptador().enviarTexto(DESTINO, "Listo");
        assertThat(JSON.readTree(enviado().message().asByteArray())).isEqualTo(JSON.readTree("""
                {"messaging_product":"whatsapp","to":"+51987654321","type":"text","text":{"body":"Listo"}}
                """));
    }

    // spec 064 FR-004
    @Test
    @DisplayName("un corte, un tiempo agotado o un 5xx es «no se supo», con un solo llamado")
    void loQuePudoSalir() {
        assertThat(codigoQueFallaCon(SdkClientException.create("Unable to execute HTTP request")).estado()).isEqualTo(EstadoDeEntrega.NO_SE_SUPO);
        assertThat(codigoQueFallaCon(ApiCallTimeoutException.create(2000)).estado()).isEqualTo(EstadoDeEntrega.NO_SE_SUPO);
        assertThat(codigoQueFallaCon(error(InternalServiceException.builder(), 500, "boom")).estado()).isEqualTo(EstadoDeEntrega.NO_SE_SUPO);
    }

    // spec 064 FR-005
    @Test
    @DisplayName("throttling, acceso denegado, parametros invalidos y rechazos de Meta son «fallido» con su causa")
    void loQueFalloSeguro() {
        falla(error(ThrottledRequestException.builder(), 429, "slow down"), CausaDeFalla.LIMITE);
        falla(error(AccessDeniedException.builder(), 403, "not authorized"), CausaDeFalla.PERMISO);
        falla(error(InvalidParametersException.builder(), 400, "insufficient data"), CausaDeFalla.OTRA);
        falla(error(DependencyException.builder(), 502, "Template name does not exist"), CausaDeFalla.PLANTILLA);
        falla(SdkClientException.create("Unable to load credentials from any of the providers in the chain"), CausaDeFalla.PERMISO);
    }

    private void falla(RuntimeException error, CausaDeFalla causa) {
        var resultado = codigoQueFallaCon(error);
        assertThat(resultado.estado()).isEqualTo(EstadoDeEntrega.FALLIDO);
        assertThat(resultado.causa()).isEqualTo(causa);
    }

    // spec 064 FR-006
    @Test
    @DisplayName("sin el id del numero no esta configurado y no llama a AWS")
    void sinConfigurar() {
        var sinNumero = adaptador("");

        assertThat(sinNumero.configurado()).isFalse();
        assertThat(sinNumero.configuradoParaCodigos()).isFalse();
        assertThat(sinNumero.enviarCodigo(DESTINO, CODIGO).estado()).isEqualTo(EstadoDeEntrega.FALLIDO);
        sinNumero.enviarRecordatorio(DESTINO, UUID.randomUUID(), List.of("uno"), "BAJA:7");
        sinNumero.enviarTexto(DESTINO, "Listo");
        verifyNoInteractions(cliente);
    }

    // spec 064 FR-008
    @Test
    @DisplayName("ni el registro ni el motivo llevan el codigo o el numero, aunque AWS los repita en el error")
    void nadaSensible(CapturedOutput salida) {
        var resultado = codigoQueFallaCon(error(InvalidParametersException.builder(), 400, "bad value 482913 for +51987654321"));
        codigoQueFallaCon(SdkClientException.create("cut while sending 482913 to +51987654321"));

        assertThat(resultado.motivo()).doesNotContain(CODIGO).doesNotContain("987654321");
        assertThat(salida.getAll()).contains("notifications.aws-social").doesNotContain(CODIGO).doesNotContain("987654321");
    }
}
