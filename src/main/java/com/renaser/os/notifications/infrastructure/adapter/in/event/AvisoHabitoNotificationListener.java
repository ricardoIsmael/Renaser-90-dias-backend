package com.renaser.os.notifications.infrastructure.adapter.in.event;

import com.renaser.os.notifications.application.services.AvisosDeHabitosTrasTerminar;
import com.renaser.os.habits.api.AvisoHabitoDebidoEvent;
import com.renaser.os.notifications.application.ports.in.notificacion.EmitirNotificacionUseCase;
import com.renaser.os.notifications.application.ports.in.notificacion.EmitirNotificacionUseCase.EmitirNotificacionCommand;
import com.renaser.os.notifications.domain.model.habito.AvisoDeHabito;
import com.renaser.os.notifications.domain.model.habito.EntregaDelAvisoDeHabito;
import com.renaser.os.notifications.domain.model.notificacion.TipoNotificacion;
import com.renaser.os.shared.domain.Clock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/**
 * Convierte los dos avisos automaticos de habito de `habits` en una fila real de la bandeja
 * (pedido del dueno, 2026-09-05). Reparto de siempre: `habits` decide QUE avisar y CUANDO,
 * este modulo decide COMO se entrega.
 *
 * <p><b>Notificacion en la app y Web Push</b>. La fila en {@code notificaciones} es visible desde
 * la bandeja; el push sale por {@code PushPort}. {@code WebPushAdapter} entrega las suscripciones
 * de navegador con VAPID y deja intactos los tokens nativos para su adaptador correspondiente.
 * Un fallo externo nunca revierte la fila de la bandeja: {@code NotificacionService.emitir} ya
 * trata el push como best-effort.
 *
 * <p><b>Tipo {@code RECORDATORIO_HABITO}</b>: existe en el baseline desde V1 y es exactamente
 * este caso, asi que no hizo falta ningun valor de enum nuevo ni ninguna migracion. Como
 * consecuencia util, el aprendiz puede apagar los dos avisos desde sus preferencias de
 * notificaciones sin ninguna pantalla nueva — {@code NotificacionService.emitir} respeta
 * {@code PreferenciaNotificacion} antes de crear la fila.
 *
 * <p><b>Los dos avisos comparten tipo pero no clave.</b> {@code claveEvento} llega ya distinta
 * por tipo de aviso desde `habits` (ver {@code TipoAvisoHabito.claveIdempotencia}), porque el
 * indice unico de deduplicacion es {@code (usuario_id, tipo, origen_evento_id)} (C-7/V16): con
 * el {@code registroId} pelado, el aviso de vencimiento se habria descartado como duplicado del
 * de inicio. Esa misma clave es la que hace que el barrido de cada 5 minutos pueda recalcular
 * los avisos sin mandar nada dos veces.
 *
 * <p>El {@code switch} sobre el nombre del tipo llega como String, no como enum, a proposito:
 * {@code TipoAvisoHabito} vive en un paquete interno de `habits` y no puede cruzar su
 * {@code @NamedInterface} (mismo criterio que {@code HabitoDelDiaResumen.estado}).
 *
 * <p><b>Push segun el recordatorio del habito (D-184, 2026-09-26).</b> Antes se empujaba siempre, a
 * todos los dispositivos, ignorando el recordatorio que el aprendiz configuro en la app: con la
 * alarma local del telefono el aviso llegaba dos veces, y apagarlo no apagaba el push (E-302). Ahora
 * decide {@link EntregaDelAvisoDeHabito}; la fila de la bandeja se crea igual que siempre.
 *
 * <p><b>Spec 007 (2026-10-19).</b> El texto lo redacta {@link AvisoDeHabito} (dominio): dice la hora del
 * habito en la zona del programa —«te toca a las 07:00»— en vez de minutos contados desde el barrido
 * (FR-012), y lleva tildes (FR-016: salia «Tu habito esta por empezar»). El push lleva la etiqueta
 * {@code habito-{id}-inicio} / {@code -por-vencer} para reemplazar, y no apilar, al aviso de la alarma local
 * del mismo habito y momento (FR-014). Y un aviso que llega con su momento ya pasado —backend caido, outbox
 * que reintenta tarde— no se guarda ni se empuja (FR-015): diria «te toca a las 07:00» de algo que ya empezo.
 *
 * <p><b>Spec 008 (R6).</b> Si el habito usa el esquema de alarmas por dia, el push de inicio lleva la etiqueta
 * {@code habito-{id}-d{iso}-0} de ese dia, la misma de la alarma local, y no {@code -inicio}.
 *
 * <p><b>El push caduca a su hora (E-645, issue #22).</b> Descartar aca lo que ya paso no alcanzaba: el aviso
 * que SI sale (entre 15 min antes y la hora) el proveedor lo retenia hasta 4 semanas si el telefono estaba
 * sin red o en reposo, y lo entregaba pasada la hora. Ahora el push lleva {@link AvisoDeHabito#venceEn()}, el
 * mismo instante con el que se decide arriba si el aviso todavia sirve.
 */
