package com.renaser.os.habits.application.services;

import com.renaser.os.habits.application.ports.out.audiencia.CargarAudienciasPort;
import com.renaser.os.habits.application.ports.out.audiencia.HistorialDeRolPort;
import com.renaser.os.habits.application.ports.out.habito.LoadHabitoPort;
import com.renaser.os.habits.application.ports.out.participante.ConsultarProgresoParticipanteHabitsPort.ProgresoParticipanteHabits;
import com.renaser.os.habits.domain.model.audiencia.CodigoDeRol;
import com.renaser.os.habits.domain.model.audiencia.HistorialDeAudiencia;
import com.renaser.os.habits.domain.model.audiencia.HistorialDeRol;
import com.renaser.os.habits.domain.model.habito.Habito;
import com.renaser.os.habits.domain.model.habito.HabitoId;
import com.renaser.os.shared.domain.Formacion;
import com.renaser.os.shared.domain.UserId;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * El ÚNICO lugar que decide qué hábitos globales le tocan a una persona en su día local (spec 001, research R-4). Lo
 * usan la generación de registros y las vistas que antes leían {@code catalogoActivo()} a secas; todo lo demás
 * (coherencia, semáforo, puntos, agenda, avisos, flujos propios) parte de los registros y hereda el filtro.
 *
 * <p>Vigencia estricta (clarify 2026-10-12): para el día {@code dia} rigen la audiencia y el rol guardados antes de
 * ese día en la zona de la persona. Dos consultas por llamada —las audiencias de todo el catálogo en lote y el
 * historial de rol de la persona—, nunca una por hábito.
 *
 * <p>Spec 023 (D-300): además de la audiencia, el hábito tiene que ser de la FORMACIÓN en la que la persona hace su programa
 * ({@code progreso.formacion()}). Un hábito de otra formación no le toca a nadie de esta, y sale en {@link #globalesQueNoLeTocan}
 * igual que uno de otro rol: así las vistas de acompañamiento muestran los mismos hábitos que ve la persona.
 *
 * <p>El código de rol sale del espejo local {@code RolParticipante}: un rol nuevo pide sumarle una constante (el
 * {@code switch} del adaptador de progreso no compila sin ella), y nada más en habits.
 */
@Component
public class CatalogoAplicable {

    private final LoadHabitoPort loadHabitoPort;
    private final CargarAudienciasPort audienciasPort;
    private final HistorialDeRolPort historialDeRolPort;

    public CatalogoAplicable(LoadHabitoPort loadHabitoPort, CargarAudienciasPort audienciasPort,
                             HistorialDeRolPort historialDeRolPort) {
        this.loadHabitoPort = loadHabitoPort;
        this.audienciasPort = audienciasPort;
        this.historialDeRolPort = historialDeRolPort;
    }

    /** Los hábitos globales activos que aplican a la persona el día local {@code dia}, en el orden del catálogo. */
    public List<Habito> globalesPara(UserId persona, ProgresoParticipanteHabits progreso, LocalDate dia) {
        // H-04: aqui solo importan los de SU formacion; se piden asi desde la consulta (y las audiencias, solo de esos) en vez de leer las tres y filtrar.
        return separar(persona, progreso, dia, loadHabitoPort.catalogoActivoDeFormacion(progreso.formacion())).get(true);
    }

    /**
     * Todos los hábitos que le corresponden a la persona el día local {@code dia} (spec 028): los globales que le tocan por su rol y sus
     * hábitos personales activos. Es el conjunto sobre el que se planifica una semana o se repite: lo que queda fuera no se escribe.
     */
    public List<Habito> aplicablesPara(UserId persona, ProgresoParticipanteHabits progreso, LocalDate dia) {
        List<Habito> habitos = new java.util.ArrayList<>(globalesPara(persona, progreso, dia));
        habitos.addAll(loadHabitoPort.personalesActivosDe(persona));
        return habitos;
    }

    /**
     * Los globales activos que NO le tocan ese día. Lo usa la vista de quien acompaña, que parte de su propia consulta
     * del catálogo y solo tiene que sacar estos (FR-013).
     */
    public Set<HabitoId> globalesQueNoLeTocan(UserId persona, ProgresoParticipanteHabits progreso, LocalDate dia) {
        // Los que NO le tocan incluyen los de otras formaciones: aqui si hace falta el catalogo entero.
        return separar(persona, progreso, dia, loadHabitoPort.catalogoActivo()).get(false).stream().map(Habito::id).collect(Collectors.toSet());
    }

    /**
     * {@link #globalesPara} para cada una de varias fechas, leyendo UNA vez el catálogo de su formación, su historial de rol y las audiencias
     * (plan de escala, foco 2, issue #212): antes eran tres consultas por fecha. Cada fecha se decide con la misma regla de {@link #globalesPara}.
     */
    public Map<LocalDate, List<Habito>> globalesParaFechas(UserId persona, ProgresoParticipanteHabits progreso,
                                                           java.util.Collection<LocalDate> fechas) {
        List<Habito> activos = loadHabitoPort.catalogoActivoDeFormacion(progreso.formacion());
        Map<LocalDate, List<Habito>> porFecha = new java.util.LinkedHashMap<>();
        if (activos.isEmpty()) {
            fechas.forEach(fecha -> porFecha.put(fecha, List.of()));
            return porFecha;
        }
        HistorialDeRol historial = historialDeRolPort.de(persona);
        Map<HabitoId, HistorialDeAudiencia> audiencias = audienciasPort.deHabitos(activos.stream().map(Habito::id).toList());
        fechas.forEach(fecha -> porFecha.put(fecha, separar(progreso, fecha, activos, historial, audiencias).get(true)));
        return porFecha;
    }

    private Map<Boolean, List<Habito>> separar(UserId persona, ProgresoParticipanteHabits progreso, LocalDate dia, List<Habito> activos) {
        if (activos.isEmpty()) {
            return Map.of(true, List.of(), false, List.of());
        }
        HistorialDeRol historial = historialDeRolPort.de(persona);
        Map<HabitoId, HistorialDeAudiencia> audiencias = audienciasPort.deHabitos(
                activos.stream().map(Habito::id).toList());
        return separar(progreso, dia, activos, historial, audiencias);
    }

    /** La regla, con lo ya leído: rigen la audiencia y el rol guardados antes de ese día en la zona de la persona, y la formación. */
    private static Map<Boolean, List<Habito>> separar(ProgresoParticipanteHabits progreso, LocalDate dia, List<Habito> activos,
                                                      HistorialDeRol historial, Map<HabitoId, HistorialDeAudiencia> audiencias) {
        ZoneId zona = ZoneId.of(progreso.timezone());
        CodigoDeRol rol = historial.vigenteEl(dia, zona, CodigoDeRol.of(progreso.rol().name()));
        Formacion formacion = progreso.formacion();
        return activos.stream().collect(Collectors.partitioningBy(h -> h.esDeFormacion(formacion) && audiencias
                .getOrDefault(h.id(), HistorialDeAudiencia.vacio()).vigenteEl(dia, zona).aplicaA(rol)));
    }
}
