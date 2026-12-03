package com.hydra.pica.plataforma_pica.common.web;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;


import com.hydra.pica.plataforma_pica.TestcontainersConfiguration;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/**
 * El id de cada request (RNF-OBS-01) con la cadena de filtros real: el filtro va antes de Spring Security, así que
 * también los 401 llevan el header y el {@code requestId}. El filtro en sí está en RequestIdFilterTest.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
@Import(TestcontainersConfiguration.class)
class RequestIdIntegracionTest {

    private static final String HEADER = "X-Request-Id";

    @Autowired private MockMvc mockMvc;

    @Test
    void elDeUnErrorDeSpringSecurityVieneEnElBody() throws Exception {
        mockMvc.perform(get("/api/v1/usuarios/me").header(HEADER, "id-del-401"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(HEADER, "id-del-401"))
                .andExpect(jsonPath("$.codigo").value("NO_AUTENTICADO"))
                .andExpect(jsonPath("$.requestId").value("id-del-401"));
    }
}
