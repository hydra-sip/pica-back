package com.hydra.pica.plataforma_pica.torneo.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Los gastos administrativos que paga aparte quien se inscribe (PICA-283). */
class GastosAdministrativosTest {

    @Test
    void sinValorNoHayMontoNiTotal() {
        assertThat(GastosAdministrativos.monto(null, BigDecimal.TEN)).isNull();
        assertThat(GastosAdministrativos.total(null, BigDecimal.TEN)).isNull();
    }

    @Test
    void sinPorcentajeLosGastosSonCero() {
        BigDecimal monto = GastosAdministrativos.monto(new BigDecimal("1000"), null);

        assertThat(monto).isEqualTo(new BigDecimal("0.00"));
    }

    @ParameterizedTest
    @CsvSource({
            "20000, 10, 2000.00",
            "333.33, 10, 33.33",
            "333.35, 10, 33.34"
    })
    void elMontoEsElPorcentajeDelValorConDosDecimales(BigDecimal valor, BigDecimal pct, BigDecimal esperado) {
        BigDecimal monto = GastosAdministrativos.monto(valor, pct);

        assertThat(monto).isEqualTo(esperado);
    }

    @Test
    void elTotalEsElValorMasLosGastos() {
        BigDecimal total = GastosAdministrativos.total(new BigDecimal("20000"), new BigDecimal("7.5"));

        assertThat(total).isEqualByComparingTo("21500");
    }
}
