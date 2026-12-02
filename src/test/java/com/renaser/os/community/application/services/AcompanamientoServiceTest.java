package com.renaser.os.community.application.services;

import com.renaser.os.community.application.ports.in.acompanamiento.ConsultarAprendicesDelGrupoUseCase.ConsultaAprendices;
import com.renaser.os.community.application.ports.in.acompanamiento.ConsultarAprendicesDelGrupoUseCase.PaginaAprendices;
import com.renaser.os.community.application.ports.in.acompanamiento.ConsultarContextoAcompanamientoUseCase.ContextoAcompanamiento;
import com.renaser.os.community.application.ports.out.acompanamiento.LoadAsignacionesPort;
import com.renaser.os.community.application.ports.out.acompanamiento.LoadPoliticaMentoriaPort;
import com.renaser.os.community.application.ports.out.celula.LoadCelulaPort;
import com.renaser.os.community.domain.model.acompanamiento.AsignacionCelula;
import com.renaser.os.community.domain.model.acompanamiento.AsignacionId;
import com.renaser.os.community.domain.model.acompanamiento.CadenciaRotacion;
import com.renaser.os.community.domain.model.acompanamiento.FuncionAcompanamiento;
import com.renaser.os.community.domain.model.acompanamiento.MotivoAsignacion;
import com.renaser.os.community.domain.model.acompanamiento.PoliticaMentoria;
import com.renaser.os.community.domain.model.celula.Celula;
import com.renaser.os.community.domain.model.celula.CelulaId;
import com.renaser.os.community.domain.model.celula.PeriodoGrupo;
import com.renaser.os.community.domain.model.cohorte.CohorteId;
import com.renaser.os.shared.domain.Clock;
import com.renaser.os.shared.domain.FixedClock;
import com.renaser.os.shared.domain.NotAuthorizedException;
import com.renaser.os.shared.domain.UserId;
import com.renaser.os.users.api.FasePrograma;
import com.renaser.os.users.api.ParticipacionPrograma;
import com.renaser.os.users.api.ParticipacionProgramaFinder;
import com.renaser.os.users.api.UserRole;
import com.renaser.os.users.api.UserStatus;
import com.renaser.os.users.api.UserSummary;
import com.renaser.os.users.api.UserSummaryFinder;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * La autorización del acompañamiento, con dobles en memoria. El caso que más importa es el
 * negativo: manipular el {@code groupId} no debe devolver ni un nombre de otro grupo (V12), y
 * un exmentor con la asignación cerrada tampoco pasa aunque su token siga vivo (V11).
 */
class AcompanamientoServiceTest {

    private static final Instant AHORA = Instant.parse("2026-09-09T15:00:00Z");
    private static final FixedClock CLOCK = FixedClock.at(AHORA);

    private static final CohorteId COHORTE = CohorteId.of(UUID.randomUUID());
    private static final CelulaId MI_GRUPO = CelulaId.of(UUID.randomUUID());
    private static final CelulaId GRUPO_AJENO = CelulaId.of(UUID.randomUUID());

    private static final UserId MENTOR = UserId.of(UUID.randomUUID());
    private static final UserId EXMENTOR = UserId.of(UUID.randomUUID());
    private static final UserId ANA = UserId.of(UUID.randomUUID());
    private static final UserId LUIS = UserId.of(UUID.randomUUID());
    private static final UserId AJENO = UserId.of(UUID.randomUUID());

    // ── dobles ──────────────────────────────────────────────────────────────
    private final List<AsignacionCelula> asignaciones = new ArrayList<>();
    private final Map<UUID, Celula> celulas = new HashMap<>();
    private final Map<UserId, UserSummary> usuarios = new HashMap<>();
    private boolean mentorInscrito = false;
    /** D-278: el rol y el estado con que responde el doble de participacion; por defecto, un mentor activo. */
    private UserRole rolDelActor = UserRole.MENTOR;
    private boolean actorSuspendido = false;
    /** D-243: las cuentas cerradas esperando su borrado, como las responderia users. */
    private final java.util.Set<UserId> cerradas = new java.util.HashSet<>();

    private final LoadAsignacionesPort cargaAsignaciones = new LoadAsignacionesPort() {
        @Override
        public List<AsignacionCelula> porUsuario(UserId usuarioId) {
            return asignaciones.stream().filter(a -> a.usuarioId().equals(usuarioId)).toList();
        }

        @Override
        public List<AsignacionCelula> porCelula(CelulaId celulaId) {
            return asignaciones.stream().filter(a -> a.celulaId().equals(celulaId)).toList();
        }

        @Override
        public Optional<AsignacionCelula> porClaveOperacion(String claveOperacion) {
            return asignaciones.stream().filter(a -> a.claveOperacion().equals(claveOperacion)).findFirst();
        }
    };

    private final LoadCelulaPort cargaCelulas = new LoadCelulaPort() {
        @Override
        public Optional<Celula> porId(CelulaId id) {
            return Optional.ofNullable(celulas.get(id.value()));
        }

        @Override
        public List<Celula> porCohorte(CohorteId cohorteId) {
            return List.copyOf(celulas.values());
        }

        @Override
        public List<Celula> todas() {
            return List.copyOf(celulas.values());
        }

        @Override
        public List<Celula> porMentor(UserId mentorId) {
            return List.of();
        }
    };

    /**
     * Politicas por cohorte. Vacio —lo normal en estas pruebas— significa que la cohorte no tiene
     * fila propia y rige {@code PoliticaMentoria.porDefecto}, con zona America/Lima.
     */
    private final Map<CohorteId, PoliticaMentoria> politicas = new HashMap<>();

    private final LoadPoliticaMentoriaPort cargaPolitica = cohorteId -> Optional.ofNullable(politicas.get(cohorteId));

    private final UserSummaryFinder buscaUsuarios = new UserSummaryFinder() {
            @Override
            public java.util.List<com.renaser.os.users.api.UserSummary> aprendicesActivos() {
                // Ninguna de estas pruebas usa el padron: el ranking es su unico consumidor (D-130).
                return java.util.List.of();
            }

        @Override
        public Optional<UserSummary> findById(UserId id) {
            return Optional.ofNullable(usuarios.get(id));
        }

        @Override
        public Map<UserId, UserSummary> findByIds(java.util.Collection<UserId> ids) {
            Map<UserId, UserSummary> encontrados = new HashMap<>();
            ids.forEach(id -> {
                UserSummary perfil = usuarios.get(id);
                if (perfil != null) {
                    encontrados.put(id, perfil);
                }
            });
            return encontrados;
        }
            @Override
            public java.util.Optional<UserSummary> findByEmail(String email) {
                return java.util.Optional.empty();
            }

    };

