package com.renaser.os.community.application.services;

import com.renaser.os.community.api.FotosDeIntegrantesDelGrupo;
import com.renaser.os.community.application.ports.in.celula.ConsultarCelulasUseCase.PerfilBasico;
import com.renaser.os.community.application.ports.in.celula.ConsultarMiCelulaUseCase.MiCelula;
import com.renaser.os.community.application.ports.in.celula.ConsultarMisCelulasUseCase;
import com.renaser.os.community.application.ports.out.acompanamiento.LoadAsignacionesPort;
import com.renaser.os.community.application.ports.out.acompanamiento.LoadPoliticaMentoriaPort;
import com.renaser.os.community.application.ports.out.celula.LoadCelulaPort;
import com.renaser.os.community.application.ports.out.cohorte.LoadCohortePort;
import com.renaser.os.community.application.ports.out.participante.ConsultarCelulaDeParticipantePort;
import com.renaser.os.community.application.ports.out.usuario.ConsultarPerfilUsuarioPort;
import com.renaser.os.community.domain.model.acompanamiento.ConjuntoAsignaciones;
import com.renaser.os.community.domain.model.acompanamiento.FuncionAcompanamiento;
import com.renaser.os.community.domain.model.celula.Celula;
import com.renaser.os.community.domain.model.celula.CelulaId;
import com.renaser.os.community.domain.model.cohorte.Cohorte;
import com.renaser.os.shared.domain.AlcanceDeFormacion;
import com.renaser.os.shared.domain.Clock;
import com.renaser.os.shared.domain.NotAuthorizedException;
import com.renaser.os.shared.domain.UserId;
import com.renaser.os.users.api.AlcanceDeFormacionFinder;
import com.renaser.os.users.api.CuentasCerradasFinder;
import com.renaser.os.users.api.UserStatus;
import com.renaser.os.users.api.UserSummary;
import com.renaser.os.users.api.UserSummaryFinder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;

/**
 * Los grupos del aprendiz en plural, cada uno con SU gente (D-142).
 *
 * <p><b>Por qué una clase aparte y no dos métodos en {@code CelulaService}.</b> Ese servicio ya pasa
 * con holgura el techo de 300 líneas de {@code .claude/rules/01} y concentra el panel de
 * administración entero; sumarle la vista del aprendiz lo empuja más lejos todavía. Mismo criterio
 * con el que {@code SumarAprendizAGrupoService} y {@code SumarMentorAGrupoService} salieron de
 * {@code ComposicionDeCelulaService}.
 *
 * <p><b>Todo lo que se lee acá sale del historial</b> ({@code asignaciones_celula}), nunca del
 * puntero {@code participantes_programa.celula_id}. El puntero solo se usa para una cosa: decidir
 * cuál de los grupos es el principal, y con eso ordenar la lista. Preguntarle a una columna de un
 * solo valor "¿en qué grupos está?" es lo que producía el bug.
 *
 * <p><b>Las fotos de la gente del grupo</b> (D-206, 2026-09-27): el mentor y cada aprendiz llevan la
 * ruta de su tarjeta con nombre, que sirve el chat del grupo ({@link FotosDeIntegrantesDelGrupo}). Es
 * lo que muestra la lista de integrantes de la info del chat; sin chat, la ruta va vacía.
 */
@Service
public class MisCelulasService implements ConsultarMisCelulasUseCase {

    private final LoadCelulaPort loadCelulaPort;
    private final LoadCohortePort loadCohortePort;
    private final LoadAsignacionesPort loadAsignacionesPort;
    private final ConsultarCelulaDeParticipantePort consultarCelulaDeParticipantePort;
    private final ConsultarPerfilUsuarioPort consultarPerfilUsuarioPort;
    private final UserSummaryFinder userSummaryFinder;
    private final Clock clock;
    private final FotosDeIntegrantesDelGrupo fotos;
    private final VigenciaDeGrupos vigencia;
    /** D-243: los integrantes y su conteo no incluyen cuentas cerradas esperando su borrado. */
    private final SinCuentasCerradas sinCerradas;
    private final AlcanceDeFormacionFinder formaciones;

