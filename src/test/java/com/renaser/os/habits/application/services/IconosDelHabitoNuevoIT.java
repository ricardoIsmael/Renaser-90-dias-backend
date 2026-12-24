package com.renaser.os.habits.application.services;

import com.renaser.os.RelojDePrueba;
import com.renaser.os.TestcontainersConfiguration;
import com.renaser.os.habits.application.ports.in.habito.CrearHabitoPersonalUseCase;
import com.renaser.os.habits.application.ports.in.habito.CrearHabitoPersonalUseCase.CrearHabitoPersonalCommand;
import com.renaser.os.habits.domain.model.habito.Habito;
import com.renaser.os.habits.domain.model.habito.PlantillaHabitoPersonal;
import com.renaser.os.habits.domain.model.habito.TipoHabito;
import com.renaser.os.shared.domain.UserId;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * D-372 (V203), contra Postgres real: el dibujo que la persona elige en «Nuevo habito» es el que se guarda.
 *
 * <p>{@code habitos.icono_clave} tiene una FK a {@code iconos_habito(clave)}: sin la fila en el catalogo el alta falla, y la app
 * tenia que guardar la clave mas parecida (quien elegia «Despertar» veia despues el dibujo de Dormir). Con dobles no se ve: la
 * restriccion es de la base.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class IconosDelHabitoNuevoIT {

    /** Martes 8/9/2026, 10:00 en Lima. */
    private static final Instant MEDIA_MANANA = Instant.parse("2026-09-08T15:00:00Z");

    /** Las que manda la app al elegir cada uno de los 23 dibujos ({@code CLAVE_QUE_SE_GUARDA}, en {@code ilustracionDeHabito.ts}). */
    private static final List<String> LAS_DE_LA_GALERIA = List.of(
            "WAKE_UP", "WATER", "COLD_SHOWER", "WORKOUT", "NUTRITION", "FAST_END", "WALKING", "FAST_START", "SLEEP", "DEEP_REST",
            "HYDRATION", "PHONE_OFF", "READING", "MEDITATION", "JOURNALING", "COMMUNITY_POST", "GRATITUDE", "RITUAL_MORNING",
            "PODCAST", "AUDIO_THERAPY", "RITUAL_MIDDAY", "RITUAL_NIGHT", "RITUAL_SUNDAY");

    @Autowired
    private RelojDePrueba reloj;
    @Autowired
    private CrearHabitoPersonalUseCase crearUseCase;
    @Autowired
    private JdbcTemplate jdbc;

    private UserId persona;

    @BeforeEach
    void sembrar() {
        reloj.fijar(MEDIA_MANANA);
        persona = UserId.of(UUID.randomUUID());
        jdbc.update("""
                INSERT INTO renaser.usuarios (id, email, nombre_completo, rol, estado)
                VALUES (?, ?, 'Fixture D-372', CAST('APRENDIZ' AS renaser.rol_usuario), 'ACTIVO')
                """, persona.value(), persona + "@renaser.test");
        jdbc.update("INSERT INTO renaser.participantes_programa (usuario_id, dia_programa, timezone) VALUES (?, 10, 'America/Lima')",
                persona.value());
    }

    @AfterEach
    void limpiar() {
        jdbc.update("DELETE FROM renaser.usuarios WHERE id = ?", persona.value());
    }

    /** Falla sin la V203: la FK rechaza la clave y el habito no se crea. */
    @ParameterizedTest
    @ValueSource(strings = {"WAKE_UP", "DEEP_REST", "AUDIO_THERAPY", "RITUAL_SUNDAY", "HYDRATION"})
    @DisplayName("Un habito propio creado con uno de los cinco dibujos nuevos guarda esa clave, no una parecida")
    void guardaLaClaveElegida(String clave) {
        Habito habito = crearUseCase.crear(new CrearHabitoPersonalCommand(persona, "Nadar", TipoHabito.CHECKBOX, "CUERPO",
                PlantillaHabitoPersonal.OTRO, "meta", clave, LocalTime.of(18, 0), null, null));

        assertThat(jdbc.queryForObject("SELECT icono_clave FROM renaser.habitos WHERE id = ?", String.class, habito.id().value()))
                .isEqualTo(clave);
    }

    @Test
    @DisplayName("Los 23 dibujos de la galeria de «Nuevo habito» tienen su clave activa en el catalogo")
    void todaLaGaleriaEstaEnElCatalogo() {
        List<String> activas = jdbc.queryForList("SELECT clave FROM renaser.iconos_habito WHERE activo", String.class);

        assertThat(LAS_DE_LA_GALERIA).hasSize(23).doesNotHaveDuplicates();
        assertThat(activas).containsAll(LAS_DE_LA_GALERIA);
    }
}
