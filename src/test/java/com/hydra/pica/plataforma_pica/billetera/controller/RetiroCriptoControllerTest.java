package com.hydra.pica.plataforma_pica.billetera.controller;

import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Instant;
import java.util.Optional;

import com.hydra.pica.plataforma_pica.billetera.domain.RetiroCripto;
import com.hydra.pica.plataforma_pica.billetera.service.RetiroCriptoService;
import com.hydra.pica.plataforma_pica.common.config.CriptoConfig;
import com.hydra.pica.plataforma_pica.common.config.JwtTestSupportConfiguration;
import com.hydra.pica.plataforma_pica.common.config.SecurityConfig;
import com.hydra.pica.plataforma_pica.common.config.WebConfig;
import com.hydra.pica.plataforma_pica.common.security.CurrentUserProvider;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** El retiro a la wallet por HTTP (HU-610): la sesión, la validación y la forma de la respuesta. */
@WebMvcTest(RetiroCriptoController.class)
@ActiveProfiles("dev")
@Import({SecurityConfig.class, WebConfig.class, JwtTestSupportConfiguration.class, CriptoConfig.class})
class RetiroCriptoControllerTest {

    private static final Long USUARIO_ID = 42L;
    private static final String WALLET = "0x262dfbfa37436e5b99a53377e633509d1a9b301a";

    @Autowired private MockMvc mockMvc;

    @MockitoBean private RetiroCriptoService retiroCriptoService;
    @MockitoBean private CurrentUserProvider currentUserProvider;

    @Test
    void sinSesionNoSePideUnRetiro() throws Exception {
        mockMvc.perform(post("/api/v1/billetera/retiros/cripto")
                        .contentType(APPLICATION_JSON)
                        .content("{\"monto\": 1000, \"destino\": \"" + WALLET + "\"}"))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(retiroCriptoService);
    }

    @Test
    @WithMockUser
    void conSesionDevuelveElPermisoParaCobrar() throws Exception {
        when(currentUserProvider.getCurrentUserId()).thenReturn(Optional.of(USUARIO_ID));
        when(retiroCriptoService.solicitar(USUARIO_ID, new BigDecimal("1000"), WALLET)).thenReturn(retiro());

        mockMvc.perform(post("/api/v1/billetera/retiros/cripto")
                        .contentType(APPLICATION_JSON)
                        .content("{\"monto\": 1000, \"destino\": \"" + WALLET + "\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.destino").value(WALLET))
                .andExpect(jsonPath("$.montoWei").value("10000000000000"))
                .andExpect(jsonPath("$.vence").value(1800000000))
                .andExpect(jsonPath("$.estado").value("PENDIENTE"));
    }

    @Test
    @WithMockUser
    void unaWalletQueNoEsUnaDireccionEs400() throws Exception {
        when(currentUserProvider.getCurrentUserId()).thenReturn(Optional.of(USUARIO_ID));

        mockMvc.perform(post("/api/v1/billetera/retiros/cripto")
                        .contentType(APPLICATION_JSON)
                        .content("{\"monto\": 1000, \"destino\": \"0x123\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.codigo").value("VALIDACION"));

        verifyNoInteractions(retiroCriptoService);
    }

    private static RetiroCripto retiro() {
        RetiroCripto retiro = new RetiroCripto();
        retiro.setReferencia("0x" + "ab".repeat(32));
        retiro.setDestino(WALLET);
        retiro.setMontoPesos(new BigDecimal("1000.00"));
        retiro.setMontoWei(new BigInteger("10000000000000"));
        retiro.setVenceEn(Instant.ofEpochSecond(1_800_000_000L));
        return retiro;
    }
}