    public MisCelulasService(LoadCelulaPort loadCelulaPort, LoadCohortePort loadCohortePort,
                              LoadAsignacionesPort loadAsignacionesPort,
                              ConsultarCelulaDeParticipantePort consultarCelulaDeParticipantePort,
                              ConsultarPerfilUsuarioPort consultarPerfilUsuarioPort,
                              UserSummaryFinder userSummaryFinder, Clock clock, FotosDeIntegrantesDelGrupo fotos,
                              LoadPoliticaMentoriaPort loadPoliticaMentoriaPort,
                              CuentasCerradasFinder cuentasCerradas, AlcanceDeFormacionFinder formaciones) {
        this.formaciones = formaciones;
        this.loadCelulaPort = loadCelulaPort;
        this.loadCohortePort = loadCohortePort;
        this.loadAsignacionesPort = loadAsignacionesPort;
        this.consultarCelulaDeParticipantePort = consultarCelulaDeParticipantePort;
        this.consultarPerfilUsuarioPort = consultarPerfilUsuarioPort;
        this.userSummaryFinder = userSummaryFinder;
        this.clock = clock;
        this.fotos = fotos;
        this.vigencia = new VigenciaDeGrupos(loadPoliticaMentoriaPort);
        this.sinCerradas = new SinCuentasCerradas(cuentasCerradas);
    }

