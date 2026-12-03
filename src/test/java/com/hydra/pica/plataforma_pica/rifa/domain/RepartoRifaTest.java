package com.hydra.pica.plataforma_pica.rifa.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Cómo se reparte lo vendido de una rifa (HU-405): el % destinado al torneo va a su pozo y el resto a los premios,
 * sin perder centavos.
 */
class RepartoRifaTest {

    @Test
    void unaVentaDeUnaRifaSinTorneoVaEnteraALosPremios() {
        RepartoRifa reparto = RepartoRifa.de(rifa("500", 0), 2);

        assertThat(reparto).isEqualTo(reparto("1000.00", "0.00", "1000.00"));
    }

    @Test
    void unaVentaDeUnaRifaConTorneoSumaAlPozoDeLaRifaElResto() {
        RepartoRifa reparto = RepartoRifa.de(rifa("500", 30), 2);

        assertThat(reparto).isEqualTo(reparto("1000.00", "300.00", "700.00"));
    }

    @Test
    void variasVentasSeguidasAcumulanSinDiferencias() {
        // un precio y un % que no dan redondo, para que se note si se pierde algún centavo
        RepartoRifa reparto = RepartoRifa.de(rifa("333.33", 33), 6);

        assertThat(reparto).isEqualTo(reparto("1999.98", "659.99", "1339.99"));
        assertThat(reparto.alPozoTorneo().add(reparto.aPremios())).isEqualByComparingTo(reparto.recaudado());
    }

    @Test
    void sinVentasNoHayNadaQueRepartir() {
        assertThat(RepartoRifa.de(rifa("500", 30), 0)).isEqualTo(reparto("0.00", "0.00", "0.00"));
    }

    @Test
    void elMedioCentavoDelPozoSeRedondeaHaciaArribaYLoPierdenLosPremios() {
        RepartoRifa reparto = RepartoRifa.deLoRecaudado(new BigDecimal("0.10"), 5);

        assertThat(reparto).isEqualTo(reparto("0.10", "0.01", "0.09"));
    }

    @ParameterizedTest
    @CsvSource({"1500.00, 20, 300.00", "1500.00, 0, 0.00", "100.01, 99, 99.01", "0.03, 50, 0.02"})
    void loQueVaAlPozoYALosPremiosSumaSiempreLoRecaudado(String recaudado, int pct, String alPozo) {
        RepartoRifa reparto = RepartoRifa.deLoRecaudado(new BigDecimal(recaudado), pct);

        assertThat(reparto.alPozoTorneo()).isEqualByComparingTo(alPozo);
        assertThat(reparto.alPozoTorneo().add(reparto.aPremios())).isEqualByComparingTo(recaudado);
    }

    private static Rifa rifa(String precio, int pctDestinadoTorneo) {
        Rifa rifa = new Rifa();
        rifa.setPrecioNumero(new BigDecimal(precio));
        rifa.setPctDestinadoTorneo(pctDestinadoTorneo);
        return rifa;
    }

    private static RepartoRifa reparto(String recaudado, String alPozoTorneo, String aPremios) {
        return new RepartoRifa(new BigDecimal(recaudado), new BigDecimal(alPozoTorneo), new BigDecimal(aPremios));
    }
}
