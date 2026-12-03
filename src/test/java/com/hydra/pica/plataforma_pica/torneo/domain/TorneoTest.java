package com.hydra.pica.plataforma_pica.torneo.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** Las reglas de grupos del torneo van en cuatro columnas (CR-02). */
class TorneoTest {

    @Test
    void conReglasDeGruposSeCopianALasCuatroColumnas() {
        Torneo torneo = new Torneo();

        torneo.setReglasGrupos(new ReglasGrupos(4, 2, 3, 1));

        assertThat(torneo.getTamanioGrupo()).isEqualTo(4);
        assertThat(torneo.getClasificanPorGrupo()).isEqualTo(2);
        assertThat(torneo.getPuntosVictoria()).isEqualTo(3);
        assertThat(torneo.getPuntosEmpate()).isEqualTo(1);
    }

    @Test
    void pasarAEliminacionDirectaVaciaLasReglas() {
        Torneo torneo = new Torneo();
        torneo.setReglasGrupos(new ReglasGrupos(4, 2, 3, 1));

        torneo.setReglasGrupos(null);

        assertThat(torneo.getTamanioGrupo()).isNull();
        assertThat(torneo.getClasificanPorGrupo()).isNull();
        assertThat(torneo.getPuntosVictoria()).isNull();
        assertThat(torneo.getPuntosEmpate()).isNull();
    }
}
