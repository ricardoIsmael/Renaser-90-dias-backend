package com.renaser.os.community.application.services;

import com.renaser.os.community.api.AcompanamientoFinder;
import com.renaser.os.community.api.AcompanantesDelAprendizFinder;
import com.renaser.os.community.api.AprendicesDelAcompananteFinder;
import com.renaser.os.community.api.GruposDeLaPersonaFinder;
import com.renaser.os.community.api.MentorVigenteFinder;
import com.renaser.os.community.application.ports.out.acompanamiento.LoadAsignacionesPort;
import com.renaser.os.community.application.ports.out.acompanamiento.LoadPoliticaMentoriaPort;
import com.renaser.os.community.application.ports.out.celula.LoadCelulaPort;
import com.renaser.os.community.domain.model.acompanamiento.AsignacionCelula;
import com.renaser.os.community.domain.model.acompanamiento.FuncionAcompanamiento;
import com.renaser.os.community.domain.model.acompanamiento.PeriodoAsignacion;
import com.renaser.os.community.domain.model.acompanamiento.PoliticaMentoria;
import com.renaser.os.community.domain.model.celula.Celula;
import com.renaser.os.community.domain.model.celula.CelulaId;
import com.renaser.os.shared.domain.UserId;
import com.renaser.os.users.api.AlcanceDeFormacionFinder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Traduce el historial de asignaciones a records planos para los módulos de afuera.
 *
 * <p>Servicio propio y no un método más de {@code AcompanamientoService}, por el mismo criterio
 * que {@code evidence.RegistrosConEvidenciaFinderService}: es la superficie hacia otros módulos,
 * no escribe nada, y tenerla aparte deja a la vista qué expone {@code community}.
 */