    private final ParticipacionProgramaFinder buscaParticipacion = new ParticipacionProgramaFinder() {
        @Override
        public Optional<ParticipacionPrograma> deParticipante(UserId participanteId) {
            return Optional.of(new ParticipacionPrograma(participanteId, mentorInscrito,
                    mentorInscrito ? 12 : 0, null, ZoneId.of("America/Lima"), FasePrograma.PHASE_1_REBIRTH,
                    null, null, rolDelActor, actorSuspendido, mentorInscrito));
        }

        @Override
        public List<UserId> miembrosActivosDeCelula(UUID celulaId) {
            return List.of();
        }

        @Override
        public List<UserId> miembrosDeCelula(UUID celulaId) {
            return List.of();
        }

        @Override
        public List<UserId> usuariosActivosConRol(Set<UserRole> roles) {
            return List.of();
        }

        @Override
        public List<UsuarioConDiaPrograma> usuariosActivosConDiaPrograma(Set<UserRole> roles) {
            return List.of();
        }

        @Override
        public List<UserId> participantesInscritosActivos() {
            return List.of();
        }

        @Override
        public int contarMiembrosDeCelula(UUID celulaId) {
            return 0;
        }
    };

    private AcompanamientoService servicio() {
        return servicio(CLOCK);
    }

    /**
     * El finder que se inyecta es el REAL, no un doble. La autorizacion de esta clase delega en
     * {@code AcompanamientoFinder.acompanaVigente}, asi que lo que estas pruebas tienen que
     * proteger es esa respuesta entera —periodo del grupo y zona de la cohorte incluidos—; un
     * doble de mentira podria seguir diciendo que si mucho despues de que el de verdad dijera que
     * no, que es exactamente la forma del agujero que se esta cerrando.
     */
    private AcompanamientoService servicio(Clock reloj) {
        return new AcompanamientoService(cargaAsignaciones, cargaCelulas, cargaPolitica,
                new AcompanamientoFinderService(cargaAsignaciones, cargaCelulas, cargaPolitica, new com.renaser.os.users.api.AlcanceDeFormacionPermisivo()),
                buscaParticipacion, buscaUsuarios, reloj,
                ids -> ids.stream().filter(cerradas::contains).collect(java.util.stream.Collectors.toSet()),
                new com.renaser.os.users.api.AlcanceDeFormacionPermisivo());
    }

    // ── armado ──────────────────────────────────────────────────────────────
    private void grupo(CelulaId id, String nombre) {
        celulas.put(id.value(), Celula.crear(id, nombre, COHORTE, null, AHORA));
    }

    /** V48: el mismo grupo, con el periodo que escribio el administrador. */
    private void grupoConPeriodo(CelulaId id, String nombre, LocalDate inicio, LocalDate fin) {
        celulas.put(id.value(), Celula.crear(id, nombre, COHORTE, null, new PeriodoGrupo(inicio, fin), AHORA));
    }

    /** Le da a la cohorte una politica propia con una zona distinta de America/Lima. */
    private void zonaDeLaCohorte(String zona) {
        politicas.put(COHORTE, PoliticaMentoria.rehydrate(COHORTE, PoliticaMentoria.CAPACIDAD_POR_DEFECTO,
                CadenciaRotacion.MENSUAL, zona, PoliticaMentoria.DIA_TRASLADO_POR_DEFECTO,
                PoliticaMentoria.DIAS_SIN_ACTIVIDAD_POR_DEFECTO, null, 1));
    }

    private void persona(UserId id, String nombre) {
        usuarios.put(id, new UserSummary(id, nombre, null, UserRole.TRAINEE, UserStatus.ACTIVE));
    }

    private AsignacionCelula asignar(CelulaId celula, UserId usuario, FuncionAcompanamiento funcion,
                                      Instant desde, Instant hasta) {
        AsignacionCelula a = AsignacionCelula.abrir(AsignacionId.of(UUID.randomUUID()), celula, usuario, funcion,
                desde, MotivoAsignacion.ADMINISTRATIVO, null, UUID.randomUUID().toString());
        if (funcion != FuncionAcompanamiento.APRENDIZ) {
            // Quien acompaña tiene cuenta, y activa salvo que la prueba diga otra cosa (E-258).
            usuarios.putIfAbsent(usuario, new UserSummary(usuario, "Acompanante", null, UserRole.MENTOR,
                    UserStatus.ACTIVE));
        }
        if (hasta != null) {
            a.cerrar(hasta, MotivoAsignacion.ROTACION);
        }
        asignaciones.add(a);
        return a;
    }

    private void escenarioBase() {
        grupo(MI_GRUPO, "Grupo Amanecer");
        grupo(GRUPO_AJENO, "Grupo Ajeno");
        persona(ANA, "Ana Perez");
        persona(LUIS, "Luis Gomez");
        persona(AJENO, "Persona Ajena");
        asignar(MI_GRUPO, MENTOR, FuncionAcompanamiento.MENTOR, AHORA.minusSeconds(86_400), null);
        asignar(MI_GRUPO, ANA, FuncionAcompanamiento.APRENDIZ, AHORA.minusSeconds(86_400), null);
        asignar(MI_GRUPO, LUIS, FuncionAcompanamiento.APRENDIZ, AHORA.minusSeconds(86_400), null);
        asignar(GRUPO_AJENO, AJENO, FuncionAcompanamiento.APRENDIZ, AHORA.minusSeconds(86_400), null);
    }

    // ── pruebas ─────────────────────────────────────────────────────────────
    @Test
    @DisplayName("el mentor ve su grupo, con cobertura y cantidad de aprendices")
    void contextoDelMentor() {
        escenarioBase();

        ContextoAcompanamiento contexto = servicio().contexto(MENTOR);

        assertThat(contexto.puedeAcompanar()).isTrue();
        assertThat(contexto.asignaciones()).hasSize(1);
        assertThat(contexto.asignaciones().getFirst().grupoNombre()).isEqualTo("Grupo Amanecer");
        assertThat(contexto.asignaciones().getFirst().aprendices()).isEqualTo(2);
        assertThat(contexto.asignaciones().getFirst().cobertura().name()).isEqualTo("CON_MENTOR");
        assertThat(contexto.asignaciones().getFirst().cupo()).isEqualTo(10);
    }

