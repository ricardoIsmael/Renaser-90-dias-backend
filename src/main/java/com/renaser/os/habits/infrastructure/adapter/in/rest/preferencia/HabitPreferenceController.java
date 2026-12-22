package com.renaser.os.habits.infrastructure.adapter.in.rest.preferencia;

import com.renaser.os.habits.application.ports.in.preferencia.CambiarEstadoHabitoEnFechaUseCase;
import com.renaser.os.habits.application.ports.in.preferencia.EditarHorarioSemanalUseCase;
import com.renaser.os.habits.application.ports.in.preferencia.ConsultarPreferenciasHorarioUseCase;
import com.renaser.os.habits.application.ports.in.preferencia.EditarPreferenciaHorarioUseCase.EditarPreferenciaHorarioCommand;
import com.renaser.os.habits.application.ports.in.preferencia.EditarPreferenciaHorarioUseCase;
import com.renaser.os.habits.application.ports.in.preferencia.PreferenciasSinRedUseCase;
import com.renaser.os.habits.domain.model.habito.HabitoId;
import com.renaser.os.shared.domain.HechoSinRed;
import com.renaser.os.shared.domain.Permission;
import com.renaser.os.shared.domain.UserId;
import com.renaser.os.shared.web.security.ActorAutenticado;
import com.renaser.os.shared.web.security.Funcionalidad;
import com.renaser.os.shared.web.security.RequiresPermission;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Hueco #12 — horario personal de un habito. Ruta literal del contrato viejo (D-36):
 * {@code PATCH /api/v1/habit-preferences/{habitId}}, mas el {@code GET /api/v1/habit-preferences}
 * que faltaba para poder leer la configuracion vigente (E-55). Actor resuelto desde la sesion, con
 * respaldo por el header temporal {@code X-Actor-Id} (D-29).
 */
@RestController
@RequestMapping("/api/v1/habit-preferences")
@Funcionalidad("habitos.ajustes")
public class HabitPreferenceController {

    private final EditarPreferenciaHorarioUseCase editarUseCase;
    private final ConsultarPreferenciasHorarioUseCase consultarUseCase;
    private final CambiarEstadoHabitoEnFechaUseCase cambiarEstadoEnFechaUseCase;
    private final EditarHorarioSemanalUseCase horarioSemanalUseCase;
    private final PreferenciasSinRedUseCase sinRedUseCase;

    public HabitPreferenceController(EditarPreferenciaHorarioUseCase editarUseCase,
                                      ConsultarPreferenciasHorarioUseCase consultarUseCase,
                                      CambiarEstadoHabitoEnFechaUseCase cambiarEstadoEnFechaUseCase,
                                      EditarHorarioSemanalUseCase horarioSemanalUseCase,
                                      PreferenciasSinRedUseCase sinRedUseCase) {
        this.sinRedUseCase = sinRedUseCase;
        this.editarUseCase = editarUseCase;
        this.consultarUseCase = consultarUseCase;
        this.cambiarEstadoEnFechaUseCase = cambiarEstadoEnFechaUseCase;
        this.horarioSemanalUseCase = horarioSemanalUseCase;
    }

    @RequiresPermission(Permission.USE_APP)
    @GetMapping
    public HabitPreferencesResponse consultar(@ActorAutenticado UserId actor,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
            LocalDate date) {
        return HabitPreferencesResponse.from(consultarUseCase.consultar(actor, date), date);
    }

    @RequiresPermission(Permission.USE_APP)
    @PatchMapping("/{habitId}")
    public HabitPreferenceResponse editar(@ActorAutenticado UserId actor, @PathVariable UUID habitId, HechoSinRed sinRed,
                                           @RequestBody @Valid UpdateHabitPreferenceRequest request) {
        var comando = new EditarPreferenciaHorarioCommand(actor,
                HabitoId.of(habitId), request.triggerTime(), request.limitTime(), request.reminderEnabled(),
                request.reminderMinutesBefore(), request.date(), request.reminderMinutesList());
        // Spec 048 (FR-019): con X-Id-Cliente y X-Hecho-En es lo hecho sin red, con su hora real; sin ellas, lo de siempre.
        var resultado = sinRed == null ? editarUseCase.editar(comando) : sinRedUseCase.editar(comando, sinRed);
        return HabitPreferenceResponse.from(resultado);
    }

