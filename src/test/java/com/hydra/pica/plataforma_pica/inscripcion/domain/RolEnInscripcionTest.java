package com.hydra.pica.plataforma_pica.inscripcion.domain;

import static com.hydra.pica.plataforma_pica.inscripcion.domain.Entidades.deEquipo;
import static com.hydra.pica.plataforma_pica.inscripcion.domain.Entidades.individual;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Named.named;
import static org.junit.jupiter.params.provider.Arguments.arguments;

import java.util.stream.Stream;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class RolEnInscripcionTest {

    @ParameterizedTest(name = "{0} (usuario {1}) la mira como {2}")
    @MethodSource("quienMira")
    void elDetalleDiceConQueRolLoMiraCadaUno(Inscripcion inscripcion, long usuarioId, RolEnInscripcion rol) {
        assertThat(RolEnInscripcion.de(inscripcion, usuarioId)).isEqualTo(rol);
    }

    // el organizador es el 1, el participante de la individual el 2 y el capitán del equipo el 3
    static Stream<Arguments> quienMira() {
        return Stream.of(
                arguments(named("la de equipo", deEquipo()), 3L, RolEnInscripcion.CAPITAN),
                arguments(named("la de equipo", deEquipo()), 2L, RolEnInscripcion.JUGADOR),
                arguments(named("la de equipo", deEquipo()), 1L, RolEnInscripcion.ORGANIZADOR),
                arguments(named("la individual", individual()), 2L, RolEnInscripcion.INDIVIDUAL),
                arguments(named("la individual", individual()), 1L, RolEnInscripcion.ORGANIZADOR));
    }
}