    @Test
    @DisplayName("acompañar no exige cursar: sin programa personal el contexto igual responde (D-07)")
    void acompanarSinProgramaPersonal() {
        escenarioBase();
        mentorInscrito = false;

        ContextoAcompanamiento contexto = servicio().contexto(MENTOR);

        assertThat(contexto.participaEnPrograma()).isFalse();
        // null, no 0: "no participa" no es "va por el dia cero".
        assertThat(contexto.diaDePrograma()).isNull();
        assertThat(contexto.puedeAcompanar()).isTrue();
    }

    @Test
    @DisplayName("para el mentor el programa NO es obligatorio, y puede iniciarlo si quiere (D-07)")
    void capacidadesDelMentorSinPrograma() {
        escenarioBase();
        mentorInscrito = false;

        var capacidades = servicio().contexto(MENTOR).capacidades();

        // Es lo que le permite al cliente dejarlo pasar sin onboarding: si lo dedujera solo,
        // le mostraria un bloqueo que no le corresponde.
        assertThat(capacidades.programaObligatorio()).isFalse();
        assertThat(capacidades.puedeActivarPrograma()).isTrue();
        assertThat(capacidades.acompanar()).isTrue();
    }

    @Test
    @DisplayName("un mentor que ya activo su programa no puede volver a activarlo")
    void capacidadesDelMentorQueYaCursa() {
        escenarioBase();
        mentorInscrito = true;

        var capacidades = servicio().contexto(MENTOR).capacidades();

        assertThat(capacidades.puedeActivarPrograma()).isFalse();
        assertThat(capacidades.programaObligatorio()).isFalse();
    }

    /**
     * D-278: la capacidad de descargar el podio sale de la matriz ESTRICTA de {@code Permission.EXPORT_RANKING},
     * no de un {@code can()} libre. MENTOR y TRAINEE_GUIDE son los roles cuya matriz general falla abierta (A-1): si
     * alguien cambiara esta linea por {@code rol.can(...)} sin la excepcion de {@code UserRole}, el mentor veria
     * el boton y esta prueba se pondria roja.
     */
    @org.junit.jupiter.params.ParameterizedTest(name = "{0} puede descargar el podio: {1}")
    @org.junit.jupiter.params.provider.CsvSource({"MENTOR_LEAD,true", "ADMIN,true", "ALCHEMIST,true",
            "IT_SUPPORT,true", "MENTOR,false", "TRAINEE_GUIDE,false", "TRAINEE,false"})
    void descargarElPodioSoloLoPuedenCuatroRoles(UserRole rol, boolean puede) {
        escenarioBase();
        rolDelActor = rol;

        var capacidades = servicio().contexto(MENTOR).capacidades();

        assertThat(capacidades.exportarRanking()).isEqualTo(puede);
    }

    @org.junit.jupiter.params.ParameterizedTest(name = "{0} suspendido no descarga el podio")
    @org.junit.jupiter.params.provider.EnumSource(value = UserRole.class, names = {"MENTOR_LEAD", "ADMIN", "ALCHEMIST", "IT_SUPPORT"})
    void suspendidoNoDescargaElPodio(UserRole rol) {
        escenarioBase();
        rolDelActor = rol;
        actorSuspendido = true;

        assertThat(servicio().contexto(MENTOR).capacidades().exportarRanking()).isFalse();
    }

    @Test
    @DisplayName("el aprendiz no acompaña nada: su pertenencia no lo convierte en mentor")
    void aprendizNoAcompana() {
        escenarioBase();

        ContextoAcompanamiento contexto = servicio().contexto(ANA);

        assertThat(contexto.puedeAcompanar()).isFalse();
        assertThat(contexto.asignaciones()).isEmpty();
    }

    @Test
    @DisplayName("el mentor lee el roster de SU grupo")
    void rosterDelGrupoPropio() {
        escenarioBase();

        PaginaAprendices pagina = servicio().aprendices(new ConsultaAprendices(MENTOR, MI_GRUPO.value(), null, 25));

        assertThat(pagina.total()).isEqualTo(2);
        assertThat(pagina.aprendices()).extracting("nombre").containsExactly("Ana Perez", "Luis Gomez");
        assertThat(pagina.siguienteCursor()).isNull();
    }

    @Test
    @DisplayName("D-243: un aprendiz que cerró su cuenta para eliminarla no aparece en el roster ni cuenta en el total")
    void rosterSinCuentasCerradas() {
        escenarioBase();
        cerradas.add(LUIS);

        PaginaAprendices pagina = servicio().aprendices(new ConsultaAprendices(MENTOR, MI_GRUPO.value(), null, 25));

        assertThat(pagina.total()).isEqualTo(1);
        assertThat(pagina.aprendices()).extracting("nombre").containsExactly("Ana Perez");
    }

    @Test
    @DisplayName("manipular el groupId no devuelve ni un nombre de otro grupo (V12)")
    void grupoAjenoNoSeFiltra() {
        escenarioBase();

        assertThatThrownBy(() -> servicio().aprendices(
                new ConsultaAprendices(MENTOR, GRUPO_AJENO.value(), null, 25)))
                .isInstanceOf(NotAuthorizedException.class);
    }

    @Test
    @DisplayName("un grupo inexistente responde igual que uno ajeno: no confirma que exista")
    void grupoInexistenteNoSeDistingue() {
        escenarioBase();

        assertThatThrownBy(() -> servicio().aprendices(
                new ConsultaAprendices(MENTOR, UUID.randomUUID(), null, 25)))
                .isInstanceOf(NotAuthorizedException.class);
    }

    @Test
    @DisplayName("el exmentor con asignacion cerrada no lee el roster aunque su token siga vivo (V11)")
    void exmentorNoLee() {
        escenarioBase();
        asignar(MI_GRUPO, EXMENTOR, FuncionAcompanamiento.MENTOR,
                AHORA.minusSeconds(2_592_000), AHORA.minusSeconds(86_400));

        assertThatThrownBy(() -> servicio().aprendices(
                new ConsultaAprendices(EXMENTOR, MI_GRUPO.value(), null, 25)))
                .isInstanceOf(NotAuthorizedException.class);

        // Y su contexto ya no lista el grupo.
        assertThat(servicio().contexto(EXMENTOR).asignaciones()).isEmpty();
    }

