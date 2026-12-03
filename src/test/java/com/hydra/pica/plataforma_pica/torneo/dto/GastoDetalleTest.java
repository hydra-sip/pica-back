package com.hydra.pica.plataforma_pica.torneo.dto;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import com.hydra.pica.plataforma_pica.billetera.domain.Custodia;
import com.hydra.pica.plataforma_pica.billetera.domain.EstadoCustodia;
import com.hydra.pica.plataforma_pica.billetera.domain.Movimiento;
import com.hydra.pica.plataforma_pica.torneo.domain.EstadoPagoGasto;
import com.hydra.pica.plataforma_pica.torneo.domain.Gasto;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Dónde está el pago de un gasto previsto (HU-604). */
class GastoDetalleTest {

    @Test
    void unGastoPrevistoSinPagarEstaPendiente() {
        Gasto gasto = gasto();

        assertThat(GastoDetalle.estadoPago(gasto)).isEqualTo(EstadoPagoGasto.PENDIENTE);
    }

    @Test
    void unGastoComunConSuPagoEstaPagado() {
        Gasto gasto = gasto();
        gasto.setMontoAbonado(new BigDecimal("500.00"));

        assertThat(GastoDetalle.estadoPago(gasto)).isEqualTo(EstadoPagoGasto.PAGADO);
    }

    @Test
    void unHonorarioDepositadoSinCustodiaTodaviaEstaEnCustodia() {
        Gasto gasto = gasto();
        gasto.setMovimiento(new Movimiento());

        assertThat(GastoDetalle.estadoPago(gasto)).isEqualTo(EstadoPagoGasto.EN_CUSTODIA);
    }

    @ParameterizedTest
    @CsvSource({"RETENIDA, EN_CUSTODIA", "LIBERADA, ACREDITADO", "REINTEGRADA, REINTEGRADO"})
    void unHonorarioDepositadoSigueAlEstadoDeLaCustodia(EstadoCustodia custodia, EstadoPagoGasto esperado) {
        Gasto gasto = gasto();
        gasto.setMovimiento(deposito(custodia));

        assertThat(GastoDetalle.estadoPago(gasto)).isEqualTo(esperado);
    }

    private static Gasto gasto() {
        Gasto gasto = new Gasto(new Torneo(), 1);
        gasto.setMonto(new BigDecimal("500.00"));
        return gasto;
    }

    private static Movimiento deposito(EstadoCustodia estado) {
        Custodia custodia = new Custodia();
        custodia.setEstado(estado);
        Movimiento deposito = new Movimiento();
        deposito.setCustodia(custodia);
        return deposito;
    }
}
