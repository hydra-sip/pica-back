package com.hydra.pica.plataforma_pica.torneo.dto;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import com.hydra.pica.plataforma_pica.torneo.domain.EstadoTorneo;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** Una fila de Mis torneos (PICA-201). */
class MiTorneoResumenTest {

    @Test
    void enBorradorElPozoEsEstimado() {
        Torneo torneo = new Torneo();

        MiTorneoResumen fila = MiTorneoResumen.de(torneo, 0, new BigDecimal("80000"));

        assertThat(fila.pozoEstimado()).isTrue();
        assertThat(fila.pozo()).isEqualByComparingTo("80000");
    }

    @ParameterizedTest
    @EnumSource(value = EstadoTorneo.class, names = "BORRADOR", mode = EnumSource.Mode.EXCLUDE)
    void publicadoElPozoEsElReal(EstadoTorneo estado) {
        Torneo torneo = new Torneo();
        torneo.setEstado(estado);

        MiTorneoResumen fila = MiTorneoResumen.de(torneo, 2, new BigDecimal("2000"));

        assertThat(fila.pozoEstimado()).isFalse();
        assertThat(fila.inscriptos()).isEqualTo(2);
        assertThat(fila.pasoPendiente()).isNull();
    }
}
