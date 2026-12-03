package com.hydra.pica.plataforma_pica.inscripcion.dto;

import static com.hydra.pica.plataforma_pica.inscripcion.dto.Entidades.deEquipo;
import static com.hydra.pica.plataforma_pica.inscripcion.dto.Entidades.individual;
import static com.hydra.pica.plataforma_pica.inscripcion.dto.Entidades.torneo;
import static org.assertj.core.api.Assertions.assertThat;

import com.hydra.pica.plataforma_pica.inscripcion.domain.EstadoInscripcion;
import com.hydra.pica.plataforma_pica.inscripcion.dto.InscripcionDetalle.EquipoInscripto;
import com.hydra.pica.plataforma_pica.reputacion.dto.Reputacion;
import com.hydra.pica.plataforma_pica.user.dto.UsuarioPublico;
import org.junit.jupiter.api.Test;

/** Una fila de la lista de inscriptos que ve el organizador de su torneo. */
class InscripcionDelTorneoTest {

    private static final Reputacion REPUTACION = new Reputacion(4.5, 2);

    @Test
    void laIndividualLlevaAlUsuarioYNoAlEquipo() {
        InscripcionDelTorneo fila = InscripcionDelTorneo.de(individual(torneo(), EstadoInscripcion.CONFIRMADA), 0, 90,
                REPUTACION, false);

        assertThat(fila).isEqualTo(new InscripcionDelTorneo(20L, EstadoInscripcion.CONFIRMADA, null,
                new UsuarioPublico(2L, "usuario2", "Nombre2", "Apellido2"), null, null, null, 90, REPUTACION, false));
    }

    @Test
    void laDeEquipoLlevaElEquipoSuCapitanYCuantosHayEnLaNomina() {
        InscripcionDelTorneo fila = InscripcionDelTorneo.de(deEquipo(torneo(), EstadoInscripcion.PENDIENTE_PAGO), 4, 80,
                REPUTACION, true);

        assertThat(fila).isEqualTo(new InscripcionDelTorneo(20L, EstadoInscripcion.PENDIENTE_PAGO, null, null,
                new EquipoInscripto(30L, "Los Halcones", 3L), new UsuarioPublico(3L, "usuario3", "Nombre3", "Apellido3"), 4,
                80, REPUTACION, true));
    }
}
