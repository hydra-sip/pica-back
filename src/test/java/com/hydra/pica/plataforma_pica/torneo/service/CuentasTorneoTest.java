package com.hydra.pica.plataforma_pica.torneo.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;
import org.junit.jupiter.api.Test;

/** Las cuentas del esquema económico (HU-601): recaudación, gastos y pozo neto. */
class CuentasTorneoTest {

    @Test
    void elPozoNetoEsLaRecaudacionMenosLosGastos() {
        CuentasTorneo cuentas = CuentasTorneo.de(conValor("20000"), 16, new BigDecimal("50000"));

        assertThat(cuentas.recaudacion()).isEqualByComparingTo("320000");
        assertThat(cuentas.pozoNeto()).isEqualByComparingTo("270000");
    }

    @Test
    void sinValorDeInscripcionNoHayRecaudacionNiPozo() {
        CuentasTorneo cuentas = CuentasTorneo.de(new Torneo(), 16, BigDecimal.ZERO);

        assertThat(cuentas.recaudacion()).isNull();
        assertThat(cuentas.pozoNeto()).isNull();
        assertThat(cuentas.gastos()).isEqualByComparingTo("0");
    }

    @Test
    void sinParticipantesNoHayRecaudacion() {
        CuentasTorneo cuentas = CuentasTorneo.de(conValor("20000"), null, BigDecimal.ZERO);

        assertThat(cuentas.recaudacion()).isNull();
        assertThat(cuentas.delPuesto(new BigDecimal("60"))).isNull();
    }

    @Test
    void siLosGastosSuperanLaRecaudacionElPozoQuedaNegativo() {
        CuentasTorneo cuentas = CuentasTorneo.de(conValor("1000"), 2, new BigDecimal("2500"));

        assertThat(cuentas.pozoNeto()).isEqualByComparingTo("-500");
    }

    @Test
    void loDeCadaPuestoEsSuPorcentajeDelPozoNetoConDosDecimales() {
        CuentasTorneo cuentas = CuentasTorneo.de(conValor("1000"), 3, BigDecimal.ZERO);

        assertThat(cuentas.delPuesto(new BigDecimal("33.33"))).isEqualTo(new BigDecimal("999.90"));
        assertThat(cuentas.delPuesto(null)).isNull();
    }

    private static Torneo conValor(String valor) {
        Torneo torneo = new Torneo();
        torneo.setValorInscripcion(new BigDecimal(valor));
        return torneo;
    }
}
