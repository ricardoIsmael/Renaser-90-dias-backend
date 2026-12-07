package com.renaser.os.community.application.services;

import com.renaser.os.community.api.AcompanamientoFinder.GrupoAcompanado;
import com.renaser.os.community.api.AcompanamientoFinder.TramoDeAcompanamiento;
import com.renaser.os.community.api.MentorVigenteFinder.GrupoConSuMentor;
import com.renaser.os.community.application.ports.out.acompanamiento.LoadAsignacionesPort;
import com.renaser.os.community.application.ports.out.acompanamiento.LoadPoliticaMentoriaPort;
import com.renaser.os.community.application.ports.out.celula.LoadCelulaPort;
import com.renaser.os.community.domain.model.acompanamiento.AsignacionCelula;
import com.renaser.os.community.domain.model.acompanamiento.FuncionAcompanamiento;
import com.renaser.os.community.domain.model.acompanamiento.PeriodoAsignacion;
import com.renaser.os.community.domain.model.acompanamiento.PoliticaMentoria;
import com.renaser.os.community.domain.model.celula.Celula;
import com.renaser.os.community.domain.model.celula.CelulaId;
import com.renaser.os.shared.domain.AlcanceDeFormacion;
import com.renaser.os.shared.domain.UserId;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * El camino de ANTES del foco 3a del plan de escala, copiado tal cual de {@code AcompanamientoFinderService} y {@code MisCelulasService}
 * (commit f5f55f52): cada grupo lee su política dos veces, sus asignaciones y su fila por separado. Solo existe para que
 * {@link GruposEnLoteIT} compare, sobre la misma base, lo que respondía grupo por grupo contra lo que responde ahora en lote. No se
 * corrige ni se mejora: es el oráculo.
 */
final class GruposComoAntes {

    private final LoadCelulaPort celulas;
    private final LoadAsignacionesPort asignaciones;
    private final LoadPoliticaMentoriaPort politicas;
    private final VigenciaDeGrupos vigencia;

    GruposComoAntes(LoadCelulaPort celulas, LoadAsignacionesPort asignaciones, LoadPoliticaMentoriaPort politicas) {
        this.celulas = celulas;
        this.asignaciones = asignaciones;
        this.politicas = politicas;
        this.vigencia = new VigenciaDeGrupos(politicas);
    }

    List<TramoDeAcompanamiento> tramosDe(UserId usuarioId, Instant desde, Instant hasta, Predicate<AsignacionCelula> funcion) {
        PeriodoAsignacion ventana = hasta == null ? PeriodoAsignacion.abierto(desde) : PeriodoAsignacion.cerrado(desde, hasta);
        return asignaciones.porUsuario(usuarioId).stream()
                .filter(funcion)
                .flatMap(a -> a.periodo().interseccionCon(ventana).stream()
                        .map(tramo -> new TramoDeAcompanamiento(a.celulaId().value(),
                                celulas.porId(a.celulaId()).map(Celula::nombre).orElse(null),
                                tramo.inicio(), tramo.fin())))
                .toList();
    }

    List<UserId> aprendicesVigentes(UUID grupoId, Instant instante) {
        return asignacionesDe(grupoId).stream()
                .filter(a -> a.funcion() == FuncionAcompanamiento.APRENDIZ)
                .filter(a -> a.vigenteEn(instante))
                .map(AsignacionCelula::usuarioId)
                .toList();
    }

    List<GrupoAcompanado> gruposConMentorVigente(Instant instante) {
        List<GrupoAcompanado> acompanados = new ArrayList<>();
        for (Celula celula : celulas.todas()) {
            if (celula.esRecepcion()) {
                continue;
            }
            if (!vigencia.enCurso(celula, instante)) {
                continue;
            }
            PoliticaMentoria politica = politicas.porCohorte(celula.cohorteId())
                    .orElseGet(() -> PoliticaMentoria.porDefecto(celula.cohorteId()));
            asignacionesDe(celula.id().value()).stream()
                    .filter(a -> a.funcion() == FuncionAcompanamiento.MENTOR)
                    .filter(a -> a.vigenteEn(instante))
                    .findFirst()
                    .ifPresent(mentor -> acompanados.add(new GrupoAcompanado(celula.id().value(), celula.nombre(),
                            mentor.usuarioId(), celula.cohorteId().value(), politica.zonaHoraria(),
                            politica.diasSinActividadAlerta(), celula.formacion())));
        }
        return acompanados;
    }

