package com.hydra.pica.plataforma_pica.inscripcion.domain;

import static com.hydra.pica.plataforma_pica.inscripcion.domain.Entidades.deEquipo;
import static com.hydra.pica.plataforma_pica.inscripcion.domain.Entidades.individual;
import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** Quién responde por la inscripción: el participante de la individual, el capitán de la de equipo. */
class InscripcionTest {

    @Test
    void laIndividualRespondePorSuParticipante() {
        Inscripcion inscripcion = individual();

        assertThat(inscripcion.esDeEquipo()).isFalse();
        assertThat(inscripcion.titular()).isSameAs(inscripcion.getUsuario());
    }

    @Test
    void laDeEquipoRespondePorSuCapitan() {
        Inscripcion inscripcion = deEquipo();

        assertThat(inscripcion.esDeEquipo()).isTrue();
        assertThat(inscripcion.titular()).isSameAs(inscripcion.getEquipo().getCapitan());
    }
}