    /**
     * El interruptor de UN dia: {@code PATCH /api/v1/habit-preferences/{habitId}/days/{date}}.
     *
     * <p>Ruta aparte y no un campo del PATCH de arriba porque son dos operaciones con reglas
     * distintas — cuota, dia en curso y hora obligatoria (ver `CambiarEstadoHabitoEnFechaUseCase`).
     * Devuelve 204: no hay nada nuevo que el cliente no sepa ya.
     */
    @RequiresPermission(Permission.USE_APP)
    @PatchMapping("/{habitId}/days/{date}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void cambiarEstadoDelDia(@ActorAutenticado UserId actor, @PathVariable UUID habitId,
            @PathVariable @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date, HechoSinRed sinRed,
            @RequestBody @Valid UpdateHabitDayRequest request) {
        if (sinRed != null) {
            sinRedUseCase.cambiarEstadoDelDia(actor, HabitoId.of(habitId), date, request.active(), sinRed);
            return;
        }
        cambiarEstadoEnFechaUseCase.cambiarEstadoEnFecha(actor, HabitoId.of(habitId), date, request.active());
    }

    /**
     * "Los lunes a las 5 y los martes a las 4" (V39). Los SIETE dias, ya resueltos: la pantalla no
     * mezcla lo propio con lo general porque esa mezcla es la precedencia y vive acá.
     */
    @RequiresPermission(Permission.USE_APP)
    @GetMapping("/{habitId}/weekdays")
    public WeekdayScheduleResponse consultarSemana(@ActorAutenticado UserId actor, @PathVariable UUID habitId) {
        return WeekdayScheduleResponse.from(horarioSemanalUseCase.consultar(actor, HabitoId.of(habitId)));
    }

    /** `{weekday}` es el nombre de `DayOfWeek`: MONDAY..SUNDAY, igual que `activeWeekdays`. */
    @RequiresPermission(Permission.USE_APP)
    @PutMapping("/{habitId}/weekdays/{weekday}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void fijarDiaDeLaSemana(@ActorAutenticado UserId actor, @PathVariable UUID habitId,
            @PathVariable DayOfWeek weekday, HechoSinRed sinRed, @RequestBody @Valid WeekdayScheduleRequest request) {
        if (sinRed != null) {
            sinRedUseCase.fijarDiaDeLaSemana(actor, HabitoId.of(habitId), weekday, request.triggerTime(), request.limitTime(), sinRed);
            return;
        }
        horarioSemanalUseCase.fijar(actor, HabitoId.of(habitId), weekday, request.triggerTime(),
                request.limitTime());
    }

    /**
     * El AVISO de ese día de la semana, todas las semanas (spec 008, D-282). {@code 204}; {@code 400} con un
     * valor inválido; no consume cupo semanal. La hora tiene su propia ruta y no se mezclan: guardar la hora
     * desde un APK anterior no puede borrar el aviso.
     */
    @RequiresPermission(Permission.USE_APP)
    @PutMapping("/{habitId}/weekdays/{weekday}/reminder")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void fijarAvisoDelDia(@ActorAutenticado UserId actor, @PathVariable UUID habitId,
            @PathVariable DayOfWeek weekday, HechoSinRed sinRed, @RequestBody @Valid WeekdayReminderRequest request) {
        if (sinRed != null) {
            sinRedUseCase.fijarAvisoDelDia(actor, HabitoId.of(habitId), weekday, request.reminderEnabled(),
                    request.reminderMinutesList(), sinRed);
            return;
        }
        horarioSemanalUseCase.fijarRecordatorio(actor, HabitoId.of(habitId), weekday, request.reminderEnabled(),
                request.reminderMinutesList());
    }

