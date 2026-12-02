package com.renaser.os.rag.infrastructure.adapter.out.community;

import com.renaser.os.community.api.AprendicesDelAcompananteFinder;
import com.renaser.os.rag.application.ports.out.espejosombra.AcompananteParaElEspejoPort;
import com.renaser.os.shared.domain.UserId;
import org.springframework.stereotype.Component;

import java.time.Instant;

/** Traduce la pregunta del Espejo Sombra a la API pública de {@code community}, como hacen la evidencia y los tickets de mentoría. */
@Component
class AcompananteParaElEspejoAdapter implements AcompananteParaElEspejoPort {

    private final AprendicesDelAcompananteFinder acompanamiento;

    AcompananteParaElEspejoAdapter(AprendicesDelAcompananteFinder acompanamiento) {
        this.acompanamiento = acompanamiento;
    }

    @Override
    public boolean acompanaA(UserId acompanante, UserId aprendiz, Instant instante) {
        return acompanamiento.aprendicesQueAcompana(acompanante, instante).contains(aprendiz);
    }
}
