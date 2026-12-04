package com.hydra.pica.plataforma_pica.common.archivo;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;

import org.junit.jupiter.api.Test;

class PlanillaTest {

    @Test
    void unCampoConPuntoYComaOComillasVaEntreComillas() {
        StringBuilder csv = Planilla.csv();
        Planilla.fila(csv, "Rifa; la del club", "Dijo \"hola\"", "simple");

        assertThat(csv.toString()).isEqualTo("\uFEFF\"Rifa; la del club\";\"Dijo \"\"hola\"\"\";simple\r\n");
    }

    @Test
    void montosYFechasEnFormatoArgentino() {
        assertThat(Planilla.pesos(new BigDecimal("4400"))).isEqualTo("$ 4.400,00");
        assertThat(Planilla.decimal(new BigDecimal("4400.5"))).isEqualTo("4400,50");
        // 15 UTC son las 12 en Argentina
        assertThat(Planilla.fechaHora(Instant.parse("2026-11-10T15:00:00Z"))).isEqualTo("10/11/2026 12:00");
        assertThat(Planilla.fechaHora(null)).isEmpty();
    }
}