    /**
     * Como suena la alarma del hábito para toda la semana (spec 009, D-283): sonido, vibración, voz y repetir.
     * {@code 204}; {@code 400} con sonido y vibración apagados, o con voz sin sonido; no consume cupo semanal.
     */
    @RequiresPermission(Permission.USE_APP)
    @PutMapping("/{habitId}/alarm")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void fijarAlarma(@ActorAutenticado UserId actor, @PathVariable UUID habitId, HechoSinRed sinRed,
            @RequestBody @Valid AlarmCombinationRequest request) {
        if (sinRed != null) {
            sinRedUseCase.fijarAlarma(actor, HabitoId.of(habitId), request.toCombination(), sinRed);
            return;
        }
        editarUseCase.fijarCombinacion(actor, HabitoId.of(habitId), request.toCombination());
    }

    /**
     * El AVISO del hábito entero, sin tocar su hora (D-373): lo que prende y apaga «la alarma del hábito». {@code 204}; {@code 400} con un valor
     * inválido; no consume cupo semanal, a diferencia del {@code PATCH}, que lleva la hora. Con {@code allWeekdays} los días que tenían un aviso propio
     * siguen a este.
     */
    @RequiresPermission(Permission.USE_APP)
    @PutMapping("/{habitId}/reminder")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void fijarAviso(@ActorAutenticado UserId actor, @PathVariable UUID habitId, HechoSinRed sinRed,
            @RequestBody @Valid HabitReminderRequest request) {
        if (sinRed != null) {
            sinRedUseCase.fijarAviso(actor, HabitoId.of(habitId), request.reminderEnabled(), request.reminderMinutesList(),
                    request.allWeekdays(), sinRed);
            return;
        }
        editarUseCase.fijarRecordatorio(actor, HabitoId.of(habitId), request.reminderEnabled(), request.reminderMinutesList(),
                request.allWeekdays());
    }

    /**
     * Como suena la alarma de ESE día de la semana, todas las semanas (spec 009, D-283). Mismas respuestas que
     * la general; hora, aviso y alarma son tres escrituras separadas y guardar una no borra las otras.
     */
    @RequiresPermission(Permission.USE_APP)
    @PutMapping("/{habitId}/weekdays/{weekday}/alarm")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void fijarAlarmaDelDia(@ActorAutenticado UserId actor, @PathVariable UUID habitId,
            @PathVariable DayOfWeek weekday, HechoSinRed sinRed, @RequestBody @Valid AlarmCombinationRequest request) {
        if (sinRed != null) {
            sinRedUseCase.fijarAlarmaDelDia(actor, HabitoId.of(habitId), weekday, request.toCombination(), sinRed);
            return;
        }
        horarioSemanalUseCase.fijarCombinacion(actor, HabitoId.of(habitId), weekday, request.toCombination());
    }

    /**
     * Apaga el hábito ESE día de la semana, todas las semanas (V40). `409` si es obligatorio del
     * programa, con el mismo criterio que la pausa: no es un permiso, la operación no aplica.
     */
    @RequiresPermission(Permission.USE_APP)
    @DeleteMapping("/{habitId}/weekdays/{weekday}/active")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void apagarDiaDeLaSemana(@ActorAutenticado UserId actor, @PathVariable UUID habitId,
            @PathVariable DayOfWeek weekday, HechoSinRed sinRed) {
        if (sinRed != null) {
            sinRedUseCase.apagarDiaDeLaSemana(actor, HabitoId.of(habitId), weekday, sinRed);
            return;
        }
        horarioSemanalUseCase.apagar(actor, HabitoId.of(habitId), weekday);
    }

    /** Ese día vuelve a regirse por el horario general. Idempotente: borrar lo que no está es 204. */
    @RequiresPermission(Permission.USE_APP)
    @DeleteMapping("/{habitId}/weekdays/{weekday}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void quitarDiaDeLaSemana(@ActorAutenticado UserId actor, @PathVariable UUID habitId,
            @PathVariable DayOfWeek weekday, HechoSinRed sinRed) {
        if (sinRed != null) {
            sinRedUseCase.quitarDiaDeLaSemana(actor, HabitoId.of(habitId), weekday, sinRed);
            return;
        }
        horarioSemanalUseCase.quitar(actor, HabitoId.of(habitId), weekday);
    }
}
