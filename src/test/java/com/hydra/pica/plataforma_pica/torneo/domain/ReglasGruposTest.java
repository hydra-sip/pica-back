package com.hydra.pica.plataforma_pica.torneo.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** Las reglas de la fase de grupos (CR-02). */
class ReglasGruposTest {

    @Test
    void completasTomaLoQueFaltaDeLasPorDefecto() {
        ReglasGrupos reglas = new ReglasGrupos(3, 1, 2, null);

        assertThat(reglas.completas()).isEqualTo(new ReglasGrupos(3, 1, 2, 1));
    }

    @Test
    void sinNingunaReglaSonLasPorDefecto() {
        ReglasGrupos reglas = new ReglasGrupos(null, null, null, null);

        assertThat(reglas.completas()).isEqualTo(new ReglasGrupos(4, 2, 3, 1));
    }

    @Test
    void enEliminacionDirectaElTorneoNoTieneReglas() {
        Torneo torneo = new Torneo();
        torneo.setFormato(Formato.ELIMINACION_DIRECTA);

        assertThat(ReglasGrupos.de(torneo)).isNull();
    }

    @Test
    void conGruposLasReglasSeLeenDelTorneo() {
        Torneo torneo = new Torneo();
        torneo.setFormato(Formato.GRUPOS_Y_ELIMINACION);
        torneo.setTamanioGrupo(3);
        torneo.setClasificanPorGrupo(1);
        torneo.setPuntosVictoria(2);
        torneo.setPuntosEmpate(1);

        assertThat(ReglasGrupos.de(torneo)).isEqualTo(new ReglasGrupos(3, 1, 2, 1));
    }

    @Test
    void losGruposSonLosQueEntranEnteros() {
        ReglasGrupos reglas = new ReglasGrupos(4, 2, 3, 1);

        assertThat(reglas.grupos(18)).isEqualTo(4);
    }
}
