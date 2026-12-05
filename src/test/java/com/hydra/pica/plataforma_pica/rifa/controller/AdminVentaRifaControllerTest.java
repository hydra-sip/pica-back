package com.hydra.pica.plataforma_pica.rifa.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import com.hydra.pica.plataforma_pica.common.config.JwtTestSupportConfiguration;
import com.hydra.pica.plataforma_pica.common.config.SecurityConfig;
import com.hydra.pica.plataforma_pica.common.config.WebConfig;
import com.hydra.pica.plataforma_pica.common.security.CurrentUserProvider;
import com.hydra.pica.plataforma_pica.rifa.domain.EstadoNumero;
import com.hydra.pica.plataforma_pica.rifa.dto.FiltroVentasRifa;
import com.hydra.pica.plataforma_pica.rifa.dto.VentaRifa;
import com.hydra.pica.plataforma_pica.rifa.service.VentasRifaService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** /api/v1/admin/rifas/ventas: el listado de ventas del backoffice y su descarga, con RIFA_ADMINISTRAR. */
@WebMvcTest(AdminVentaRifaController.class)
@ActiveProfiles("dev")
@Import({SecurityConfig.class, WebConfig.class, JwtTestSupportConfiguration.class})
class AdminVentaRifaControllerTest {

    private static final VentaRifa VENTA = new VentaRifa(7L, "Rifa del club", "Org Test", "org", 12, "R7-ABC",
            "Juan Pérez", "juanp", "DNI 30123456", Instant.parse("2026-11-20T15:00:00Z"), new BigDecimal("500.00"),
            "ARS", EstadoNumero.VENDIDO);

    @Autowired private MockMvc mockMvc;

    @MockitoBean private VentasRifaService ventasRifaService;
    @MockitoBean private CurrentUserProvider currentUserProvider;

    @BeforeEach
    void sesion() {
        when(currentUserProvider.getCurrentUserId()).thenReturn(Optional.of(3L));
    }

    @Test
    @DisplayName("Sin autenticación responde 401")
    void sinAutenticacion() throws Exception {
        mockMvc.perform(get("/api/v1/admin/rifas/ventas")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/admin/rifas/ventas/archivo").param("formato", "csv"))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(ventasRifaService);
    }

    @Test
    @WithMockUser(authorities = "RIFA_GESTIONAR")
    @DisplayName("Sin RIFA_ADMINISTRAR responde 403 SIN_PERMISO")
    void sinPermiso() throws Exception {
        mockMvc.perform(get("/api/v1/admin/rifas/ventas"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.codigo").value("SIN_PERMISO"));
        verifyNoInteractions(ventasRifaService);
    }

    @Test
    @WithMockUser(authorities = "RIFA_ADMINISTRAR")
    @DisplayName("GET /admin/rifas/ventas pasa los filtros al servicio y responde la página")
    void listar() throws Exception {
        when(ventasRifaService.listar(any(FiltroVentasRifa.class), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(VENTA), PageRequest.of(1, 10), 11));

        mockMvc.perform(get("/api/v1/admin/rifas/ventas")
                        .param("rifa", "club")
                        .param("organizador", "org")
                        .param("comprador", "30123456")
                        .param("estado", "VENDIDO")
                        .param("desde", "2026-11-01")
                        .param("hasta", "2026-11-30")
                        .param("page", "1")
                        .param("size", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].numero").value(12))
                .andExpect(jsonPath("$.content[0].compradorUsername").value("juanp"))
                .andExpect(jsonPath("$.content[0].compradorDocumento").value("DNI 30123456"))
                .andExpect(jsonPath("$.page.totalElements").value(11));

        ArgumentCaptor<FiltroVentasRifa> filtro = ArgumentCaptor.forClass(FiltroVentasRifa.class);
        ArgumentCaptor<Pageable> pagina = ArgumentCaptor.forClass(Pageable.class);
        verify(ventasRifaService).listar(filtro.capture(), pagina.capture());
        assertThat(filtro.getValue()).isEqualTo(new FiltroVentasRifa(null, "club", "org", "30123456",
                EstadoNumero.VENDIDO, LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30)));
        assertThat(pagina.getValue()).isEqualTo(PageRequest.of(1, 10));
    }

    @Test
    @WithMockUser(authorities = "RIFA_ADMINISTRAR")
    @DisplayName("Una fecha mal escrita responde 400")
    void fechaInvalida() throws Exception {
        mockMvc.perform(get("/api/v1/admin/rifas/ventas").param("desde", "01/11/2026"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(ventasRifaService);
    }

    @Test
    @WithMockUser(authorities = "RIFA_ADMINISTRAR")
    @DisplayName("GET /admin/rifas/ventas/archivo baja las ventas filtradas en CSV o PDF")
    void descargar() throws Exception {
        when(ventasRifaService.todas(any(FiltroVentasRifa.class))).thenReturn(List.of(VENTA));

        mockMvc.perform(get("/api/v1/admin/rifas/ventas/archivo").param("formato", "csv").param("comprador", "juan"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "text/csv;charset=UTF-8"))
                .andExpect(header().string("Content-Disposition", "attachment; filename=\"ventas-rifas.csv\""));
        mockMvc.perform(get("/api/v1/admin/rifas/ventas/archivo").param("formato", "pdf"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "application/pdf"));
        mockMvc.perform(get("/api/v1/admin/rifas/ventas/archivo").param("formato", "xlsx"))
                .andExpect(status().isBadRequest());
    }
}
