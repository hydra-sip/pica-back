package com.hydra.pica.plataforma_pica.reputacion.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hydra.pica.plataforma_pica.common.config.JwtTestSupportConfiguration;
import com.hydra.pica.plataforma_pica.common.config.SecurityConfig;
import com.hydra.pica.plataforma_pica.common.config.WebConfig;
import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import com.hydra.pica.plataforma_pica.common.error.NoEncontradoException;
import com.hydra.pica.plataforma_pica.reputacion.dto.HistorialCompetitivo;
import com.hydra.pica.plataforma_pica.reputacion.dto.InsigniaObtenida;
import com.hydra.pica.plataforma_pica.reputacion.dto.PerfilJugador;
import com.hydra.pica.plataforma_pica.reputacion.dto.PerfilJugador.IndiceFairPlay;
import com.hydra.pica.plataforma_pica.reputacion.dto.PerfilJugador.TorneoJugado;
import com.hydra.pica.plataforma_pica.reputacion.dto.RifaGanada;
import com.hydra.pica.plataforma_pica.reputacion.service.PerfilJugadorService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** El perfil público del jugador (HU-801) por HTTP: sin sesión y solo con las claves públicas. */
@WebMvcTest(PerfilJugadorController.class)
@ActiveProfiles("dev")
@Import({SecurityConfig.class, WebConfig.class, JwtTestSupportConfiguration.class})
class PerfilJugadorControllerTest {

    private static final Instant CUANDO = Instant.parse("2026-11-18T15:00:00Z");

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;

    @MockitoBean private PerfilJugadorService perfilJugadorService;

    /** Un campo privado agregado por error (email, documento, datos bancarios) rompe este test. */
    @Test
    void elPerfilTraeSoloLasClavesPublicas() throws Exception {
        when(perfilJugadorService.ver(7L)).thenReturn(new PerfilJugador(7L, "jugador_claves", "Juan Pérez", null,
                new HistorialCompetitivo(1, 1, 0, 1), new IndiceFairPlay(100, null),
                List.of(new TorneoJugado(3L, "copa-de-las-claves", "Copa de las claves", "Ajedrez", CUANDO, 1, null)),
                List.of(new RifaGanada(4L, "Rifa de las claves", null, null, null, 1, 3, CUANDO)),
                List.of(new InsigniaObtenida("PRIMER_TORNEO_JUGADO", "Primer torneo", "Jugó su primer torneo",
                        "trofeo", CUANDO))));

        String cuerpo = mockMvc.perform(get("/api/v1/usuarios/7/perfil"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        JsonNode perfil = objectMapper.readTree(cuerpo);
        assertThat(claves(perfil)).containsExactlyInAnyOrder(
                "id", "username", "nombreCompleto", "avatar", "historial", "fairPlay",
                "ultimosTorneos", "rifasGanadas", "insignias");
        assertThat(claves(perfil.get("historial"))).containsExactlyInAnyOrder(
                "torneosJugados", "victorias", "derrotas", "podios");
        assertThat(claves(perfil.get("fairPlay"))).containsExactlyInAnyOrder("valor", "actualizadoEn");
        assertThat(claves(perfil.get("ultimosTorneos").get(0))).containsExactlyInAnyOrder(
                "torneoId", "slug", "nombre", "disciplina", "fechaFin", "posicion", "equipo");
        assertThat(claves(perfil.get("rifasGanadas").get(0))).containsExactlyInAnyOrder(
                "rifaId", "rifaTitulo", "torneoId", "torneoNombre", "torneoSlug", "puesto", "numeroGanador", "fecha");
        assertThat(claves(perfil.get("insignias").get(0))).containsExactlyInAnyOrder(
                "codigo", "nombre", "descripcion", "icono", "otorgadaEn");
    }

    @Test
    void sinSesionUnUsuarioQueNoExisteDa404ConSuCodigo() throws Exception {
        when(perfilJugadorService.ver(99L)).thenThrow(
                new NoEncontradoException(CodigoError.USUARIO_NO_ENCONTRADO, "No existe el usuario 99"));

        mockMvc.perform(get("/api/v1/usuarios/99/perfil"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.codigo").value("USUARIO_NO_ENCONTRADO"));
    }

    private static List<String> claves(JsonNode objeto) {
        List<String> claves = new ArrayList<>();
        objeto.fieldNames().forEachRemaining(claves::add);
        return claves;
    }
}
