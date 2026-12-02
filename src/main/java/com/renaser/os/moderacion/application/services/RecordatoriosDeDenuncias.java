package com.renaser.os.moderacion.application.services;

import com.renaser.os.moderacion.api.DenunciaPorVencerEvent;
import com.renaser.os.moderacion.application.ports.out.DenunciasPort;
import com.renaser.os.moderacion.application.ports.out.DenunciasPort.CasoDeDenuncia;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Los recordatorios de una denuncia sin atender (spec 061, FR-018 y SC-005): a la mitad del plazo y al vencerlo, <b>una sola vez cada uno</b>. Cada caso se
 * reclama con un {@code UPDATE ... WHERE recordada_*_en IS NULL}, así dos corridas (u otra instancia) no repiten el aviso, y un caso ya resuelto no se reclama. Los
 * plazos son instantes absolutos (principio V), no días de calendario: no depende de ninguna zona.
 */
@Service
public class RecordatoriosDeDenuncias {

    private final DenunciasPort denuncias;
    private final DestinatariosDeModeracion destinatarios;
    private final ApplicationEventPublisher eventos;

    RecordatoriosDeDenuncias(DenunciasPort denuncias, DestinatariosDeModeracion destinatarios, ApplicationEventPublisher eventos) {
        this.denuncias = denuncias;
        this.destinatarios = destinatarios;
        this.eventos = eventos;
    }

    /** @return cuántos avisos salieron */
    @Transactional
    public int recordar(Instant ahora) {
        return avisar(denuncias.reclamarLosDeMitadDePlazo(ahora), false) + avisar(denuncias.reclamarLosVencidos(ahora), true);
    }

    private int avisar(List<CasoDeDenuncia> casos, boolean vencidos) {
        int avisos = 0;
        for (CasoDeDenuncia caso : casos) {
            List<UUID> moderadores = destinatarios.de(caso.id(), caso.autorDelObjetivo());
            if (!moderadores.isEmpty()) {
                eventos.publishEvent(new DenunciaPorVencerEvent(caso.id(), vencidos, moderadores));
                avisos++;
            }
        }
        return avisos;
    }
}
