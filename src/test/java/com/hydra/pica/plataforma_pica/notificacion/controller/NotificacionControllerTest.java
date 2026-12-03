package com.hydra.pica.plataforma_pica.notificacion.controller;

import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.hydra.pica.plataforma_pica.common.config.JwtTestSupportConfiguration;
import com.hydra.pica.plataforma_pica.common.config.SecurityConfig;
import com.hydra.pica.plataforma_pica.common.config.WebConfig;
import com.hydra.pica.plataforma_pica.common.security.CurrentUserProvider;
import com.hydra.pica.plataforma_pica.notificacion.domain.TipoNotificacion;
import com.hydra.pica.plataforma_pica.notificacion.dto.NotificacionDetalle;
import com.hydra.pica.plataforma_pica.notificacion.service.NotificacionService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpMethod;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** El centro de notificaciones por HTTP (HU-808): pide sesión y devuelve la página de las del usuario. */
@WebMvcTest(NotificacionController.class)
@ActiveProfiles("dev")
@Import({SecurityConfig.class, WebConfig.class, JwtTestSupportConfiguration.class})
class NotificacionControllerTest {

    @Autowired private MockMvc mockMvc;

    @MockitoBean private NotificacionService notificacionService;
    @MockitoBean private CurrentUserProvider currentUserProvider;

    @ParameterizedTest(name = "{0} {1}")
    @CsvSource({"GET, /api/v1/me/notificaciones", "POST, /api/v1/me/notificaciones/1/leida",
            "POST, /api/v1/me/notificaciones/leidas"})
    void sinSesion(String metodo, String ruta) throws Exception {
        mockMvc.perform(request(HttpMethod.valueOf(metodo), ruta))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(notificacionService);
    }

    @Test
    @WithMockUser
    void laCampanaPideLasNoLeidasDeAUnaYUsaElTotalComoContador() throws Exception {
        when(currentUserProvider.getCurrentUserId()).thenReturn(Optional.of(7L));
        NotificacionDetalle rival = new NotificacionDetalle(50L, TipoNotificacion.RIVAL_ASIGNADO, "Tu rival: Los Halcones",
                "Cuartos de final", "/torneos/copa", Map.of("partidoId", 3), null,
                Instant.parse("2031-03-10T18:00:00Z"));
        when(notificacionService.listar(7L, false, 0, 1))
                .thenReturn(new PageImpl<>(List.of(rival), PageRequest.of(0, 1), 4));

        mockMvc.perform(get("/api/v1/me/notificaciones").param("leida", "false").param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].titulo").value("Tu rival: Los Halcones"))
                .andExpect(jsonPath("$.content[0].datos.partidoId").value(3))
                .andExpect(jsonPath("$.page.totalElements").value(4));
    }
}
