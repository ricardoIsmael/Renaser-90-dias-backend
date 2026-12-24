package com.renaser.os.rocks.domain.model.rocasemanal;

import com.renaser.os.rocks.domain.model.rocadiaria.FechasPlanificables;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

/** D-377: desde el último día las semanas continúan. Programa iniciado el martes 2026-09-01; día 90: domingo 2026-11-29. */
class SemanasDespuesDelProgramaTest {

    private static final LocalDate INICIO = LocalDate.of(2026, 9, 1);
    private static final LocalDate DIA_90 = INICIO.plusDays(89);

    private static SemanaPrograma vistaEl(int dia, int duracion) {
        return SemanaPrograma.desde(INICIO, duracion).siguiendoDespuesDelFinal(INICIO.plusDays(dia - 1L));
    }

    @Test
    @DisplayName("spec 065 FR-015: antes del último día no cambia nada")
    void enCursoNoCambia() {
        SemanaPrograma base = SemanaPrograma.desde(INICIO);
        assertThat(base.siguiendoDespuesDelFinal(DIA_90.minusDays(1))).isSameAs(base).satisfies(vista -> {
            assertThat(vista.sigueDespuesDelFinal()).isFalse();
            assertThat(vista.admiteDia(DIA_90.plusDays(1))).isFalse();
            assertThat(vista.numeroSemanaParaFecha(DIA_90.plusDays(30))).isEqualTo(13);
        });
    }

    @Test
    @DisplayName("spec 065 FR-012: el día 90 ya se puede agendar para mañana y el domingo planifica la semana 14")
    void elDiaNoventa() {
        SemanaPrograma semanas = vistaEl(90, 90);
        assertThat(semanas.semanaAPlanificar(DIA_90)).isEqualTo(14);
        assertThat(FechasPlanificables.para(DIA_90, EstadoPlazo.EN_PLAZO, semanas))
                .isEqualTo(new FechasPlanificables(DIA_90.plusDays(1), DIA_90.plusDays(1)));
    }

    @Test
    @DisplayName("spec 065 FR-010: día 91 y día 120 caen en la semana real, sin rangos al revés")
    void despuesDelFinal() {
        SemanaPrograma al91 = vistaEl(91, 90);
        assertThat(al91.numeroSemanaParaFecha(DIA_90.plusDays(1))).isEqualTo(14);
        assertThat(al91.limites(14)).isEqualTo(new SemanaPrograma.LimitesSemana(LocalDate.of(2026, 11, 30), LocalDate.of(2026, 12, 6)));

        SemanaPrograma al120 = vistaEl(120, 90);
        LocalDate dia120 = INICIO.plusDays(119); // martes 2026-12-29
        assertThat(al120.numeroSemanaParaFecha(dia120)).isEqualTo(18);
        assertThat(FechasPlanificables.para(dia120, EstadoPlazo.A_DESTIEMPO, al120))
                .isEqualTo(new FechasPlanificables(dia120, LocalDate.of(2027, 1, 3)));
        assertThat(al120.limites(13).fin()).isEqualTo(DIA_90);
    }

    @Test
    @DisplayName("spec 065 FR-010: si el programa termina a mitad de semana, lo que queda de ella es la semana 14")
    void terminaAMitadDeSemana() {
        LocalDate inicio = LocalDate.of(2026, 9, 3); // jueves; día 90: martes 2026-12-01
        SemanaPrograma semanas = SemanaPrograma.desde(inicio).siguiendoDespuesDelFinal(LocalDate.of(2026, 12, 2));
        assertThat(semanas.limites(13).fin()).isEqualTo(LocalDate.of(2026, 12, 1));
        assertThat(semanas.limites(14)).isEqualTo(new SemanaPrograma.LimitesSemana(LocalDate.of(2026, 12, 2), LocalDate.of(2026, 12, 6)));
        assertThat(semanas.limites(15).inicio()).isEqualTo(LocalDate.of(2026, 12, 7));
    }

    @Test
    @DisplayName("spec 065 FR-016: programa de 30 días sigue igual; pasado el tope de la base el rango no se invierte")
    void otrasDuraciones() {
        SemanaPrograma treinta = vistaEl(45, 30);
        LocalDate dia45 = INICIO.plusDays(44);
        int semana = treinta.numeroSemanaParaFecha(dia45);
        assertThat(semana).isGreaterThan(treinta.ultimaSemana());
        assertThat(treinta.limites(semana).inicio()).isBeforeOrEqualTo(dia45);
        assertThat(treinta.limites(semana).fin()).isAfterOrEqualTo(dia45);

        for (int duracion : new int[] {90, 365}) {
            SemanaPrograma lejos = vistaEl(800, duracion);
            LocalDate hoy = INICIO.plusDays(799);
            assertThat(lejos.numeroSemanaParaFecha(hoy)).isEqualTo(SemanaPrograma.MAXIMA_SEMANA);
            assertThat(lejos.limites(SemanaPrograma.MAXIMA_SEMANA).fin()).isAfterOrEqualTo(hoy);
            assertThat(FechasPlanificables.para(hoy, EstadoPlazo.EN_PLAZO, lejos).contiene(hoy.plusDays(1))).isTrue();
        }
    }
}
