package com.renaser.os.habits.infrastructure.adapter.in.rest.preferencia;

import com.renaser.os.habits.application.ports.in.preferencia.CambiarEstadoHabitoEnFechaUseCase;
import com.renaser.os.habits.application.ports.in.preferencia.ConsultarPreferenciasHorarioUseCase;
import com.renaser.os.habits.application.ports.in.preferencia.EditarHorarioSemanalUseCase;
import com.renaser.os.habits.application.ports.in.preferencia.EditarPreferenciaHorarioUseCase;
import com.renaser.os.habits.application.ports.in.preferencia.PreferenciasSinRedUseCase;
import com.renaser.os.habits.domain.model.habito.HabitoId;
import com.renaser.os.shared.domain.NotAuthorizedException;
import com.renaser.os.shared.domain.UserId;
import com.renaser.os.users.api.UserRole;
import com.renaser.os.users.api.UserStatus;
import com.renaser.os.users.api.UserSummary;
import com.renaser.os.users.api.UserSummaryFinder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** D-373: {@code PUT /habit-preferences/{habitId}/reminder}, el aviso del hábito entero. Contrato en {@code specs/008-recordatorio-por-dia/contracts}. */
@WebMvcTest(HabitPreferenceController.class)
@AutoConfigureMockMvc(addFilters = false)
class HabitPreferenceControllerAvisoTest {

    @Autowired MockMvc mvc;
    @MockitoBean EditarPreferenciaHorarioUseCase editar;
    @MockitoBean ConsultarPreferenciasHorarioUseCase consultar;
    @MockitoBean CambiarEstadoHabitoEnFechaUseCase cambiarEstadoEnFecha;
    @MockitoBean EditarHorarioSemanalUseCase horarioSemanal;
    @MockitoBean PreferenciasSinRedUseCase sinRed;
    @MockitoBean UserSummaryFinder users;
    private final UserId actor = UserId.of(UUID.randomUUID());
    private final HabitoId habito = HabitoId.of(UUID.randomUUID());

    @AfterEach
    void limpiar() {
        SecurityContextHolder.clearContext();
    }

    private void actor(UserStatus status) {
        when(users.findById(actor)).thenReturn(Optional.of(new UserSummary(actor, "Fixture", null, UserRole.TRAINEE, status)));
    }

    private ResultActions guardar(String cuerpo) throws Exception {
        return mvc.perform(put("/api/v1/habit-preferences/" + habito.value() + "/reminder").header("X-Actor-Id", actor.toString())
                .contentType("application/json").content(cuerpo));
    }

    @Test
    @DisplayName("Prender y apagar llegan al caso de uso con su alcance y responden 204")
    void prenderYApagar() throws Exception {
        actor(UserStatus.ACTIVE);

        guardar("{\"reminderEnabled\":true,\"reminderMinutesList\":[10,0],\"allWeekdays\":true}").andExpect(status().isNoContent());
        guardar("{\"reminderEnabled\":false,\"allWeekdays\":false}").andExpect(status().isNoContent());

        verify(editar).fijarRecordatorio(actor, habito, true, List.of(10, 0), true);
        verify(editar).fijarRecordatorio(actor, habito, false, null, false);
        verifyNoInteractions(sinRed, horarioSemanal);
    }

    /** Omitir un campo es un 400 y no un {@code false}: apagaría el aviso, o dejaría sonando un día, sin que nadie lo pida. */
    @Test
    @DisplayName("Omitir si avisa o a qué días vale es un 400")
    void omitirUnCampoEs400() throws Exception {
        actor(UserStatus.ACTIVE);

        guardar("{\"reminderMinutesList\":[10],\"allWeekdays\":true}").andExpect(status().isBadRequest());
        guardar("{\"reminderEnabled\":true,\"reminderMinutesList\":[10]}").andExpect(status().isBadRequest());
        guardar("{}").andExpect(status().isBadRequest());

        verifyNoInteractions(editar);
    }

    @Test
    @DisplayName("Una antelación fuera de rango es 400 y un hábito ajeno, 403")
    void losRechazosDelDominio() throws Exception {
        actor(UserStatus.ACTIVE);
        doThrow(new IllegalArgumentException("fuera de rango")).when(editar).fijarRecordatorio(any(), any(), anyBoolean(), any(), anyBoolean());
        guardar("{\"reminderEnabled\":true,\"reminderMinutesList\":[-1],\"allWeekdays\":true}").andExpect(status().isBadRequest());

        doThrow(new NotAuthorizedException("Solo puedes editar tus propios hábitos")).when(editar)
                .fijarRecordatorio(any(), any(), anyBoolean(), any(), anyBoolean());
        guardar("{\"reminderEnabled\":false,\"allWeekdays\":true}").andExpect(status().isForbidden());
    }

    /** Prueba negativa obligatoria: una cuenta suspendida no tiene USE_APP. */
    @Test
    @DisplayName("Una cuenta suspendida no puede: 403 y no toca nada")
    void cuentaSuspendida() throws Exception {
        actor(UserStatus.SUSPENDED);

        guardar("{\"reminderEnabled\":false,\"allWeekdays\":true}").andExpect(status().isForbidden());

        verifyNoInteractions(editar);
    }
}