    @Test
    @DisplayName("E-258: un mentor SUSPENDIDO con la asignacion abierta no lee el roster (403)")
    void mentorSuspendidoNoLee() {
        escenarioBase();
        usuarios.put(MENTOR, new UserSummary(MENTOR, "Mentor", null, UserRole.MENTOR, UserStatus.SUSPENDED));

        assertThatThrownBy(() -> servicio().aprendices(
                new ConsultaAprendices(MENTOR, MI_GRUPO.value(), null, 25)))
                .isInstanceOf(NotAuthorizedException.class)
                .hasMessageContaining("suspendida");
    }

    // ── el periodo del GRUPO, no solo el de la asignacion ───────────────────
    // Cerrar el periodo de un grupo NO cierra sus filas de `asignaciones_celula`: ningun camino
    // del repositorio las cierra por el paso del tiempo (lo unico que ocurre al vencer es un aviso
    // al administrador), y el camino vigente para darle grupo nuevo a un mentor tampoco cierra el
    // anterior (D-141). Asi que "grupo vencido + asignacion todavia abierta" no es un estado raro:
    // es el estado normal apenas termina una cohorte, y la revocacion tiene que hacerla la lectura.

    @Test
    @DisplayName("grupo con el periodo vencido: el exmentor NO lee el roster aunque su asignacion siga abierta")
    void grupoVencidoNoSeLee() {
        grupoConPeriodo(MI_GRUPO, "Grupo Amanecer", LocalDate.of(2026, 8, 1), LocalDate.of(2026, 9, 8));
        persona(ANA, "Ana Perez");
        // Nadie la cerro: es lo que pasa cuando un periodo simplemente vence.
        asignar(MI_GRUPO, MENTOR, FuncionAcompanamiento.MENTOR, AHORA.minusSeconds(2_592_000), null);
        asignar(MI_GRUPO, ANA, FuncionAcompanamiento.APRENDIZ, AHORA.minusSeconds(2_592_000), null);

        assertThatThrownBy(() -> servicio().aprendices(
                new ConsultaAprendices(MENTOR, MI_GRUPO.value(), null, 25)))
                .isInstanceOf(NotAuthorizedException.class);
    }

    @Test
    @DisplayName("grupo PROGRAMADO: existir no es estar corriendo, tampoco devuelve el padron")
    void grupoProgramadoNoSeLee() {
        grupoConPeriodo(MI_GRUPO, "Grupo de Octubre", LocalDate.of(2026, 9, 10), LocalDate.of(2026, 10, 9));
        persona(ANA, "Ana Perez");
        asignar(MI_GRUPO, MENTOR, FuncionAcompanamiento.MENTOR, AHORA.minusSeconds(86_400), null);
        asignar(MI_GRUPO, ANA, FuncionAcompanamiento.APRENDIZ, AHORA.minusSeconds(86_400), null);

        assertThatThrownBy(() -> servicio().aprendices(
                new ConsultaAprendices(MENTOR, MI_GRUPO.value(), null, 25)))
                .isInstanceOf(NotAuthorizedException.class);
    }

    @Test
    @DisplayName("el periodo vencido cierra la lectura a TODA funcion de acompanamiento, no solo a MENTOR")
    void grupoVencidoTampocoLoLeeSoporte() {
        grupoConPeriodo(MI_GRUPO, "Grupo Amanecer", LocalDate.of(2026, 8, 1), LocalDate.of(2026, 9, 8));
        persona(ANA, "Ana Perez");
        UserId soporte = UserId.of(UUID.randomUUID());
        asignar(MI_GRUPO, soporte, FuncionAcompanamiento.SOPORTE, AHORA.minusSeconds(2_592_000), null);
        asignar(MI_GRUPO, ANA, FuncionAcompanamiento.APRENDIZ, AHORA.minusSeconds(2_592_000), null);

        assertThatThrownBy(() -> servicio().aprendices(
                new ConsultaAprendices(soporte, MI_GRUPO.value(), null, 25)))
                .isInstanceOf(NotAuthorizedException.class);
    }

    @Test
    @DisplayName("el ULTIMO dia del periodo es un dia de grupo entero: ahi el roster todavia responde")
    void grupoEnSuUltimoDiaSiSeLee() {
        // El contrapeso de los tres de arriba: el arreglo revoca al vencer, no un dia antes.
        // `PeriodoGrupo` es cerrado en los dos extremos justo por esto.
        grupoConPeriodo(MI_GRUPO, "Grupo Amanecer", LocalDate.of(2026, 8, 1), LocalDate.of(2026, 9, 9));
        persona(ANA, "Ana Perez");
        asignar(MI_GRUPO, MENTOR, FuncionAcompanamiento.MENTOR, AHORA.minusSeconds(2_592_000), null);
        asignar(MI_GRUPO, ANA, FuncionAcompanamiento.APRENDIZ, AHORA.minusSeconds(2_592_000), null);

        PaginaAprendices pagina = servicio().aprendices(new ConsultaAprendices(MENTOR, MI_GRUPO.value(), null, 25));

        assertThat(pagina.total()).isEqualTo(1);
    }

    // ── el dia lo pone la cohorte, no el servidor ni America/Lima ───────────
    // Las dos de abajo son el motivo por el que el guard DELEGA en el finder en vez de copiarle la
    // condicion: el finder resuelve el dia del grupo con la zona de la politica de SU cohorte.
    // Un arreglo que comparara contra `PoliticaMentoria.ZONA_POR_DEFECTO` daria el dia equivocado
    // en la franja horaria en que las dos zonas no coinciden — cerraria el hueco unas horas y lo
    // dejaria abierto otras, que es peor que no arreglarlo porque parece arreglado.

