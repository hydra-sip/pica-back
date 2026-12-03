package com.hydra.pica.plataforma_pica.torneo.dto;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import com.hydra.pica.plataforma_pica.torneo.domain.Reprogramacion;
import org.junit.jupiter.api.Test;

/** Una reprogramación del historial público (CR-01). */
class ReprogramacionDetalleTest {

    @Test
    void mientrasNoSeResuelveElPlazoSigueAbierto() {
        Reprogramacion reprogramacion = new Reprogramacion();

        assertThat(ReprogramacionDetalle.de(reprogramacion).plazoAbierto()).isTrue();
    }

    @Test
    void conElPlazoResueltoYaNoEstaAbierto() {
        Reprogramacion reprogramacion = new Reprogramacion();
        reprogramacion.setPlazoProcesadoEn(Instant.parse("2026-12-01T12:00:00Z"));
        reprogramacion.setRechazos(2);

        ReprogramacionDetalle detalle = ReprogramacionDetalle.de(reprogramacion);

        assertThat(detalle.plazoAbierto()).isFalse();
        assertThat(detalle.rechazos()).isEqualTo(2);
    }
}
