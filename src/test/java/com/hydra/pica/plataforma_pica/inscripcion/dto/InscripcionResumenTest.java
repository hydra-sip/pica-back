package com.hydra.pica.plataforma_pica.inscripcion.dto;

import static com.hydra.pica.plataforma_pica.inscripcion.dto.Entidades.deEquipo;
import static com.hydra.pica.plataforma_pica.inscripcion.dto.Entidades.individual;
import static com.hydra.pica.plataforma_pica.inscripcion.dto.Entidades.torneo;
import static org.assertj.core.api.Assertions.assertThat;

import com.hydra.pica.plataforma_pica.inscripcion.domain.EstadoInscripcion;
import com.hydra.pica.plataforma_pica.inscripcion.domain.RolEnInscripcion;
import com.hydra.pica.plataforma_pica.inscripcion.dto.InscripcionDetalle.EquipoInscripto;
import com.hydra.pica.plataforma_pica.torneo.domain.EstadoTorneo;
import org.junit.jupiter.api.Test;

class InscripcionResumenTest {

    @Test
    void cadaInscripcionTraeSuTorneoConNombreSlugYEstado() {
        InscripcionResumen resumen = InscripcionResumen.de(individual(torneo(), EstadoInscripcion.BORRADOR), 2L);

        assertThat(resumen.id()).isEqualTo(20L);
        assertThat(resumen.torneo()).isEqualTo(new TorneoDeInscripcion(7L, "Copa", "copa", EstadoTorneo.INSCRIPCION_ABIERTA));
        assertThat(resumen.usuarioId()).isEqualTo(2L);
        assertThat(resumen.equipo()).isNull();
        assertThat(resumen.rol()).isEqualTo(RolEnInscripcion.INDIVIDUAL);
    }

    @Test
    void elEquipoDiceQuienEsSuCapitanParaQueLoVeaElJugador() {
        InscripcionResumen resumen = InscripcionResumen.de(deEquipo(torneo(), EstadoInscripcion.CONFIRMADA), 2L);

        assertThat(resumen.usuarioId()).isNull();
        assertThat(resumen.equipo()).isEqualTo(new EquipoInscripto(30L, "Los Halcones", 3L));
        assertThat(resumen.rol()).isEqualTo(RolEnInscripcion.JUGADOR);
    }
}
