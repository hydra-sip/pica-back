package com.hydra.pica.plataforma_pica.health;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.hydra.pica.plataforma_pica.TestcontainersConfiguration;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Las métricas para el Prometheus del cluster (PICA-516): con el endpoint expuesto se leen sin token y traen los
 * pedidos HTTP, la JVM y el pool de la base; sin exponerlo, como en Railway, no existe.
 */
class MetricasPrometheusIntegracionTest {

    @Nested
    @SpringBootTest(properties = {
            "management.endpoints.web.exposure.include=health,info,prometheus",
            "management.metrics.tags.application=pica-back",
            "management.metrics.distribution.percentiles-histogram.http.server.requests=true"})
    @AutoConfigureMockMvc
    @AutoConfigureObservability(tracing = false)   // los tests apagan la exportación de métricas si no se pide
    @ActiveProfiles("dev")
    @Import(TestcontainersConfiguration.class)
    class Expuesto {

        @Autowired private MockMvc mockMvc;

        @Test
        void seLeeSinTokenConLosPedidosLaJvmYLaBase() throws Exception {
            mockMvc.perform(get("/actuator/health")).andExpect(status().isOk());

            mockMvc.perform(get("/actuator/prometheus"))
                    .andExpect(status().isOk())
                    .andExpect(content().string(Matchers.containsString("http_server_requests_seconds_bucket")))
                    .andExpect(content().string(Matchers.containsString("jvm_memory_used_bytes")))
                    .andExpect(content().string(Matchers.containsString("hikaricp_connections_active")))
                    .andExpect(content().string(Matchers.containsString("application=\"pica-back\"")));
        }
    }

    @Nested
    @SpringBootTest
    @AutoConfigureMockMvc
    @ActiveProfiles("dev")
    @Import(TestcontainersConfiguration.class)
    class SinExponer {

        @Autowired private MockMvc mockMvc;

        @Test
        void noExiste() throws Exception {
            mockMvc.perform(get("/actuator/prometheus")).andExpect(status().isNotFound());
        }
    }
}