    @Override
    @Transactional(readOnly = true)
    public List<MiCelula> misCelulas(UserId actorId) {
        requireActorActivo(actorId);
        Instant ahora = clock.now();
        CelulaId principal = consultarCelulaDeParticipantePort.celulaDeUsuario(actorId).orElse(null);
        // Spec 022: el personal con varias formaciones ve los grupos de la que tiene activa, nunca los de dos a la vez.
        AlcanceDeFormacion alcance = formaciones.de(actorId);

        // Foco 3a: los grupos y las políticas de sus cohortes en una lectura cada uno, no un porId y una política por grupo.
        List<Celula> grupos = List.copyOf(loadCelulaPort.porIds(gruposVigentesDe(actorId, ahora)).values());
        VigenciaDeGrupos.Politicas politicas = vigencia.politicasDe(grupos);
        return grupos.stream()
                .filter(celula -> alcance.incluye(celula.formacion()))
                // En curso, no "no vencido": un grupo programado tampoco se lista (D-240, E-477).
                .filter(celula -> politicas.enCurso(celula, ahora))
                .sorted(ordenConElPrincipalPrimero(principal))
                .map(celula -> aMiCelula(celula, ahora))
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<IntegranteDelGrupo> integrantesDe(UserId actorId, CelulaId celulaId) {
        requireActorActivo(actorId);
        Instant ahora = clock.now();
        // Spec 022, FR-021: el grupo de otra formación (un mentor con dos formaciones y la otra activa) es un 404, no un 200 ni un 403.
        loadCelulaPort.porId(celulaId).ifPresent(celula -> formaciones.exigirQueLaVea(actorId, celula.formacion()));
        ConjuntoAsignaciones delGrupo = ConjuntoAsignaciones.de(loadAsignacionesPort.porCelula(celulaId));
        /* Lo que se abre es lo que se lista (D-240): un grupo cerrado o programado no aparece en
           `/me/cells`, y su padron tampoco se lee por id aunque la asignacion siga abierta. */
        boolean enCurso = loadCelulaPort.porId(celulaId).map(c -> vigencia.enCurso(c, ahora)).orElse(false);
        boolean estaAdentro = enCurso && (delGrupo.aprendicesVigentesEn(celulaId, ahora).contains(actorId)
                || delGrupo.mentorVigenteEn(celulaId, ahora).filter(actorId::equals).isPresent());
        if (!estaAdentro) {
            /* No se responde lista vacia: una lista vacia es indistinguible de "el grupo no tiene a
               nadie", y con eso cualquiera podria barrer ids de grupo para inferir cuales existen y
               cuales estan poblados. Un grupo ajeno es un 403.

               El mentor del grupo entra por la misma puerta que sus aprendices: acompana a esa
               gente, ya los ve en el panel y en el chat, y dejarlo afuera de la unica lectura que
               responde "quienes son" seria una asimetria sin motivo. */
            throw new NotAuthorizedException("No perteneces a ese grupo");
        }
        // La pertenencia del ACTOR se decidió arriba con la lista completa; lo que se le muestra va sin
        // las cuentas cerradas (D-243).
        List<UserId> aprendices = sinCerradas.de(delGrupo.aprendicesVigentesEn(celulaId, ahora), id -> id);
        Map<UserId, String> rutas = fotos.rutasDeLasFotos(celulaId.value(), aprendices);
        return aprendices.stream().map(id -> new IntegranteDelGrupo(perfilBasico(id), rutas.get(id))).toList();
    }

    /**
     * El principal primero; el resto por nombre.
     *
     * <p>El puntero puede nombrar un grupo que ya no esta en la lista —vencido, o del que lo
     * sacaron sin repuntar—: en ese caso ninguno gana el desempate y quedan todos por nombre, que
     * sigue siendo un orden estable. No se inventa un principal.
     */
    private static Comparator<Celula> ordenConElPrincipalPrimero(CelulaId principal) {
        return Comparator.<Celula, Boolean>comparing(celula -> !celula.id().equals(principal))
                .thenComparing(Celula::nombre, Comparator.nullsLast(Comparator.naturalOrder()));
    }

    /**
     * Los grupos en los que la persona esta hoy, sea cursando o acompanando.
     *
     * <p><b>Por que MENTOR tambien y no solo APRENDIZ.</b> Porque si no, un mentor recibe lista
     * vacia, y ese es exactamente el pozo en el que cayo el intento anterior de arreglar la
     * cabecera del chat de grupo en la app: se probo sacar el numero de integrantes de
     * {@code /me/cell}, que responde "¿de que grupo soy MIEMBRO?", y a un mentor le contestaba
     * "de ninguno". La pregunta que hace esta lectura no es esa, es "¿en que grupos estoy?" — y un
     * mentor esta en los que acompana, ahora incluso en varios (D-141).
     *
     * <p>GUIA y SOPORTE quedan afuera a proposito: cubren grupos como staff, no pertenecen a
     * ellos, y meterlos aca le llenaria la app a un administrador con todos los grupos que toca.
     */
    private List<CelulaId> gruposVigentesDe(UserId usuarioId, Instant ahora) {
        return loadAsignacionesPort.porUsuario(usuarioId).stream()
                .filter(a -> a.funcion() == FuncionAcompanamiento.APRENDIZ
                        || a.funcion() == FuncionAcompanamiento.MENTOR)
                .filter(a -> a.vigenteEn(ahora))
                .map(a -> a.celulaId())
                .distinct()
                .toList();
    }

    /**
     * El conteo tambien sale del historial, y eso importa: {@code /me/cell} lo saca del puntero, asi
     * que un grupo podia decir "5 integrantes" y listar 3. Acá el numero y la lista responden la
     * misma pregunta a la misma tabla.
     */
    private MiCelula aMiCelula(Celula celula, Instant ahora) {
        Cohorte cohorte = requireCohorte(celula);
        ConjuntoAsignaciones delGrupo = ConjuntoAsignaciones.de(loadAsignacionesPort.porCelula(celula.id()));
        // El mentor sale de la asignacion vigente, no de `celulas.mentor_id` (D-240, E-479): es la
        // que ya deciden el acceso, el chat y el semaforo.
        PerfilBasico mentor = delGrupo.mentorVigenteEn(celula.id(), ahora).map(this::perfilBasico).orElse(null);
        // Sin cuentas cerradas (D-243), igual que la lista de `integrantesDe`.
        int cantidadMiembros = sinCerradas.de(delGrupo.aprendicesVigentesEn(celula.id(), ahora), id -> id).size();
        /* Spec 022: «cuántos grupos tiene la cohorte» cuenta los de SU formación; sumar los de las otras dos mezclaba formaciones en una cifra. */
        int totalCelulas = (int) loadCelulaPort.porCohorte(celula.cohorteId()).stream().filter(otra -> otra.formacion() == celula.formacion()).count();
        return new MiCelula(celula, cohorte, mentor, cantidadMiembros, totalCelulas, rutaDeLaFoto(celula, mentor));
    }

    /** La tarjeta con nombre del mentor en el chat del grupo (D-206); {@code null} sin mentor o sin chat. */
    private String rutaDeLaFoto(Celula celula, PerfilBasico mentor) {
        return mentor == null ? null
                : fotos.rutasDeLasFotos(celula.id().value(), List.of(mentor.id())).get(mentor.id());
    }

    private Cohorte requireCohorte(Celula celula) {
        return loadCohortePort.porId(celula.cohorteId())
                .orElseThrow(() -> new NoSuchElementException("Cohorte no encontrada: " + celula.cohorteId()));
    }

    private PerfilBasico perfilBasico(UserId usuarioId) {
        return consultarPerfilUsuarioPort.porId(usuarioId)
                .map(p -> new PerfilBasico(p.id(), p.nombreCompleto(), p.avatarUrl()))
                .orElse(new PerfilBasico(usuarioId, null, null));
    }

    /** Copia deliberada de {@code CelulaService} (criterio de D-126): hoy piden lo mismo, y si
     * manana una de las dos autorizaciones cambia, cambia sola. */
    private void requireActorActivo(UserId actorId) {
        UserSummary actor = userSummaryFinder.findById(actorId)
                .orElseThrow(() -> new NoSuchElementException("Actor no encontrado: " + actorId));
        if (actor.status() != UserStatus.ACTIVE) {
            throw new NotAuthorizedException("La cuenta esta suspendida");
        }
    }

}