    @Test
    @DisplayName("borde de zona: con la cohorte en Tokio el grupo ya vencio, aunque en Lima sea el ultimo dia")
    void bordeDeZonaCierraConLaZonaDeLaCohorte() {
        // 2026-09-09T15:00Z son las 10:00 del 9 en Lima, pero ya la medianoche del 10 en Tokio.
        zonaDeLaCohorte("Asia/Tokyo");
        grupoConPeriodo(MI_GRUPO, "Grupo Amanecer", LocalDate.of(2026, 8, 1), LocalDate.of(2026, 9, 9));
        persona(ANA, "Ana Perez");
        asignar(MI_GRUPO, MENTOR, FuncionAcompanamiento.MENTOR, AHORA.minusSeconds(2_592_000), null);
        asignar(MI_GRUPO, ANA, FuncionAcompanamiento.APRENDIZ, AHORA.minusSeconds(2_592_000), null);

        assertThatThrownBy(() -> servicio().aprendices(
                new ConsultaAprendices(MENTOR, MI_GRUPO.value(), null, 25)))
                .isInstanceOf(NotAuthorizedException.class);
    }

    @Test
    @DisplayName("borde de zona al reves: con la cohorte en Tokio el grupo YA arranco, aunque en Lima sea la vispera")
    void bordeDeZonaAbreConLaZonaDeLaCohorte() {
        // 2026-09-09T02:00Z son las 21:00 del 8 en Lima, pero las 11:00 del 9 en Tokio. Mirar la
        // zona equivocada aca no concede de mas: NIEGA de mas, y le apaga el grupo a un mentor
        // cuyo grupo esta corriendo. El borde tiene que fallar para los dos lados o no esta fijo.
        Instant vispera = Instant.parse("2026-09-09T02:00:00Z");
        zonaDeLaCohorte("Asia/Tokyo");
        grupoConPeriodo(MI_GRUPO, "Grupo Amanecer", LocalDate.of(2026, 9, 9), LocalDate.of(2026, 10, 9));
        persona(ANA, "Ana Perez");
        asignar(MI_GRUPO, MENTOR, FuncionAcompanamiento.MENTOR, vispera.minusSeconds(86_400), null);
        asignar(MI_GRUPO, ANA, FuncionAcompanamiento.APRENDIZ, vispera.minusSeconds(86_400), null);

        PaginaAprendices pagina = servicio(FixedClock.at(vispera)).aprendices(
                new ConsultaAprendices(MENTOR, MI_GRUPO.value(), null, 25));

        assertThat(pagina.total()).isEqualTo(1);
    }

    @Test
    @DisplayName("un grupo sin mentor sigue siendo un grupo: soporte cubre y el roster responde")
    void grupoCubiertoPorSoporte() {
        grupo(MI_GRUPO, "Grupo Sin Mentor");
        persona(ANA, "Ana Perez");
        UserId soporte = UserId.of(UUID.randomUUID());
        asignar(MI_GRUPO, soporte, FuncionAcompanamiento.SOPORTE, AHORA.minusSeconds(86_400), null);
        asignar(MI_GRUPO, ANA, FuncionAcompanamiento.APRENDIZ, AHORA.minusSeconds(86_400), null);

        PaginaAprendices pagina = servicio().aprendices(new ConsultaAprendices(soporte, MI_GRUPO.value(), null, 25));

        assertThat(pagina.cobertura()).isEqualTo("SOPORTE");
        assertThat(pagina.total()).isEqualTo(1);
    }

    @Test
    @DisplayName("la paginacion no repite ni saltea entre paginas")
    void paginacionEstable() {
        grupo(MI_GRUPO, "Grupo Amanecer");
        asignar(MI_GRUPO, MENTOR, FuncionAcompanamiento.MENTOR, AHORA.minusSeconds(86_400), null);
        for (int i = 0; i < 5; i++) {
            UserId alumno = UserId.of(UUID.randomUUID());
            persona(alumno, "Alumno " + i);
            asignar(MI_GRUPO, alumno, FuncionAcompanamiento.APRENDIZ, AHORA.minusSeconds(86_400), null);
        }

        PaginaAprendices primera = servicio().aprendices(new ConsultaAprendices(MENTOR, MI_GRUPO.value(), null, 2));
        assertThat(primera.aprendices()).hasSize(2);
        assertThat(primera.siguienteCursor()).isNotNull();

        PaginaAprendices segunda = servicio().aprendices(
                new ConsultaAprendices(MENTOR, MI_GRUPO.value(), primera.siguienteCursor(), 2));
        assertThat(segunda.aprendices()).hasSize(2);
        assertThat(segunda.aprendices()).doesNotContainAnyElementsOf(primera.aprendices());

        PaginaAprendices tercera = servicio().aprendices(
                new ConsultaAprendices(MENTOR, MI_GRUPO.value(), segunda.siguienteCursor(), 2));
        assertThat(tercera.aprendices()).hasSize(1);
        assertThat(tercera.siguienteCursor()).isNull();
    }

    // ── D-173: quienes acompañan de persona a persona ────────────────────────
    private AcompanamientoFinderService finder() {
        return new AcompanamientoFinderService(cargaAsignaciones, cargaCelulas, cargaPolitica, new com.renaser.os.users.api.AlcanceDeFormacionPermisivo());
    }

    @Test
    @DisplayName("acompañantes vigentes: el mentor y los guías; ni el staff de soporte, ni aprendices, ni el exmentor")
    void acompanantesVigentesSonMentorYGuias() {
        escenarioBase();
        UserId guia = UserId.of(UUID.randomUUID());
        UserId staff = UserId.of(UUID.randomUUID());
        asignar(MI_GRUPO, guia, FuncionAcompanamiento.GUIA, AHORA.minusSeconds(86_400), null);
        asignar(MI_GRUPO, staff, FuncionAcompanamiento.SOPORTE, AHORA.minusSeconds(86_400), null);
        asignar(MI_GRUPO, EXMENTOR, FuncionAcompanamiento.MENTOR, AHORA.minusSeconds(172_800), AHORA.minusSeconds(86_400));

        assertThat(finder().acompanantesVigentes(MI_GRUPO.value(), AHORA)).containsExactlyInAnyOrder(MENTOR, guia);
    }

    @Test
    @DisplayName("spec 057 FR-020: los tramos del acompañante incluyen los de guía; tramosDeMentor sigue devolviendo solo los de mentor")
    void tramosDelAcompananteIncluyenALaGuia() { // spec 057 FR-020
        escenarioBase();
        UserId guia = UserId.of(UUID.randomUUID());
        asignar(MI_GRUPO, guia, FuncionAcompanamiento.GUIA, AHORA.minusSeconds(172_800), AHORA.minusSeconds(86_400));
        asignar(GRUPO_AJENO, guia, FuncionAcompanamiento.SOPORTE, AHORA.minusSeconds(172_800), null);
        asignar(GRUPO_AJENO, guia, FuncionAcompanamiento.APRENDIZ, AHORA.minusSeconds(172_800), null);

        assertThat(finder().tramosDeAcompanante(guia, Instant.EPOCH, null)).extracting(t -> t.grupoId()).containsExactly(MI_GRUPO.value());
        assertThat(finder().tramosDeMentor(guia, Instant.EPOCH, null)).as("tramosDeMentor no cambia").isEmpty();
        assertThat(finder().tramosDeAcompanante(MENTOR, Instant.EPOCH, null)).extracting(t -> t.grupoId()).containsExactly(MI_GRUPO.value());
    }