@Service
class AcompanamientoFinderService implements AcompanamientoFinder, MentorVigenteFinder, AprendicesDelAcompananteFinder,
        AcompanantesDelAprendizFinder, GruposDeLaPersonaFinder {

    private final LoadAsignacionesPort loadAsignacionesPort;
    private final LoadCelulaPort loadCelulaPort;
    private final LoadPoliticaMentoriaPort loadPoliticaMentoriaPort;
    private final VigenciaDeGrupos vigencia;
    /** Spec 022: quien tiene varias formaciones acompaña solo los grupos de la que tiene activa. */
    private final AlcanceDeFormacionFinder formaciones;

    AcompanamientoFinderService(LoadAsignacionesPort loadAsignacionesPort, LoadCelulaPort loadCelulaPort,
                                 LoadPoliticaMentoriaPort loadPoliticaMentoriaPort, AlcanceDeFormacionFinder formaciones) {
        this.formaciones = formaciones;
        this.loadAsignacionesPort = loadAsignacionesPort;
        this.loadCelulaPort = loadCelulaPort;
        this.loadPoliticaMentoriaPort = loadPoliticaMentoriaPort;
        this.vigencia = new VigenciaDeGrupos(loadPoliticaMentoriaPort);
    }

    @Override
    @Transactional(readOnly = true)
    public List<TramoDeAcompanamiento> tramosDeMentor(UserId mentorId, Instant desde, Instant hasta) {
        return tramosDe(mentorId, desde, hasta, a -> a.funcion() == FuncionAcompanamiento.MENTOR);
    }

    @Override
    @Transactional(readOnly = true)
    public List<TramoDeAcompanamiento> tramosDeAcompanante(UserId acompananteId, Instant desde, Instant hasta) {
        return tramosDe(acompananteId, desde, hasta,
                a -> a.funcion() == FuncionAcompanamiento.MENTOR || a.funcion() == FuncionAcompanamiento.GUIA);
    }

    private List<TramoDeAcompanamiento> tramosDe(UserId usuarioId, Instant desde, Instant hasta,
                                                 java.util.function.Predicate<AsignacionCelula> funcion) {
        return tramosDe(loadAsignacionesPort.porUsuario(usuarioId), desde, hasta, funcion, this::nombresDe);
    }

    /**
     * Los tramos de un historial dentro de la ventana, con el nombre de cada grupo. Los nombres salen de UNA lectura de los grupos
     * de esos tramos ({@code nombres}), no de un {@code porId} por tramo (plan de escala, foco 3a/3b).
     */
    static List<TramoDeAcompanamiento> tramosDe(List<AsignacionCelula> historial, Instant desde, Instant hasta,
                                                java.util.function.Predicate<AsignacionCelula> funcion,
                                                java.util.function.Function<Collection<CelulaId>, Map<CelulaId, Celula>> nombres) {
        PeriodoAsignacion ventana = ventana(desde, hasta);
        record Tramo(AsignacionCelula asignacion, PeriodoAsignacion periodo) {
        }
        List<Tramo> tramos = historial.stream()
                .filter(funcion)
                .flatMap(a -> a.periodo().interseccionCon(ventana).stream().map(periodo -> new Tramo(a, periodo)))
                .toList();
        if (tramos.isEmpty()) {
            return List.of();
        }
        Map<CelulaId, Celula> grupos = nombres.apply(tramos.stream().map(t -> t.asignacion().celulaId()).distinct().toList());
        return tramos.stream()
                .map(t -> new TramoDeAcompanamiento(t.asignacion().celulaId().value(),
                        java.util.Optional.ofNullable(grupos.get(t.asignacion().celulaId())).map(Celula::nombre).orElse(null),
                        t.periodo().inicio(), t.periodo().fin()))
                .toList();
    }

    private Map<CelulaId, Celula> nombresDe(Collection<CelulaId> ids) {
        return loadCelulaPort.porIds(ids);
    }

    @Override
    @Transactional(readOnly = true)
    public List<UserId> aprendicesVigentes(UUID grupoId, Instant instante) {
        return asignacionesDe(grupoId).stream()
                .filter(a -> a.funcion() == FuncionAcompanamiento.APRENDIZ)
                .filter(a -> a.vigenteEn(instante))
                .map(AsignacionCelula::usuarioId)
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<TramoDeAprendiz> tramosDeAprendices(UUID grupoId, Instant desde, Instant hasta) {
        return tramosDeAprendices(asignacionesDe(grupoId), desde, hasta);
    }

    private static List<TramoDeAprendiz> tramosDeAprendices(List<AsignacionCelula> delGrupo, Instant desde, Instant hasta) {
        PeriodoAsignacion ventana = ventana(desde, hasta);
        return delGrupo.stream()
                .filter(a -> a.funcion() == FuncionAcompanamiento.APRENDIZ)
                .flatMap(a -> a.periodo().interseccionCon(ventana).stream()
                        .map(tramo -> new TramoDeAprendiz(a.usuarioId(), tramo.inicio(), tramo.fin())))
                .toList();
    }

    /**
     * Foco 3b: los historiales de todos los mentores, los grupos que acompañaron (con sus políticas) y las asignaciones de esos grupos
     * en cuatro consultas fijas. La evaluación del padrón del líder hacía ≈ 20 por mentor. Cada respuesta usa las mismas reglas que
     * {@link #tramosDeMentor}, {@link #tramosDeAprendices} y {@link #grupo}; lo que no se leyó de antemano se pregunta como siempre.
     */
    @Override
    @Transactional(readOnly = true)
    public HistorialDeMentores historialDeMentores(Collection<UserId> mentores) {
        List<UserId> ids = new LinkedHashSet<>(mentores).stream().toList();
        Map<UserId, List<AsignacionCelula>> historiales = ids.isEmpty() ? Map.of() : loadAsignacionesPort.porUsuarios(ids);
        List<CelulaId> grupoIds = historiales.values().stream().flatMap(List::stream)
                .filter(a -> a.funcion() == FuncionAcompanamiento.MENTOR)
                .map(AsignacionCelula::celulaId)
                .distinct()
                .toList();
        Map<CelulaId, Celula> grupos = grupoIds.isEmpty() ? Map.of() : loadCelulaPort.porIds(grupoIds);
        Map<CelulaId, List<AsignacionCelula>> delGrupo = grupoIds.isEmpty() ? Map.of() : loadAsignacionesPort.porCelulas(grupoIds);
        VigenciaDeGrupos.Politicas politicas = vigencia.politicasDe(grupos.values());
        AcompanamientoFinderService deAUno = this;
        return new HistorialDeMentores() {
            @Override
            public List<TramoDeAcompanamiento> tramosDeMentor(UserId mentorId, Instant desde, Instant hasta) {
                List<AsignacionCelula> historial = historiales.get(mentorId);
                if (historial == null) {
                    return deAUno.tramosDeMentor(mentorId, desde, hasta);
                }
                // Los grupos de sus tramos de MENTOR ya se leyeron todos; el que no está, no existe (como un porId vacío).
                return tramosDe(historial, desde, hasta, a -> a.funcion() == FuncionAcompanamiento.MENTOR,
                        pedidos -> soloLosPedidos(grupos, pedidos));
            }

            @Override
            public List<TramoDeAprendiz> tramosDeAprendices(UUID grupoId, Instant desde, Instant hasta) {
                List<AsignacionCelula> asignaciones = delGrupo.get(CelulaId.of(grupoId));
                return asignaciones == null ? deAUno.tramosDeAprendices(grupoId, desde, hasta)
                        : AcompanamientoFinderService.tramosDeAprendices(asignaciones, desde, hasta);
            }

            @Override
            public Optional<GrupoBasico> grupo(UUID grupoId) {
                Celula celula = grupos.get(CelulaId.of(grupoId));
                return celula == null ? deAUno.grupo(grupoId) : Optional.of(grupoBasico(celula, politicas.de(celula.cohorteId())));
            }
        };
    }

    private static Map<CelulaId, Celula> soloLosPedidos(Map<CelulaId, Celula> leidos, Collection<CelulaId> pedidos) {
        Map<CelulaId, Celula> resultado = new java.util.LinkedHashMap<>();
        pedidos.forEach(id -> {
            Celula celula = leidos.get(id);
            if (celula != null) {
                resultado.put(id, celula);
            }
        });
        return resultado;
    }

    @Override
    @Transactional(readOnly = true)
    public List<UserId> integrantesVigentes(UUID grupoId, Instant instante) {
        if (!grupoOperativoEn(grupoId, instante)) {
            return List.of();
        }
        return asignacionesDe(grupoId).stream()
                .filter(a -> a.vigenteEn(instante))
                .map(AsignacionCelula::usuarioId)
                .distinct()
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<UserId> acompanantesVigentes(UUID grupoId, Instant instante) {
        if (!grupoOperativoEn(grupoId, instante)) {
            return List.of();
        }
        return asignacionesDe(grupoId).stream()
                .filter(a -> a.funcion() == FuncionAcompanamiento.MENTOR || a.funcion() == FuncionAcompanamiento.GUIA)
                .filter(a -> a.vigenteEn(instante))
                .map(AsignacionCelula::usuarioId)
                .distinct()
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public boolean esIntegranteVigente(UUID grupoId, UserId usuarioId, Instant instante) {
        return grupoOperativoEn(grupoId, instante)
                && asignacionesDe(grupoId).stream()
                .filter(a -> a.usuarioId().equals(usuarioId))
                .anyMatch(a -> a.vigenteEn(instante));
    }

    /**
     * {@link #esIntegranteVigente} para todos los grupos a la vez: las asignaciones vigentes salen del historial de la persona (una consulta) y
     * de cada grupo distinto se pregunta si está operativo, igual que arriba. Las asignaciones de un grupo filtradas por la persona son las mismas
     * filas que el historial de la persona filtrado por el grupo.
     */
    @Override
    @Transactional(readOnly = true)
    public Set<UUID> gruposDondeEsIntegranteVigente(UserId usuarioId, Instant instante) {
        Set<UUID> grupos = new LinkedHashSet<>();
        Set<UUID> consultados = new HashSet<>();
        for (AsignacionCelula asignacion : loadAsignacionesPort.porUsuario(usuarioId)) {
            UUID grupoId = asignacion.celulaId().value();
            if (asignacion.vigenteEn(instante) && consultados.add(grupoId) && grupoOperativoEn(grupoId, instante)) {
                grupos.add(grupoId);
            }
        }
        return grupos;
    }

    @Override
    @Transactional(readOnly = true)
    public boolean acompanaVigente(UserId actorId, UUID grupoId, Instant instante) {
        return grupoOperativoEn(grupoId, instante)
                && asignacionesDe(grupoId).stream()
                .filter(a -> a.usuarioId().equals(actorId))
                // Ser APRENDIZ del grupo no es acompanarlo.
                .filter(a -> !a.funcion().consumeCupo())
                .anyMatch(a -> a.vigenteEn(instante))
                // Spec 022: un grupo de la formación que el actor no tiene activa se responde como un grupo ajeno.
                && enLaFormacionDe(actorId, grupoId);
    }

    /**
     * Los grupos donde la persona tiene hoy una asignación que no es de aprendiz salen de SU historial (una consulta); de cada uno se
     * pregunta {@link #acompanaVigente} —la misma pregunta del padrón del grupo: en curso y en la formación activa de quien acompaña— y,
     * si la respuesta es sí, se toman sus aprendices vigentes. Así «a quién acompaña» y «qué grupo puede abrir» nunca difieren.
     */
    @Override
    @Transactional(readOnly = true)
    public Set<UserId> aprendicesQueAcompana(UserId acompanante, Instant instante) {
        Set<UserId> aprendices = new LinkedHashSet<>();
        Set<CelulaId> consultados = new HashSet<>();
        for (AsignacionCelula mia : loadAsignacionesPort.porUsuario(acompanante)) {
            // Ser APRENDIZ de un grupo no es acompañarlo, y lo que ya terminó tampoco.
            if (mia.funcion().consumeCupo() || !mia.vigenteEn(instante) || !consultados.add(mia.celulaId())) {
                continue;
            }
            UUID grupoId = mia.celulaId().value();
            if (acompanaVigente(acompanante, grupoId, instante)) {
                aprendices.addAll(aprendicesVigentes(grupoId, instante));
            }
        }
        return aprendices;
    }

    /**
     * La pregunta inversa de {@link #aprendicesQueAcompana}: los grupos donde el aprendiz es APRENDIZ hoy salen de SU historial (una
     * consulta); de cada uno se toman sus mentores y guías vigentes y a cada uno se le pregunta {@link #acompanaVigente} —la misma pregunta
     * de arriba—, de modo que «quién lo acompaña» y «a quién acompaña» nunca difieren (#169).
     */
    @Override
    @Transactional(readOnly = true)
    public Set<UserId> acompanantesDe(UserId aprendiz, Instant instante) {
        Set<UserId> acompanantes = new LinkedHashSet<>();
        Set<CelulaId> consultados = new HashSet<>();
        for (AsignacionCelula suya : loadAsignacionesPort.porUsuario(aprendiz)) {
            // Solo los grupos de los que es aprendiz HOY: haber sido mentor o guía de uno no lo vuelve su aprendiz, ni lo que ya terminó.
            if (suya.funcion() != FuncionAcompanamiento.APRENDIZ || !suya.vigenteEn(instante) || !consultados.add(suya.celulaId())) {
                continue;
            }
            UUID grupoId = suya.celulaId().value();
            for (UserId candidato : acompanantesVigentes(grupoId, instante)) {
                if (acompanaVigente(candidato, grupoId, instante)) {
                    acompanantes.add(candidato);
                }
            }
        }
        return acompanantes;
    }

    private boolean enLaFormacionDe(UserId actorId, UUID grupoId) {
        return loadCelulaPort.porId(CelulaId.of(grupoId)).map(grupo -> formaciones.de(actorId).incluye(grupo.formacion())).orElse(false);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean grupoOperativo(UUID grupoId, Instant instante) {
        return grupoOperativoEn(grupoId, instante);
    }

    /**
     * Si el grupo esta DENTRO de su periodo ese instante. Sin periodo, siempre — asi quedaron
     * todas las celulas anteriores a V48 y no se les pone fecha de muerte.
     *
     * <p><b>Por que las tres preguntas de pertenencia pasan por aca (SDD 003, ARF-18 / V17).</b>
     * Cerrar el periodo de un grupo NO cierra sus filas de {@code asignaciones_celula} —son dos
     * hechos distintos y el historial tiene que conservarse—, asi que mirar solo la asignacion
     * dejaba el chat de un grupo terminado abierto y a su exmentor leyendo la semana de sus
     * exalumnos. Poner la condicion aca y no en un job hace que la revocacion sea inmediata e
     * idempotente: no depende de que ningun barrido haya corrido, que es justo lo que el
     * requisito pide. Un grupo PROGRAMADO tampoco pasa: existir no es estar corriendo.
     *
     * <p>Lo que NO se filtra son los tramos historicos ({@code tramosDeMentor},
     * {@code tramosDeAprendices}) ni {@code aprendicesVigentes}: la evaluacion de un mes tiene que
     * poder mirar un grupo que ya cerro, o el mentor perderia la nota del mes que si acompaño.
     */
    private boolean grupoOperativoEn(UUID grupoId, Instant instante) {
        return loadCelulaPort.porId(CelulaId.of(grupoId))
                .map(celula -> vigencia.enCurso(celula, instante))
                .orElse(false);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<java.time.LocalDate> finDelGrupoYaTerminado(UUID grupoId, Instant instante) {
        return loadCelulaPort.porId(CelulaId.of(grupoId))
                .filter(celula -> celula.vencidoEn(vigencia.hoyDe(celula, instante)))
                .map(celula -> celula.periodo().fin());
    }

    @Override
    @Transactional(readOnly = true)
    public boolean esGrupoDeRecepcion(UUID grupoId) {
        return loadCelulaPort.porId(CelulaId.of(grupoId)).map(Celula::esRecepcion).orElse(false);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<GrupoBasico> grupo(UUID grupoId) {
        return loadCelulaPort.porId(CelulaId.of(grupoId)).map(celula -> grupoBasico(celula,
                loadPoliticaMentoriaPort.porCohorte(celula.cohorteId())
                        .orElseGet(() -> PoliticaMentoria.porDefecto(celula.cohorteId()))));
    }

    private static GrupoBasico grupoBasico(Celula celula, PoliticaMentoria politica) {
        return new GrupoBasico(celula.id().value(), celula.nombre(), celula.cohorteId().value(), politica.zonaHoraria());
    }

    /*
     * Plan de escala, foco 3a (A-4): los cuatro recorridos de grupos de abajo leen los grupos, las políticas de sus cohortes y las
     * asignaciones de todos ellos en tres consultas fijas, como ya hacía gruposOperativos (H-04c). Antes, cada grupo leía su
     * política dos veces y sus asignaciones una: 1 + 3·C. Las reglas y el orden (el de todas()) son los mismos.
     */
    @Override
    @Transactional(readOnly = true)
    public List<GrupoAcompanado> gruposConMentorVigente(Instant instante) {
        List<Celula> todas = loadCelulaPort.todas();
        VigenciaDeGrupos.Politicas politicas = vigencia.politicasDe(todas);
        // Un grupo fuera de su periodo no genera avisos de inactividad: no esta corriendo.
        List<Celula> enCurso = todas.stream()
                .filter(celula -> !celula.esRecepcion())
                .filter(celula -> politicas.enCurso(celula, instante))
                .toList();
        Map<CelulaId, List<AsignacionCelula>> asignaciones = asignacionesDe(enCurso);
        List<GrupoAcompanado> acompanados = new java.util.ArrayList<>();
        for (Celula celula : enCurso) {
            PoliticaMentoria politica = politicas.de(celula.cohorteId());
            asignaciones.getOrDefault(celula.id(), List.of()).stream()
                    .filter(a -> a.funcion() == FuncionAcompanamiento.MENTOR)
                    .filter(a -> a.vigenteEn(instante))
                    .findFirst()
                    .ifPresent(mentor -> acompanados.add(new GrupoAcompanado(celula.id().value(), celula.nombre(),
                            mentor.usuarioId(), celula.cohorteId().value(), politica.zonaHoraria(),
                            politica.diasSinActividadAlerta(), celula.formacion())));
        }
        return acompanados;
    }

    @Override
    @Transactional(readOnly = true)
    public List<GrupoAcompanado> gruposRegularesEnCurso(Instant instante) {
        List<Celula> todas = loadCelulaPort.todas();
        VigenciaDeGrupos.Politicas politicas = vigencia.politicasDe(todas);
        List<Celula> regulares = todas.stream()
                .filter(celula -> !celula.esRecepcion() && politicas.enCurso(celula, instante))
                .toList();
        Map<CelulaId, List<AsignacionCelula>> asignaciones = asignacionesDe(regulares);
        List<GrupoAcompanado> enCurso = new ArrayList<>();
        for (Celula celula : regulares) {
            enCurso.add(aGrupoAcompanado(celula, mentorVigenteEn(asignaciones.getOrDefault(celula.id(), List.of()), instante),
                    politicas.de(celula.cohorteId())));
        }
        return enCurso;
    }

    @Override
    @Transactional(readOnly = true)
    public List<GrupoAcompanado> gruposRegularesEnCursoEntre(LocalDate desde, LocalDate hasta) {
        List<Celula> delPeriodoLeidas = loadCelulaPort.todas().stream()
                .filter(celula -> !celula.esRecepcion() && celula.enCursoAlgunDiaEntre(desde, hasta))
                .toList();
        VigenciaDeGrupos.Politicas politicas = vigencia.politicasDe(delPeriodoLeidas);
        Map<CelulaId, List<AsignacionCelula>> asignaciones = asignacionesDe(delPeriodoLeidas);
        List<GrupoAcompanado> delPeriodo = new ArrayList<>();
        for (Celula celula : delPeriodoLeidas) {
            PoliticaMentoria politica = politicas.de(celula.cohorteId());
            delPeriodo.add(aGrupoAcompanado(celula, mentorDelPeriodo(asignaciones.getOrDefault(celula.id(), List.of()),
                    ZoneId.of(politica.zonaHoraria()), desde, hasta), politica));
        }
        return delPeriodo;
    }

    /**
     * El mentor que acompaño al grupo en esos dias: de los tramos de MENTOR que tocan la ventana, el
     * que empezo ultimo. Si hubo relevo a mitad del mes, el ranking nombra a quien lo cerro.
     */
    private static UserId mentorDelPeriodo(List<AsignacionCelula> delGrupo, ZoneId zona, LocalDate desde, LocalDate hasta) {
        PeriodoAsignacion ventana = PeriodoAsignacion.cerrado(desde.atStartOfDay(zona).toInstant(),
                hasta.plusDays(1).atStartOfDay(zona).toInstant());
        return delGrupo.stream()
                .filter(a -> a.funcion() == FuncionAcompanamiento.MENTOR)
                .filter(a -> a.periodo().solapaCon(ventana))
                .max(Comparator.comparing(a -> a.periodo().inicio()))
                .map(AsignacionCelula::usuarioId)
                .orElse(null);
    }

    private static GrupoAcompanado aGrupoAcompanado(Celula celula, UserId mentorId, PoliticaMentoria politica) {
        return new GrupoAcompanado(celula.id().value(), celula.nombre(), mentorId, celula.cohorteId().value(),
                politica.zonaHoraria(), politica.diasSinActividadAlerta(), celula.formacion());
    }

    @Override
    @Transactional(readOnly = true)
    public List<GrupoConAprendices> gruposOperativos(Instant instante) {
        List<Celula> enCurso = loadCelulaPort.todas().stream().filter(celula -> vigencia.enCurso(celula, instante)).toList();
        // H-04c: las asignaciones de todos los grupos en UNA consulta, no una por grupo (1 + C).
        Map<CelulaId, List<AsignacionCelula>> asignaciones = loadAsignacionesPort.porCelulas(enCurso.stream().map(Celula::id).toList());
        List<GrupoConAprendices> operativos = new java.util.ArrayList<>();
        for (Celula celula : enCurso) {
            List<AsignacionCelula> vigentes = asignaciones.getOrDefault(celula.id(), List.of()).stream()
                    .filter(a -> a.vigenteEn(instante))
                    .toList();
            UserId mentor = vigentes.stream()
                    .filter(a -> a.funcion() == FuncionAcompanamiento.MENTOR)
                    .map(AsignacionCelula::usuarioId)
                    .findFirst()
                    .orElse(null);
            List<UserId> aprendices = vigentes.stream()
                    .filter(a -> a.funcion() == FuncionAcompanamiento.APRENDIZ)
                    .map(AsignacionCelula::usuarioId)
                    .distinct()
                    .toList();
            operativos.add(new GrupoConAprendices(celula.id().value(), celula.nombre(), celula.esRecepcion(),
                    mentor, aprendices, celula.formacion()));
        }
        return operativos;
    }

    /**
     * D-221: el nombre del chat de cada grupo sale de su mentor vigente. No filtra por grupo operativo:
     * un grupo cerrado conserva el nombre con su mentor mientras la asignación siga abierta, y el acceso
     * a ese chat ya lo corta la pertenencia vigente, no el nombre.
     */
    @Override
    @Transactional(readOnly = true)
    public List<GrupoConSuMentor> deLosGrupos(Collection<UUID> grupoIds, Instant instante) {
        // Foco 3a: los grupos y sus asignaciones en dos consultas, no dos por grupo (2·G).
        Map<CelulaId, Celula> grupos = loadCelulaPort.porIds(new LinkedHashSet<>(grupoIds).stream().map(CelulaId::of).toList());
        Map<CelulaId, List<AsignacionCelula>> asignaciones = asignacionesDe(grupos.values());
        List<GrupoConSuMentor> resultado = new ArrayList<>();
        for (UUID grupoId : new LinkedHashSet<>(grupoIds)) {
            Celula celula = grupos.get(CelulaId.of(grupoId));
            if (celula != null) {
                resultado.add(new GrupoConSuMentor(grupoId, celula.nombre(),
                        mentorVigenteEn(asignaciones.getOrDefault(celula.id(), List.of()), instante), celula.formacion()));
            }
        }
        return resultado;
    }

    /**
     * {@link #aprendicesVigentes} de varios grupos con UNA lectura de asignaciones (foco 3a): el padrón del líder la pedía grupo por
     * grupo. Cada lista es la misma, en el mismo orden; un grupo sin aprendices aparece con la lista vacía.
     */
    @Override
    @Transactional(readOnly = true)
    public Map<UUID, List<UserId>> aprendicesVigentesDe(Collection<UUID> grupoIds, Instant instante) {
        List<CelulaId> ids = new LinkedHashSet<>(grupoIds).stream().map(CelulaId::of).toList();
        Map<CelulaId, List<AsignacionCelula>> asignaciones = ids.isEmpty() ? Map.of() : loadAsignacionesPort.porCelulas(ids);
        Map<UUID, List<UserId>> resultado = new java.util.LinkedHashMap<>();
        for (CelulaId id : ids) {
            resultado.put(id.value(), asignaciones.getOrDefault(id, List.of()).stream()
                    .filter(a -> a.funcion() == FuncionAcompanamiento.APRENDIZ)
                    .filter(a -> a.vigenteEn(instante))
                    .map(AsignacionCelula::usuarioId)
                    .toList());
        }
        return resultado;
    }

    private static UserId mentorVigenteEn(List<AsignacionCelula> delGrupo, Instant instante) {
        return delGrupo.stream()
                .filter(a -> a.funcion() == FuncionAcompanamiento.MENTOR)
                .filter(a -> a.vigenteEn(instante))
                .map(AsignacionCelula::usuarioId)
                .findFirst()
                .orElse(null);
    }

    /** Las asignaciones de esos grupos en UNA consulta; sin grupos, ninguna. */
    private Map<CelulaId, List<AsignacionCelula>> asignacionesDe(Collection<Celula> celulas) {
        return celulas.isEmpty() ? Map.of() : loadAsignacionesPort.porCelulas(celulas.stream().map(Celula::id).toList());
    }

    private List<AsignacionCelula> asignacionesDe(UUID grupoId) {
        return loadAsignacionesPort.porCelula(CelulaId.of(grupoId));
    }

    private static PeriodoAsignacion ventana(Instant desde, Instant hasta) {
        return hasta == null ? PeriodoAsignacion.abierto(desde) : PeriodoAsignacion.cerrado(desde, hasta);
    }
}
