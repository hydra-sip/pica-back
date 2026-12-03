package com.hydra.pica.plataforma_pica.inscripcion.dto;

import static com.hydra.pica.plataforma_pica.inscripcion.dto.Entidades.CIERRE;
import static com.hydra.pica.plataforma_pica.inscripcion.dto.Entidades.deEquipo;
import static com.hydra.pica.plataforma_pica.inscripcion.dto.Entidades.individual;
import static com.hydra.pica.plataforma_pica.inscripcion.dto.Entidades.torneo;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;

import com.hydra.pica.plataforma_pica.inscripcion.domain.EstadoInscripcion;
import com.hydra.pica.plataforma_pica.inscripcion.dto.InscripcionDetalle.EquipoInscripto;
import com.hydra.pica.plataforma_pica.inscripcion.dto.ResumenPago.TorneoPago;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;
import com.hydra.pica.plataforma_pica.user.dto.UsuarioPublico;
import org.junit.jupiter.api.Test;

/** Lo que ve quien va a pagar: el valor de la inscripción, los gastos de la plataforma aparte y el cupo que queda. */
class ResumenPagoTest {

    @Test
    void elResumenDePagoSumaLosGastosAdministrativos() {
        Torneo torneo = torneo();
        torneo.setPctGastosAdministrativos(BigDecimal.TEN);

        ResumenPago resumen = ResumenPago.de(individual(torneo, EstadoInscripcion.PENDIENTE_PAGO), 2);

        // 1000 más el 10 %, con 2 de los 8 lugares ocupados
        assertThat(resumen).isEqualTo(new ResumenPago(20L, new TorneoPago(7L, "Copa"),
                new UsuarioPublico(2L, "usuario2", "Nombre2", "Apellido2"), null, new BigDecimal("1000"),
                new BigDecimal("100.00"), new BigDecimal("1100.00"), "ARS", 8, 6, CIERRE));
    }

    @Test
    void elResumenDeUnaInscripcionDeEquipoMuestraElEquipoYNoUnParticipante() {
        ResumenPago resumen = ResumenPago.de(deEquipo(torneo(), EstadoInscripcion.PENDIENTE_PAGO), 0);

        assertThat(resumen.participante()).isNull();
        assertThat(resumen.equipo()).isEqualTo(new EquipoInscripto(30L, "Los Halcones", 3L));
        assertThat(resumen.cupoDisponible()).isEqualTo(8);
    }

    @Test
    void sinPorcentajeDeGastosNoHayGastosYElTotalEsElMonto() {
        ResumenPago resumen = ResumenPago.de(individual(torneo(), EstadoInscripcion.PENDIENTE_PAGO), 0);

        assertThat(resumen.gastosAdministrativos()).isEqualTo(new BigDecimal("0.00"));
        assertThat(resumen.total()).isEqualTo(new BigDecimal("1000.00"));
    }

    @Test
    void elCupoDisponibleNuncaEsNegativo() {
        ResumenPago resumen = ResumenPago.de(individual(torneo(), EstadoInscripcion.PENDIENTE_PAGO), 10);

        assertThat(resumen.cupoDisponible()).isZero();
    }
}
