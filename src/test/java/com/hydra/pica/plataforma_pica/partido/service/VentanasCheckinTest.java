package com.hydra.pica.plataforma_pica.partido.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;

import com.hydra.pica.plataforma_pica.common.config.PartidoConfig.PartidoProperties;
import com.hydra.pica.plataforma_pica.partido.domain.Partido;
import com.hydra.pica.plataforma_pica.partido.dto.CheckinPartido.EstadoVentana;
import com.hydra.pica.plataforma_pica.partido.dto.CheckinPartido.VentanaCheckin;
import com.hydra.pica.plataforma_pica.torneo.domain.EstadoTorneo;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** La ventana de check-in de un partido (HU-308): sale de la fecha del partido y la configuración del torneo. */
class VentanasCheckinTest {

    private static final Instant PARTIDO = Instant.parse("2031-03-10T18:30:00Z");
    private static final VentanaCheckin VENTANA =
            new VentanaCheckin(Instant.parse("2031-03-10T18:00:00Z"), Instant.parse("2031-03-10T18:15:00Z"));

    private final VentanasCheckin ventanas =
            new VentanasCheckin(new PartidoProperties(Duration.ofMinutes(15), Duration.ofMinutes(2)));

    private Torneo torneo;
    private Partido partido;

    @BeforeEach
    void conCheckinDe30Y15() {
        torneo = Entidades.torneo(1L, Entidades.usuario(9L, "org"), EstadoTorneo.EN_CURSO);
        torneo.setCheckinMinAntes(30);
        torneo.setCheckinDuracionMin(15);
        partido = Entidades.partido(10L, torneo, 1, 1);
        partido.setFechaProgramada(PARTIDO);
    }

    @Test
    void laVentanaAbreLosMinutosAntesQueDiceElTorneoYDuraLoQueDice() {
        VentanaCheckin ventana = VentanasCheckin.de(partido);

        assertThat(ventana).isEqualTo(VENTANA);
    }

    @Test
    void sinConfiguracionEnElTorneoNoHayVentana() {
        torneo.setCheckinMinAntes(null);
        torneo.setCheckinDuracionMin(null);

        assertThat(VentanasCheckin.de(partido)).isNull();
    }

    @Test
    void sinFechaEnElPartidoNoHayVentana() {
        partido.setFechaProgramada(null);

        assertThat(VentanasCheckin.de(partido)).isNull();
    }

    @ParameterizedTest(name = "a las {0}: {1}")
    @CsvSource({
            "17:57, ANTES",
            "17:58, ABIERTA",
            "17:59, ABIERTA",
            "18:16, ABIERTA",
            "18:17, ABIERTA",
            "18:18, CERRADA"
    })
    void laVentanaTieneDosMinutosDeToleranciaEnCadaExtremo(String hora, EstadoVentana esperado) {
        Instant ahora = Instant.parse("2031-03-10T" + hora + ":00Z");

        assertThat(ventanas.estado(VENTANA, ahora)).isEqualTo(esperado);
    }

    @Test
    void sinVentanaElEstadoEsSinVentana() {
        assertThat(ventanas.estado(null, PARTIDO)).isEqualTo(EstadoVentana.SIN_VENTANA);
    }
}
