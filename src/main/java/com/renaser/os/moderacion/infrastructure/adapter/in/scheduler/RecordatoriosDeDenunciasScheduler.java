package com.renaser.os.moderacion.infrastructure.adapter.in.scheduler;

import com.renaser.os.moderacion.application.services.RecordatoriosDeDenuncias;
import com.renaser.os.shared.application.Interruptores;
import com.renaser.os.shared.domain.Clock;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Cada 15 minutos revisa los casos sin atender (spec 061, FR-018): el plazo es un instante absoluto, no un día de calendario, así que la zona del servidor no
 * importa. Cada aviso sale una vez por caso (se reclama en la base), y el cerrojo evita que dos instancias corran el mismo barrido.
 */
@Component
class RecordatoriosDeDenunciasScheduler {

    private static final Logger log = LoggerFactory.getLogger(RecordatoriosDeDenunciasScheduler.class);

    private final RecordatoriosDeDenuncias recordatorios;
    private final Interruptores interruptores;
    private final Clock clock;

    RecordatoriosDeDenunciasScheduler(RecordatoriosDeDenuncias recordatorios, Interruptores interruptores, Clock clock) {
        this.recordatorios = recordatorios;
        this.interruptores = interruptores;
        this.clock = clock;
    }

    @Scheduled(cron = "0 */15 * * * *", zone = "UTC")
    @SchedulerLock(name = "moderacion-recordatorios-de-denuncias",
            lockAtMostFor = "${renaser.scheduling.shedlock.moderacion-recordatorios-de-denuncias.lock-at-most-for:PT10M}",
            lockAtLeastFor = "${renaser.scheduling.shedlock.moderacion-recordatorios-de-denuncias.lock-at-least-for:PT30S}")
    void ejecutar() {
        if (!interruptores.prendida("muro.denuncias")) {
            return;
        }
        int avisos = recordatorios.recordar(clock.now());
        if (avisos > 0) {
            log.info("[moderacion.RecordatoriosDeDenuncias] {} recordatorio(s) de denuncias sin atender", avisos);
        }
    }
}
