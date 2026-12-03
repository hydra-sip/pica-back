package com.hydra.pica.plataforma_pica.rifa.dto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;

import org.junit.jupiter.api.Test;

/** Los porcentajes de una rifa llegan como decimales y se guardan enteros. */
class PedidosRifaTest {

    @Test
    void sinLoDestinadoAlTorneoEsCero() {
        assertThat(rifa(null).pctDestinadoTorneoEntero()).isZero();
        assertThat(rifa(new BigDecimal("35")).pctDestinadoTorneoEntero()).isEqualTo(35);
    }

    @Test
    void elPorcentajeDeUnPremioEsEntero() {
        assertThat(new PremioRifaRequest(new BigDecimal("60.0"), null).pctEntero()).isEqualTo(60);
        assertThatThrownBy(() -> new PremioRifaRequest(new BigDecimal("60.5"), null).pctEntero())
                .isInstanceOf(ArithmeticException.class);
    }

    private static RifaRequest rifa(BigDecimal pctDestinadoTorneo) {
        return new RifaRequest("Rifa", null, 1, 100, new BigDecimal("500"), null, null, null, null, pctDestinadoTorneo);
    }
}
