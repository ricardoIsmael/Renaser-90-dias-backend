package com.renaser.os.calendar.application.services;

import com.renaser.os.FormacionesDePrueba;
import com.renaser.os.RelojDePrueba;
import com.renaser.os.TestcontainersConfiguration;
import com.renaser.os.calendar.application.ports.in.evento.CrearEventoUseCase;
import com.renaser.os.calendar.application.ports.in.evento.CrearEventoUseCase.CrearEventoCommand;
import com.renaser.os.calendar.application.ports.out.elegibilidad.ConsultarElegibilidadEventoPort;
import com.renaser.os.calendar.application.ports.out.evento.LoadEventoPort;
import com.renaser.os.calendar.application.ports.out.participante.ConsultarProgresoParticipanteCalendarPort;
import com.renaser.os.calendar.domain.model.evento.Evento;
import com.renaser.os.calendar.domain.model.evento.EventoId;
import com.renaser.os.calendar.domain.model.evento.RolUsuario;
import com.renaser.os.calendar.domain.model.evento.TipoAudiencia;
import com.renaser.os.calendar.domain.model.evento.TipoEvento;
import com.renaser.os.calendar.domain.model.evento.TipoUbicacion;
import com.renaser.os.shared.domain.UserId;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Plan de escala, foco 9 (A-7): la audiencia de un evento que exige elegibilidad (la Mentoría del Alquimista) pedía el rol de CADA persona con una
 * consulta propia ({@code progresoPort.deParticipante} dentro de un {@code for}). La pide cada 5 minutos el barrido de recordatorios por cada evento,
 * «Quién respondió» y el despacho: con un evento para todos y 10.000 inscritos, 10.000 consultas por pasada.
 *
 * <p>Contra Postgres de verdad: con 3 aprendices de la audiencia y con 15, la cantidad de sentencias es la MISMA, y la audiencia que sale es
 * exactamente la que daba el camino de a uno (el verde y el personal pasan; el amarillo y el rojo, no). Contra el código anterior la primera
 * aserción falla: 12 personas más eran 12 sentencias más.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
@TestPropertySource(properties = "spring.jpa.properties.hibernate.generate_statistics=true")
class AudienciaDelEventoEnLoteIT {

    private static final ZoneId LIMA = ZoneId.of("America/Lima");
    private static final Instant T0 = Instant.parse("2027-04-14T03:00:00Z");
    private static final LocalDate HOY_EN_LIMA = LocalDate.of(2027, 4, 13);
    private static final Instant INICIO = T0.plus(Duration.ofHours(1));

    @Autowired
    private RelojDePrueba clock;
    @Autowired
    private CrearEventoUseCase crear;
    @Autowired
    private LoadEventoPort eventos;
    @Autowired
    private AudienciaDelEventoService audiencia;
    @Autowired
    private ConsultarProgresoParticipanteCalendarPort progresoPort;
    @Autowired
    private ConsultarElegibilidadEventoPort elegibilidadPort;
    @Autowired
    private EntityManagerFactory entityManagerFactory;
    @Autowired
    private JdbcTemplate jdbc;

    private final List<UUID> usuarios = new ArrayList<>();
    private final List<UUID> eventosCreados = new ArrayList<>();
    private UserId admin;

    @BeforeEach
    void sembrar() {
        usuarios.clear();
        eventosCreados.clear();
        clock.fijar(T0);
        admin = usuario("ADMIN");
    }

    @AfterEach
    void limpiar() {
        eventosCreados.forEach(id -> jdbc.update("DELETE FROM renaser.recordatorios_evento WHERE evento_id = ?", id));
        eventosCreados.forEach(id -> jdbc.update("DELETE FROM renaser.eventos WHERE id = ?", id));
        usuarios.forEach(id -> jdbc.update("DELETE FROM renaser.notificaciones WHERE usuario_id = ?", id));
        usuarios.forEach(id -> jdbc.update("DELETE FROM renaser.semaforo_dias WHERE participante_id = ?", id));
        usuarios.forEach(id -> jdbc.update("DELETE FROM renaser.perfiles_mentor WHERE usuario_id = ?", id));
        usuarios.forEach(id -> jdbc.update("DELETE FROM renaser.participantes_programa WHERE usuario_id = ?", id));
        usuarios.forEach(id -> jdbc.update("DELETE FROM renaser.usuarios WHERE id = ?", id));
    }

    @Test
    @DisplayName("A-7: la audiencia de una Mentoría del Alquimista cuesta las mismas sentencias con 3 personas que con 15, y sale la misma que de a una")
    void laAudienciaNoHaceUnaConsultaPorPersona() {
        UserId mentor = usuario("MENTOR");
        jdbc.update("INSERT INTO renaser.perfiles_mentor (usuario_id) VALUES (?)", mentor.value());
        UserId verde = aprendiz(10);
        UserId amarillo = aprendiz(7);
        Evento mentoria = mentoria();
        Statistics estadisticas = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        audiencia.destinatarios(mentoria); // calienta lo que se arma una sola vez

        estadisticas.clear();
        List<UserId> conPocas = audiencia.destinatarios(mentoria);
        long sentenciasConPocas = estadisticas.getPrepareStatementCount();

        List<UserId> verdesNuevos = new ArrayList<>();
        List<UserId> noVerdesNuevos = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            if (i % 3 == 0) {
                verdesNuevos.add(aprendiz(10));
            } else {
                noVerdesNuevos.add(aprendiz(i % 3 == 1 ? 7 : 3));
            }
        }
        estadisticas.clear();
        List<UserId> conMuchas = audiencia.destinatarios(mentoria);
        long sentenciasConMuchas = estadisticas.getPrepareStatementCount();

