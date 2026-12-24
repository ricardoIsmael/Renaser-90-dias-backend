package com.renaser.os.habits.infrastructure.adapter.in.rest.preferencia;

import jakarta.validation.constraints.NotNull;

import java.util.List;

/**
 * Cuerpo de {@code PUT /api/v1/habit-preferences/{habitId}/reminder}: el aviso del hábito entero, sin su hora (D-373).
 *
 * <p>Los dos {@code Boolean} son obligatorios por el mismo motivo que en {@link WeekdayReminderRequest}: omitirlos es un 400 y no un {@code false}
 * que apagaría el aviso, o dejaría sonando los días con uno propio, sin que nadie lo pida. {@code reminderMinutesList} lleva las antelaciones en
 * minutos cuando el aviso está activo; con {@code reminderEnabled = false} se ignora y puede faltar.
 *
 * @param allWeekdays {@code true}: los días de la semana con un aviso propio lo sueltan y siguen a este; {@code false}: conservan el suyo
 */
public record HabitReminderRequest(@NotNull Boolean reminderEnabled, List<Integer> reminderMinutesList, @NotNull Boolean allWeekdays) {
}