    @Test
    @DisplayName("spec 057: el fin del grupo ya terminado sale solo si el periodo ya venció en el día de su cohorte")
    void finDelGrupoYaTerminado() { // spec 057 FR-020
        grupoConPeriodo(MI_GRUPO, "Grupo Viejo", LocalDate.of(2026, 7, 1), LocalDate.of(2026, 7, 31));
        grupoConPeriodo(GRUPO_AJENO, "Grupo en curso", LocalDate.of(2020, 1, 1), LocalDate.of(2099, 1, 1));

        assertThat(finder().finDelGrupoYaTerminado(MI_GRUPO.value(), AHORA)).contains(LocalDate.of(2026, 7, 31));
        assertThat(finder().finDelGrupoYaTerminado(GRUPO_AJENO.value(), AHORA)).isEmpty();
    }

    @Test
    @DisplayName("un grupo que ya cerró no tiene acompañantes vigentes")
    void grupoCerradoNoTieneAcompanantes() {
        grupoConPeriodo(MI_GRUPO, "Grupo Viejo", LocalDate.of(2026, 7, 1), LocalDate.of(2026, 7, 31));
        asignar(MI_GRUPO, MENTOR, FuncionAcompanamiento.MENTOR, AHORA.minusSeconds(86_400), null);

        assertThat(finder().acompanantesVigentes(MI_GRUPO.value(), AHORA)).isEmpty();
    }

    @Test
    @DisplayName("S-4: grupos operativos incluye la recepción y los grupos sin mentor, y deja fuera al grupo cerrado")
    void gruposOperativosNoDejaAfueraANadie() {
        escenarioBase();
        CelulaId recepcion = CelulaId.of(UUID.randomUUID());
        CelulaId sinMentor = CelulaId.of(UUID.randomUUID());
        CelulaId cerrado = CelulaId.of(UUID.randomUUID());
        celulas.put(recepcion.value(), Celula.rehydrate(recepcion,
                "Bienvenida", null, COHORTE, null, null, AHORA, AHORA,
                com.renaser.os.community.domain.model.acompanamiento.TipoCelula.RECEPCION, null));
        grupo(sinMentor, "Grupo Sin Mentor");
        grupoConPeriodo(cerrado, "Grupo Viejo", LocalDate.of(2026, 7, 1), LocalDate.of(2026, 7, 31));
        UserId nuevo = UserId.of(UUID.randomUUID());
        asignar(recepcion, nuevo, FuncionAcompanamiento.APRENDIZ, AHORA.minusSeconds(86_400), null);
        asignar(sinMentor, AJENO, FuncionAcompanamiento.APRENDIZ, AHORA.minusSeconds(86_400), null);
        asignar(cerrado, LUIS, FuncionAcompanamiento.APRENDIZ, AHORA.minusSeconds(86_400), null);

        var operativos = finder().gruposOperativos(AHORA);

        assertThat(operativos).extracting(g -> g.nombre())
                .containsExactlyInAnyOrder("Grupo Amanecer", "Grupo Ajeno", "Bienvenida", "Grupo Sin Mentor");
        var bienvenida = operativos.stream().filter(g -> g.recepcion()).findFirst().orElseThrow();
        assertThat(bienvenida.mentorId()).isNull();
        assertThat(bienvenida.aprendices()).containsExactly(nuevo);
        var amanecer = operativos.stream().filter(g -> g.nombre().equals("Grupo Amanecer")).findFirst().orElseThrow();
        assertThat(amanecer.mentorId()).isEqualTo(MENTOR);
        assertThat(amanecer.aprendices()).containsExactlyInAnyOrder(ANA, LUIS);
    }

    @Test
    @DisplayName("H-04c: los grupos operativos leen las asignaciones de TODOS los grupos en una sola lectura, no una por grupo (1 + C)")
    void gruposOperativosLeenLasAsignacionesEnUnaSolaLectura() {
        escenarioBase();
        var lecturasPorGrupo = new java.util.concurrent.atomic.AtomicInteger();
        var lecturasEnLote = new java.util.concurrent.atomic.AtomicInteger();
        LoadAsignacionesPort contador = new LoadAsignacionesPort() {
            @Override
            public List<AsignacionCelula> porUsuario(UserId usuarioId) {
                return cargaAsignaciones.porUsuario(usuarioId);
            }

            @Override
            public List<AsignacionCelula> porCelula(CelulaId celulaId) {
                lecturasPorGrupo.incrementAndGet();
                return cargaAsignaciones.porCelula(celulaId);
            }

            @Override
            public java.util.Map<CelulaId, List<AsignacionCelula>> porCelulas(java.util.Collection<CelulaId> celulaIds) {
                lecturasEnLote.incrementAndGet();
                return cargaAsignaciones.porCelulas(celulaIds);
            }

            @Override
            public Optional<AsignacionCelula> porClaveOperacion(String claveOperacion) {
                return cargaAsignaciones.porClaveOperacion(claveOperacion);
            }
        };

        var operativos = new AcompanamientoFinderService(contador, cargaCelulas, cargaPolitica,
                new com.renaser.os.users.api.AlcanceDeFormacionPermisivo()).gruposOperativos(AHORA);

        assertThat(operativos).extracting(g -> g.nombre()).containsExactlyInAnyOrder("Grupo Amanecer", "Grupo Ajeno");
        assertThat(lecturasEnLote.get()).isEqualTo(1);
        assertThat(lecturasPorGrupo.get()).isZero();
    }

    // ── D-240 ────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("E-477: el contexto del mentor no lista un grupo PROGRAMADO (antes lo listaba y el padron daba 403)")
    void contextoNoListaUnGrupoProgramado() {
        grupoConPeriodo(MI_GRUPO, "Grupo de Octubre", LocalDate.of(2026, 9, 10), LocalDate.of(2026, 10, 9));
        asignar(MI_GRUPO, MENTOR, FuncionAcompanamiento.MENTOR, AHORA.minusSeconds(86_400), null);

        assertThat(servicio().contexto(MENTOR).asignaciones()).isEmpty();
    }

