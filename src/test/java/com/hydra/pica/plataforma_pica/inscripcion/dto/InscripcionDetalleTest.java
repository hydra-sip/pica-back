package com.hydra.pica.plataforma_pica.inscripcion.dto;

import static com.hydra.pica.plataforma_pica.inscripcion.dto.Entidades.deEquipo;
import static com.hydra.pica.plataforma_pica.inscripcion.dto.Entidades.individual;
import static com.hydra.pica.plataforma_pica.inscripcion.dto.Entidades.torneo;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import com.hydra.pica.plataforma_pica.inscripcion.domain.EstadoInscripcion;
import com.hydra.pica.plataforma_pica.inscripcion.domain.Inscripcion;
import com.hydra.pica.plataforma_pica.inscripcion.domain.RolEnInscripcion;
import com.hydra.pica.plataforma_pica.inscripcion.dto.InscripcionDetalle.EquipoInscripto;
import com.hydra.pica.plataforma_pica.torneo.domain.EstadoTorneo;
import com.hydra.pica.plataforma_pica.user.dto.UsuarioPublico;
import org.junit.jupiter.api.Test;

class InscripcionDetalleTest {

    @Test
    void elDetalleTraeElTorneoConSuNombreYSuSlug() {
        Inscripcion inscripcion = individual(torneo(), EstadoInscripcion.BORRADOR);

        InscripcionDetalle detalle = InscripcionDetalle.de(inscripcion, null, null, 2L);

        assertThat(detalle.torneoId()).isEqualTo(7L);
        assertThat(detalle.torneo()).isEqualTo(new TorneoDeInscripcion(7L, "Copa", "copa", EstadoTorneo.INSCRIPCION_ABIERTA));
    }

    @Test
    void laIndividualLlevaElUsuarioYNoTieneEquipoNiNomina() {
        Inscripcion inscripcion = individual(torneo(), EstadoInscripcion.PENDIENTE_PAGO);
        Instant aceptado = Instant.parse("2026-11-30T10:00:00Z");
        inscripcion.setReglamentoAceptadoEn(aceptado);

        InscripcionDetalle detalle = InscripcionDetalle.de(inscripcion, null, null, 2L);

        assertThat(detalle.id()).isEqualTo(20L);
        assertThat(detalle.usuarioId()).isEqualTo(2L);
        assertThat(detalle.estado()).isEqualTo(EstadoInscripcion.PENDIENTE_PAGO);
        assertThat(detalle.reglamentoAceptadoEn()).isEqualTo(aceptado);
        assertThat(detalle.equipo()).isNull();
        assertThat(detalle.nomina()).isNull();
        assertThat(detalle.reparto()).isNull();
        assertThat(detalle.rol()).isEqualTo(RolEnInscripcion.INDIVIDUAL);
    }

    @Test
    void laDeEquipoLlevaElEquipoConSuCapitanYNoElUsuario() {
        Inscripcion inscripcion = deEquipo(torneo(), EstadoInscripcion.CONFIRMADA);
        List<UsuarioPublico> nomina = List.of(new UsuarioPublico(3L, "usuario3", "Nombre3", "Apellido3"),
                new UsuarioPublico(2L, "usuario2", "Nombre2", "Apellido2"));
        List<RepartoIntegrante> reparto = List.of(new RepartoIntegrante(3L, new BigDecimal("60.00")),
                new RepartoIntegrante(2L, new BigDecimal("40.00")));

        InscripcionDetalle detalle = InscripcionDetalle.de(inscripcion, nomina, reparto, 2L);

        assertThat(detalle.usuarioId()).isNull();
        assertThat(detalle.equipo()).isEqualTo(new EquipoInscripto(30L, "Los Halcones", 3L));
        assertThat(detalle.nomina()).isEqualTo(nomina);
        assertThat(detalle.reparto()).isEqualTo(reparto);
        assertThat(detalle.rol()).isEqualTo(RolEnInscripcion.JUGADOR);
    }
}
