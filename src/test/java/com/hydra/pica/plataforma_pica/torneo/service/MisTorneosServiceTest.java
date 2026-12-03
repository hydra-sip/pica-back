package com.hydra.pica.plataforma_pica.torneo.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import com.hydra.pica.plataforma_pica.torneo.domain.EstadoTorneo;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;
import org.junit.jupiter.api.Test;

/** El pozo de cada fila de Mis torneos (PICA-201): la inscripción va entera al pozo. */
class MisTorneosServiceTest {

    @Test
    void sinValorDeInscripcionNoHayPozo() {
        Torneo torneo = torneo(EstadoTorneo.BORRADOR, null, 16);

        assertThat(MisTorneosService.pozo(torneo, 0)).isNull();
    }

    @Test
    void enBorradorSinCupoNoHayPozo() {
        Torneo torneo = torneo(EstadoTorneo.BORRADOR, "5000", null);

        assertThat(MisTorneosService.pozo(torneo, 0)).isNull();
    }

    @Test
    void enBorradorElPozoSeEstimaConElCupoCompleto() {
        Torneo torneo = torneo(EstadoTorneo.BORRADOR, "5000", 16);

        assertThat(MisTorneosService.pozo(torneo, 3)).isEqualByComparingTo("80000");
    }

    @Test
    void publicadoElPozoSaleDeLasConfirmadas() {
        Torneo torneo = torneo(EstadoTorneo.INSCRIPCION_ABIERTA, "1000", 8);

        assertThat(MisTorneosService.pozo(torneo, 2)).isEqualByComparingTo("2000");
    }

    private static Torneo torneo(EstadoTorneo estado, String valor, Integer cupo) {
        Torneo torneo = new Torneo();
        torneo.setEstado(estado);
        torneo.setValorInscripcion(valor == null ? null : new BigDecimal(valor));
        torneo.setCupoMaximo(cupo);
        return torneo;
    }
}