    @Test
    @DisplayName("E-477: el contexto mira el dia de la cohorte: 03:00 UTC del 10/9 todavia es 9/9 en Lima")
    void contextoUsaElDiaDeLaCohorte() {
        grupoConPeriodo(MI_GRUPO, "Grupo de Octubre", LocalDate.of(2026, 9, 10), LocalDate.of(2026, 10, 9));
        asignar(MI_GRUPO, MENTOR, FuncionAcompanamiento.MENTOR, AHORA.minusSeconds(86_400), null);

        assertThat(servicio(FixedClock.at(Instant.parse("2026-09-10T03:00:00Z"))).contexto(MENTOR).asignaciones())
                .isEmpty();
        assertThat(servicio(FixedClock.at(Instant.parse("2026-09-10T06:00:00Z"))).contexto(MENTOR).asignaciones())
                .hasSize(1);
    }

    @Test
    @DisplayName("E-478: grupos regulares en curso trae al que no tiene mentor, sin la recepcion ni los cerrados")
    void gruposRegularesEnCursoConYSinMentor() {
        escenarioBase();
        CelulaId sinMentor = CelulaId.of(UUID.randomUUID());
        CelulaId cerrado = CelulaId.of(UUID.randomUUID());
        CelulaId recepcion = CelulaId.of(UUID.randomUUID());
        grupo(sinMentor, "Grupo Sin Mentor");
        grupoConPeriodo(cerrado, "Grupo Viejo", LocalDate.of(2026, 7, 1), LocalDate.of(2026, 7, 31));
        celulas.put(recepcion.value(), Celula.rehydrate(recepcion, "Bienvenida", null, COHORTE, null, null, AHORA,
                AHORA, com.renaser.os.community.domain.model.acompanamiento.TipoCelula.RECEPCION, null));

        var enCurso = finder().gruposRegularesEnCurso(AHORA);

        assertThat(enCurso).extracting(g -> g.nombre())
                .containsExactlyInAnyOrder("Grupo Amanecer", "Grupo Ajeno", "Grupo Sin Mentor");
        assertThat(enCurso.stream().filter(g -> g.nombre().equals("Grupo Sin Mentor")).findFirst().orElseThrow()
                .mentorId()).isNull();
    }

    @Test
    @DisplayName("E-478: los grupos de un mes pasado son los que corrieron ese mes, con el mentor de entonces")
    void gruposDeUnMesPasado() {
        CelulaId deAgosto = CelulaId.of(UUID.randomUUID());
        CelulaId deSetiembre = CelulaId.of(UUID.randomUUID());
        grupoConPeriodo(deAgosto, "Agosto", LocalDate.of(2026, 8, 1), LocalDate.of(2026, 8, 31));
        grupoConPeriodo(deSetiembre, "Setiembre", LocalDate.of(2026, 9, 1), LocalDate.of(2026, 9, 30));
        // El mentor de agosto dejo el grupo el 2 de setiembre; hoy (9/9) no tiene ninguno.
        asignar(deAgosto, EXMENTOR, FuncionAcompanamiento.MENTOR, Instant.parse("2026-07-20T00:00:00Z"),
                Instant.parse("2026-09-02T12:00:00Z"));
        asignar(deSetiembre, MENTOR, FuncionAcompanamiento.MENTOR, Instant.parse("2026-08-30T00:00:00Z"), null);

        var deAgostoPedido = finder().gruposRegularesEnCursoEntre(LocalDate.of(2026, 8, 1), LocalDate.of(2026, 8, 31));

        assertThat(deAgostoPedido).singleElement().satisfies(g -> {
            assertThat(g.grupoId()).isEqualTo(deAgosto.value());
            assertThat(g.mentorId()).isEqualTo(EXMENTOR);
        });
    }

    // ── D19: a quiénes acompaña hoy una persona (los tickets de mentoría de un mentor o una guía) ─────────────────────
    @Test
    @DisplayName("aprendices que acompaña: el mentor, los de su grupo y de ningún otro; no cuenta al que ya salió ni a quien solo cursa")
    void aprendicesQueAcompanaElMentor() {
        escenarioBase();
        UserId quienSalio = UserId.of(UUID.randomUUID());
        persona(quienSalio, "Salio del grupo");
        asignar(MI_GRUPO, quienSalio, FuncionAcompanamiento.APRENDIZ, AHORA.minusSeconds(172_800), AHORA.minusSeconds(86_400));

        assertThat(finder().aprendicesQueAcompana(MENTOR, AHORA)).containsExactlyInAnyOrder(ANA, LUIS);
        // un aprendiz del grupo no acompaña a nadie, ni a sus compañeros
        assertThat(finder().aprendicesQueAcompana(ANA, AHORA)).isEmpty();
        // el del grupo ajeno no ve a los del mío
        assertThat(finder().aprendicesQueAcompana(AJENO, AHORA)).isEmpty();
    }

    @Test
    @DisplayName("aprendices que acompaña: la guía y el soporte del grupo también; el exmentor ya no")
    void aprendicesQueAcompanaLaGuiaYElSoporteNoElExmentor() {
        escenarioBase();
        UserId guia = UserId.of(UUID.randomUUID());
        UserId soporte = UserId.of(UUID.randomUUID());
        asignar(MI_GRUPO, guia, FuncionAcompanamiento.GUIA, AHORA.minusSeconds(86_400), null);
        asignar(MI_GRUPO, soporte, FuncionAcompanamiento.SOPORTE, AHORA.minusSeconds(86_400), null);
        asignar(MI_GRUPO, EXMENTOR, FuncionAcompanamiento.MENTOR, AHORA.minusSeconds(172_800), AHORA.minusSeconds(86_400));

        assertThat(finder().aprendicesQueAcompana(guia, AHORA)).containsExactlyInAnyOrder(ANA, LUIS);
        assertThat(finder().aprendicesQueAcompana(soporte, AHORA)).containsExactlyInAnyOrder(ANA, LUIS);
        assertThat(finder().aprendicesQueAcompana(EXMENTOR, AHORA)).isEmpty();
    }

