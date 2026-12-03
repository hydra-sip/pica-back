package com.hydra.pica.plataforma_pica.partido.dto;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** El nombre de cada ronda de la llave, por las que faltan hasta la final. */
class RondaBracketTest {

    @ParameterizedTest(name = "ronda {0} de {1}: {2}")
    @CsvSource({
            "3, 3, Final",
            "2, 3, Semifinal",
            "1, 3, Cuartos de final",
            "1, 4, Octavos de final",
            "1, 5, Ronda 1",
            "2, 6, Ronda 2"
    })
    void cadaRondaSeNombraPorLasQueFaltanHastaLaFinal(int ronda, int rondas, String nombre) {
        assertThat(RondaBracket.nombre(ronda, rondas)).isEqualTo(nombre);
    }
}