        assertThat(sentenciasConPocas).as("hubo sentencias que contar (las estadísticas de Hibernate están prendidas)").isPositive();
        assertThat(sentenciasConMuchas).as("sentencias con 12 aprendices más en la audiencia contra las de antes").isEqualTo(sentenciasConPocas);

        assertThat(conPocas).contains(verde, mentor).doesNotContain(amarillo);
        assertThat(conMuchas).contains(verde, mentor).containsAll(verdesNuevos).doesNotContainAnyElementsOf(noVerdesNuevos)
                .doesNotContain(amarillo);
        assertThat(conMuchas).as("la audiencia en lote es exactamente la que da el camino de a una persona")
                .containsExactlyElementsOf(deAUna(mentoria));
    }

    @Test
    @DisplayName("A-7: quien no existe no pasa y el personal pasa sin semáforo, igual que antes")
    void quienNoExisteNoPasaYElPersonalSi() {
        UserId mentor = usuario("MENTOR");
        UserId lider = usuario("LIDER_MENTORES");
        UserId verde = aprendiz(10);
        UserId rojo = aprendiz(3);
        UserId fantasma = UserId.of(UUID.randomUUID());

        Set<UserId> pasan = audiencia.quienesPasan(List.of(mentor, lider, verde, rojo, fantasma), TipoEvento.MENTORIA_ALQUIMISTA);

        assertThat(pasan).containsExactlyInAnyOrder(mentor, lider, verde);
    }

    /** El algoritmo de antes, persona por persona, como referencia: los mismos candidatos filtrados con {@code deParticipante}. */
    private List<UserId> deAUna(Evento evento) {
        List<UserId> candidatos = candidatosSinFiltrar();
        Set<UserId> pasan = new HashSet<>();
        List<UserId> aprendices = new ArrayList<>();
        for (UserId persona : candidatos) {
            progresoPort.deParticipante(persona).ifPresent(progreso -> {
                if (progreso.rol() == RolUsuario.TRAINEE) {
                    aprendices.add(persona);
                } else {
                    pasan.add(persona);
                }
            });
        }
        if (!aprendices.isEmpty()) {
            pasan.addAll(elegibilidadPort.elegiblesEntre(aprendices, evento.tipoEvento()));
        }
        return candidatos.stream().filter(pasan::contains).toList();
    }

    /**
     * La audiencia ANTES de la elegibilidad: la misma mentoría como sesión especial (que no exige elegibilidad) da los mismos candidatos, porque la
     * audiencia (roles y formación) no depende del tipo.
     */
    private List<UserId> candidatosSinFiltrar() {
        return audiencia.destinatarios(evento(TipoEvento.SESION_ESPECIAL));
    }

    private Evento mentoria() {
        return evento(TipoEvento.MENTORIA_ALQUIMISTA);
    }

    private Evento evento(TipoEvento tipo) {
        EventoId id = crear.crear(new CrearEventoCommand(admin, "Audiencia en lote " + UUID.randomUUID().toString().substring(0, 6),
                null, INICIO, 60, LIMA, TipoUbicacion.MEET, "https://meet.google.com/abc-defg-hij", TipoAudiencia.ROLES, null,
                null, null, tipo, false, false, false, null, Set.of(RolUsuario.TRAINEE, RolUsuario.MENTOR), List.of(),
                com.renaser.os.shared.domain.Formacion.ESCUELA)).evento().id();
        eventosCreados.add(id.value());
        return eventos.byId(id).orElseThrow();
    }

    private UserId usuario(String rol) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO renaser.usuarios (id, email, nombre_completo, rol, estado)
                VALUES (?, ?, ?, CAST(? AS renaser.rol_usuario), 'ACTIVO')
                """, id, "audiencia-lote-" + id + "@renaser.test", "Persona " + rol, rol);
        FormacionesDePrueba.alPersonalLeAsignaLaEscuela(jdbc, id, rol);
        usuarios.add(id);
        return UserId.of(id);
    }

    /** Aprendiz activado con siete días cerrados de 10 hábitos, {@code cumplidos} cumplidos cada día (10 = verde, 7 = amarillo, 3 = rojo). */
    private UserId aprendiz(int cumplidos) {
        UserId persona = usuario("APRENDIZ");
        jdbc.update("""
                INSERT INTO renaser.participantes_programa (usuario_id, dia_programa, fecha_inicio, programa_activado_en, timezone)
                VALUES (?, 37, ?, ?, 'America/Lima')
                """, persona.value(), HOY_EN_LIMA.minusDays(36), Timestamp.from(T0.minus(Duration.ofDays(40))));
        for (LocalDate dia = HOY_EN_LIMA.minusDays(7); dia.isBefore(HOY_EN_LIMA); dia = dia.plusDays(1)) {
            jdbc.update("""
                    INSERT INTO renaser.semaforo_dias (participante_id, fecha, habitos_programados, habitos_cumplidos,
                                                       objetivos_programados, objetivos_cumplidos, calculado_en)
                    VALUES (?, ?, 10, ?, 0, 0, ?)
                    """, persona.value(), dia, cumplidos, Timestamp.from(T0));
        }
        return persona;
    }
}