    @Test
    @DisplayName("aprendices que acompaña: un grupo que ya cerró o que todavía no empieza no cuenta, aunque la asignación siga abierta")
    void aprendicesQueAcompanaSoloDeGruposEnCurso() {
        CelulaId cerrado = CelulaId.of(UUID.randomUUID());
        CelulaId programado = CelulaId.of(UUID.randomUUID());
        grupoConPeriodo(cerrado, "Grupo Viejo", LocalDate.of(2026, 7, 1), LocalDate.of(2026, 7, 31));
        grupoConPeriodo(programado, "Grupo Futuro", LocalDate.of(2026, 10, 1), LocalDate.of(2026, 10, 31));
        persona(ANA, "Ana Perez");
        persona(LUIS, "Luis Gomez");
        asignar(cerrado, MENTOR, FuncionAcompanamiento.MENTOR, AHORA.minusSeconds(86_400 * 60), null);
        asignar(cerrado, ANA, FuncionAcompanamiento.APRENDIZ, AHORA.minusSeconds(86_400 * 60), null);
        asignar(programado, LUIS, FuncionAcompanamiento.APRENDIZ, AHORA.minusSeconds(86_400), null);
        UserId mentorDelFuturo = UserId.of(UUID.randomUUID());
        asignar(programado, mentorDelFuturo, FuncionAcompanamiento.MENTOR, AHORA.minusSeconds(86_400), null);

        assertThat(finder().aprendicesQueAcompana(MENTOR, AHORA)).isEmpty();
        assertThat(finder().aprendicesQueAcompana(mentorDelFuturo, AHORA)).isEmpty();
    }

    @Test
    @DisplayName("aprendices que acompaña: coincide con lo que el padrón del grupo deja abrir (la misma pregunta, no una copia)")
    void aprendicesQueAcompanaCoincideConElPadronDelGrupo() {
        escenarioBase();

        var delPadron = servicio().aprendices(new ConsultaAprendices(MENTOR, MI_GRUPO.value(), null, 25)).aprendices().stream()
                .map(a -> UserId.of(a.participanteId())).toList();

        assertThat(finder().aprendicesQueAcompana(MENTOR, AHORA)).containsExactlyInAnyOrderElementsOf(delPadron);
    }

    // ── #169: quiénes acompañan hoy a un aprendiz (la pregunta inversa; el aviso de un ticket abierto) ─────────────────
    @Test
    @DisplayName("acompañantes de un aprendiz: el mentor de su grupo y de ningún otro; el exmentor, no")
    void acompanantesDeUnAprendizSonLosVigentesDeSuGrupo() {
        escenarioBase();
        asignar(MI_GRUPO, EXMENTOR, FuncionAcompanamiento.MENTOR, AHORA.minusSeconds(172_800), AHORA.minusSeconds(86_400));

        assertThat(finder().acompanantesDe(ANA, AHORA)).containsExactly(MENTOR);
        assertThat(finder().acompanantesDe(LUIS, AHORA)).containsExactly(MENTOR);
        // el del grupo ajeno no tiene a nadie vigente, y quien solo acompaña no es acompañado
        assertThat(finder().acompanantesDe(AJENO, AHORA)).isEmpty();
        assertThat(finder().acompanantesDe(MENTOR, AHORA)).isEmpty();
    }

    @Test
    @DisplayName("acompañantes de un aprendiz: la guía también, el soporte no; quien ya salió del grupo no tiene a nadie")
    void acompanantesDeUnAprendizIncluyenALaGuiaPeroNoAlSoporte() {
        escenarioBase();
        UserId guia = UserId.of(UUID.randomUUID());
        UserId soporte = UserId.of(UUID.randomUUID());
        UserId quienSalio = UserId.of(UUID.randomUUID());
        persona(quienSalio, "Salio del grupo");
        asignar(MI_GRUPO, guia, FuncionAcompanamiento.GUIA, AHORA.minusSeconds(86_400), null);
        asignar(MI_GRUPO, soporte, FuncionAcompanamiento.SOPORTE, AHORA.minusSeconds(86_400), null);
        asignar(MI_GRUPO, quienSalio, FuncionAcompanamiento.APRENDIZ, AHORA.minusSeconds(172_800), AHORA.minusSeconds(86_400));

        assertThat(finder().acompanantesDe(ANA, AHORA)).containsExactlyInAnyOrder(MENTOR, guia);
        assertThat(finder().acompanantesDe(quienSalio, AHORA)).isEmpty();
    }

    @Test
    @DisplayName("acompañantes de un aprendiz: un grupo que ya cerró o que todavía no empieza no cuenta, aunque la asignación siga abierta")
    void acompanantesDeUnAprendizSoloEnGruposEnCurso() {
        CelulaId cerrado = CelulaId.of(UUID.randomUUID());
        grupoConPeriodo(cerrado, "Grupo Viejo", LocalDate.of(2026, 7, 1), LocalDate.of(2026, 7, 31));
        persona(ANA, "Ana Perez");
        asignar(cerrado, MENTOR, FuncionAcompanamiento.MENTOR, AHORA.minusSeconds(86_400 * 60), null);
        asignar(cerrado, ANA, FuncionAcompanamiento.APRENDIZ, AHORA.minusSeconds(86_400 * 60), null);

        assertThat(finder().acompanantesDe(ANA, AHORA)).isEmpty();
    }

    @Test
    @DisplayName("acompañantes de un aprendiz: es la inversa de «aprendices que acompaña» (la misma pregunta, no una copia)")
    void acompanantesDeUnAprendizEsLaInversaDeAprendicesQueAcompana() {
        escenarioBase();
        UserId guia = UserId.of(UUID.randomUUID());
        asignar(MI_GRUPO, guia, FuncionAcompanamiento.GUIA, AHORA.minusSeconds(86_400), null);

        for (UserId aprendiz : List.of(ANA, LUIS, AJENO)) {
            for (UserId acompanante : finder().acompanantesDe(aprendiz, AHORA)) {
                assertThat(finder().aprendicesQueAcompana(acompanante, AHORA)).contains(aprendiz);
            }
        }
        for (UserId acompanante : List.of(MENTOR, guia, AJENO, EXMENTOR)) {
            for (UserId aprendiz : finder().aprendicesQueAcompana(acompanante, AHORA)) {
                assertThat(finder().acompanantesDe(aprendiz, AHORA)).contains(acompanante);
            }
        }
    }
}