@Component
class AvisoHabitoNotificationListener {

    private static final Logger log = LoggerFactory.getLogger(AvisoHabitoNotificationListener.class);

    private final EmitirNotificacionUseCase emitirNotificacionUseCase;
    private final Clock clock;
    private final AvisosDeHabitosTrasTerminar trasTerminar;

    AvisoHabitoNotificationListener(EmitirNotificacionUseCase emitirNotificacionUseCase, Clock clock,
                                    AvisosDeHabitosTrasTerminar trasTerminar) {
        this.trasTerminar = trasTerminar;
        this.emitirNotificacionUseCase = emitirNotificacionUseCase;
        this.clock = clock;
    }

    @ApplicationModuleListener
    void on(AvisoHabitoDebidoEvent event) {
        AvisoDeHabito aviso = avisoDe(event);
        if (aviso.yaNoSirve(clock.now())) {
            log.info("[notifications.AvisoHabitoNotificationListener] aviso {} del registro {} descartado: "
                    + "su momento ya paso", event.tipoAviso(), event.registroId());
            return;
        }
        if (trasTerminar.apagadosPara(event.participanteId())) {
            return;
        }
        emitirNotificacionUseCase.emitir(new EmitirNotificacionCommand(event.participanteId(),
                TipoNotificacion.RECORDATORIO_HABITO, aviso.titulo(), aviso.cuerpo(), rutaDe(event),
                event.claveEvento()),
                EntregaDelAvisoDeHabito.para(event.tipoAviso(), event.recordatorioActivo(),
                        event.minutosRecordatorio()),
                aviso.etiqueta(), aviso.venceEn());
    }

    private static AvisoDeHabito avisoDe(AvisoHabitoDebidoEvent event) {
        return new AvisoDeHabito(event.tipoAviso(), event.tituloHabito(), event.minutosQueFaltan(),
                event.puntosEnJuego(), event.habitoId(), event.occurredAt(), event.momentoAvisado(),
                event.zonaHoraria(), event.diaDeLaSemanaDelAviso());
    }

    /**
     * D-218: tocar el aviso abre Training en la dimension de ese habito. La ruta es
     * {@code /habitos/{habitoId}?dimension={categoria}} (la categoria del catalogo, BODY/MIND/...);
     * la app la traduce a su dimension. Sin {@code habitoId} (evento anterior a D-218 reentregado por el
     * outbox) no hay ruta, como antes: el toque solo abre la app.
     */
    static String rutaDe(AvisoHabitoDebidoEvent event) {
        if (event.habitoId() == null) {
            return null;
        }
        String ruta = "/habitos/" + event.habitoId();
        String categoria = event.categoriaHabito();
        return categoria == null || categoria.isBlank()
                ? ruta
                : ruta + "?dimension=" + URLEncoder.encode(categoria, StandardCharsets.UTF_8);
    }
}