    List<GrupoAcompanado> gruposRegularesEnCurso(Instant instante) {
        List<GrupoAcompanado> enCurso = new ArrayList<>();
        for (Celula celula : celulas.todas()) {
            if (!celula.esRecepcion() && vigencia.enCurso(celula, instante)) {
                enCurso.add(aGrupoAcompanado(celula, mentorVigenteDe(celula.id().value(), instante)));
            }
        }
        return enCurso;
    }

    List<GrupoAcompanado> gruposRegularesEnCursoEntre(LocalDate desde, LocalDate hasta) {
        List<GrupoAcompanado> delPeriodo = new ArrayList<>();
        for (Celula celula : celulas.todas()) {
            if (!celula.esRecepcion() && celula.enCursoAlgunDiaEntre(desde, hasta)) {
                delPeriodo.add(aGrupoAcompanado(celula, mentorDelPeriodo(celula, desde, hasta)));
            }
        }
        return delPeriodo;
    }

    List<GrupoConSuMentor> deLosGrupos(Collection<UUID> grupoIds, Instant instante) {
        List<GrupoConSuMentor> resultado = new ArrayList<>();
        for (UUID grupoId : new LinkedHashSet<>(grupoIds)) {
            celulas.porId(CelulaId.of(grupoId)).ifPresent(celula -> resultado.add(
                    new GrupoConSuMentor(grupoId, celula.nombre(), mentorVigenteDe(grupoId, instante), celula.formacion())));
        }
        return resultado;
    }

    /** Los grupos de {@code misCelulas} (sin armar cada tarjeta, que no cambió): los mismos filtros y el mismo orden. */
    List<CelulaId> misCelulas(UserId actorId, Instant ahora, CelulaId principal, AlcanceDeFormacion alcance) {
        return asignaciones.porUsuario(actorId).stream()
                .filter(a -> a.funcion() == FuncionAcompanamiento.APRENDIZ || a.funcion() == FuncionAcompanamiento.MENTOR)
                .filter(a -> a.vigenteEn(ahora))
                .map(AsignacionCelula::celulaId)
                .distinct()
                .map(celulas::porId)
                .flatMap(Optional::stream)
                .filter(celula -> alcance.incluye(celula.formacion()))
                .filter(celula -> vigencia.enCurso(celula, ahora))
                .sorted(Comparator.<Celula, Boolean>comparing(celula -> !celula.id().equals(principal))
                        .thenComparing(Celula::nombre, Comparator.nullsLast(Comparator.naturalOrder())))
                .map(Celula::id)
                .toList();
    }

    private UserId mentorDelPeriodo(Celula celula, LocalDate desde, LocalDate hasta) {
        ZoneId zona = vigencia.zonaDe(celula.cohorteId());
        PeriodoAsignacion ventana = PeriodoAsignacion.cerrado(desde.atStartOfDay(zona).toInstant(),
                hasta.plusDays(1).atStartOfDay(zona).toInstant());
        return asignacionesDe(celula.id().value()).stream()
                .filter(a -> a.funcion() == FuncionAcompanamiento.MENTOR)
                .filter(a -> a.periodo().solapaCon(ventana))
                .max(Comparator.comparing(a -> a.periodo().inicio()))
                .map(AsignacionCelula::usuarioId)
                .orElse(null);
    }

    private GrupoAcompanado aGrupoAcompanado(Celula celula, UserId mentorId) {
        PoliticaMentoria politica = politicas.porCohorte(celula.cohorteId())
                .orElseGet(() -> PoliticaMentoria.porDefecto(celula.cohorteId()));
        return new GrupoAcompanado(celula.id().value(), celula.nombre(), mentorId, celula.cohorteId().value(),
                politica.zonaHoraria(), politica.diasSinActividadAlerta(), celula.formacion());
    }

    private UserId mentorVigenteDe(UUID grupoId, Instant instante) {
        return asignacionesDe(grupoId).stream()
                .filter(a -> a.funcion() == FuncionAcompanamiento.MENTOR)
                .filter(a -> a.vigenteEn(instante))
                .map(AsignacionCelula::usuarioId)
                .findFirst()
                .orElse(null);
    }

    private List<AsignacionCelula> asignacionesDe(UUID grupoId) {
        return asignaciones.porCelula(CelulaId.of(grupoId));
    }
}
