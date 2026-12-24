package com.renaser.os.habits.application.ports.out.preferencia;

import com.renaser.os.habits.domain.model.habito.HabitoId;
import com.renaser.os.habits.domain.model.preferencia.AjusteDeAlarma;
import com.renaser.os.habits.domain.model.preferencia.FechaPropia;
import com.renaser.os.habits.domain.model.preferencia.HorarioPorFecha;
import com.renaser.os.habits.domain.model.preferencia.HorarioSemanal;
import com.renaser.os.habits.domain.model.preferencia.PreferenciaHorario;
import com.renaser.os.habits.domain.model.preferencia.RecordatorioDelDia;
import com.renaser.os.shared.domain.UserId;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.Collection;

public interface SavePreferenciaHorarioPort {

    PreferenciaHorario save(PreferenciaHorario preferencia);

    void saveParaFecha(HorarioPorFecha horario);

    /** Borra la excepcion de esa fecha: el dia vuelve a regirse por lo general. Idempotente. */
    void borrarParaFecha(UserId participanteId, HabitoId habitoId, LocalDate fecha);

    /** Una excepcion por fecha que se borra: el habito y el dia. */
    record FechaABorrar(HabitoId habitoId, LocalDate fecha) {
    }

    /**
     * Borra de una vez las excepciones de esas fechas (auditoria de consultas del 2026-11-02, H-06): planificar o repetir una semana borraba una por una
     * ({@link #borrarParaFecha}: un {@code existsById}, un {@code deleteById} y un {@code flush} por fecha, hasta 140). Idempotente: lo que no existe se ignora.
     * El cuerpo por defecto borra de a una (para los dobles de prueba); el adaptador real agrupa por habito.
     */
    default void borrarParaFechas(UserId participanteId, Collection<FechaABorrar> fechas) {
        fechas.forEach(f -> borrarParaFecha(participanteId, f.habitoId(), f.fecha()));
    }

    /**
     * Fija la hora (y el apagado) de un habito para UN dia de la semana, todas las semanas (V39, V40).
     *
     * <p>Spec 008 (FR-013): si {@code horario.recordatorio()} es {@code null} NO toca el aviso propio que
     * ese dia ya tenga; guardar la hora desde un APK anterior no puede borrarlo. Para poner o quitar el
     * aviso esta {@link #fijarRecordatorioParaDiaSemana}. Spec 009: lo mismo con {@code horario.alarma()},
     * que se pone o se quita con {@link #fijarAlarmaParaDiaSemana}.
     */
    void saveParaDiaSemana(UserId participanteId, HabitoId habitoId, HorarioSemanal horario);

    /**
     * Pone el aviso propio de ese dia de la semana CONSERVANDO su hora (spec 008). {@code null} lo devuelve
     * a heredar el general; si la fila queda encendida sin hora ni aviso propios, se borra. Idempotente.
     */
    void fijarRecordatorioParaDiaSemana(UserId participanteId, HabitoId habitoId, DayOfWeek diaSemana,
                                        RecordatorioDelDia recordatorio);

    /** Lo mismo dejando {@code actualizado_en} en {@code ahora} (spec 048: la hora real de lo hecho sin red decide los choques). */
    void fijarRecordatorioParaDiaSemana(UserId participanteId, HabitoId habitoId, DayOfWeek diaSemana,
                                        RecordatorioDelDia recordatorio, java.time.Instant ahora);

    /**
     * Los días de la semana de ese hábito que tenían un aviso propio lo sueltan y vuelven a heredar el general (D-373), conservando su hora, su
     * apagado y su alarma; una fila que se queda sin nada propio se borra. Idempotente.
     */
    void soltarRecordatoriosDeLaSemana(UserId participanteId, HabitoId habitoId, java.time.Instant ahora);

    /**
     * Pone como suena la alarma de ese dia de la semana CONSERVANDO su hora y su aviso (spec 009, D-283).
     * {@code null} o un ajuste vacio la devuelve a heredar la general; si la fila queda encendida sin hora,
     * aviso ni alarma propios, se borra. Idempotente. Una fila de solo alarma cuenta para
     * {@code LoadPreferenciaHorarioPort#habitosConEsquemaPorDia}: es una fila.
     */
    void fijarAlarmaParaDiaSemana(UserId participanteId, HabitoId habitoId, DayOfWeek diaSemana,
                                  AjusteDeAlarma alarma);

    /** Lo mismo dejando {@code actualizado_en} en {@code ahora} (spec 048). */
    void fijarAlarmaParaDiaSemana(UserId participanteId, HabitoId habitoId, DayOfWeek diaSemana,
                                  AjusteDeAlarma alarma, java.time.Instant ahora);

    /** Borra la hora de ese dia: vuelve a regirse por el horario general. Idempotente. */
    void borrarParaDiaSemana(UserId participanteId, HabitoId habitoId, DayOfWeek diaSemana);

    /**
     * Spec 028: guarda (upsert por habito y fecha, conservando {@code creado_en}) lo que la persona decidio solo para esas fechas. Va con la
     * transaccion de quien lo llama: todo o nada.
     */
    void guardarFechasPropias(UserId participanteId, Collection<FechaPropia> filas);

    /** Lo mismo dejando {@code actualizado_en} (y {@code creado_en} de las nuevas) en {@code ahora} (spec 048). */
    void guardarFechasPropias(UserId participanteId, Collection<FechaPropia> filas, java.time.Instant ahora);

    /**
     * Spec 028: borra las fechas propias de la persona entre esas dos fechas (inclusive): las de los habitos dados o, con la coleccion
     * vacia, las de todos. Devuelve cuantas filas borro.
     */
    int borrarFechasPropias(UserId participanteId, Collection<HabitoId> habitoIds, LocalDate desde, LocalDate hasta);
}
