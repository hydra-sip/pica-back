package com.hydra.pica.plataforma_pica.billetera.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import com.hydra.pica.plataforma_pica.billetera.domain.Billetera;
import com.hydra.pica.plataforma_pica.billetera.domain.Custodia;
import com.hydra.pica.plataforma_pica.billetera.domain.EstadoCustodia;
import com.hydra.pica.plataforma_pica.billetera.domain.EstadoMovimiento;
import com.hydra.pica.plataforma_pica.billetera.domain.Movimiento;
import com.hydra.pica.plataforma_pica.billetera.domain.TipoMovimiento;
import com.hydra.pica.plataforma_pica.billetera.dto.ComprobantePago;
import com.hydra.pica.plataforma_pica.billetera.repository.MovimientoRepository;
import com.hydra.pica.plataforma_pica.common.error.ApiException;
import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import com.hydra.pica.plataforma_pica.equipo.domain.Equipo;
import com.hydra.pica.plataforma_pica.inscripcion.domain.Inscripcion;
import com.hydra.pica.plataforma_pica.inscripcion.repository.InscripcionRepository;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;
import com.hydra.pica.plataforma_pica.user.domain.Persona;
import com.hydra.pica.plataforma_pica.user.domain.Usuario;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

/** El comprobante del pago de una inscripción (HU-603), armado con sus movimientos: la inscripción 9 del torneo 3. */
@ExtendWith(MockitoExtension.class)
class ComprobanteServiceTest {

    private static final Long JUGADOR = 7L;
    private static final Long INSCRIPCION = 9L;
    private static final Instant PAGADO_EN = Instant.parse("2026-11-20T15:00:00Z");

    @Mock private InscripcionRepository inscripcionRepository;
    @Mock private MovimientoRepository movimientoRepository;

    @InjectMocks private ComprobanteService comprobanteService;

    @Test
    void elComprobanteDeOtroNoExiste() {
        when(inscripcionRepository.torneoIdDeInscripcionPropia(INSCRIPCION, 1L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> comprobanteService.deInscripcion(1L, INSCRIPCION))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.INSCRIPCION_NO_ENCONTRADA);
                });
    }

    @Test
    void sinPagoNoHayComprobante() {
        when(inscripcionRepository.torneoIdDeInscripcionPropia(INSCRIPCION, JUGADOR)).thenReturn(Optional.of(3L));
        when(movimientoRepository.pagosDeLaInscripcion(INSCRIPCION)).thenReturn(List.of());

        assertThatThrownBy(() -> comprobanteService.deInscripcion(JUGADOR, INSCRIPCION))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.COMPROBANTE_NO_ENCONTRADO);
                });
    }

    @Test
    void elComprobanteDeUnEquipoSumaLosGastosYNombraAlEquipo() {
        Movimiento pago = pago(EstadoMovimiento.CONFIRMADO, EstadoCustodia.RETENIDA);
        conInscripcion("Los Pumas", pago, gastos(EstadoMovimiento.CONFIRMADO, "100.00"));

        ComprobantePago comprobante = comprobanteService.deInscripcion(JUGADOR, INSCRIPCION);

        assertThat(comprobante).isEqualTo(new ComprobantePago("I3-40", PAGADO_EN, "Ana Pérez", "ana",
                "Inscripción de Los Pumas al torneo Copa PICA", 3L, "Copa PICA", "Los Pumas",
                new BigDecimal("1000.00"), new BigDecimal("100.00"), new BigDecimal("1100.00"), "ARS",
                EstadoCustodia.RETENIDA));
    }

    @Test
    void unPagoDevueltoFiguraReintegradoYSusGastosDevueltosNoSuman() {
        Movimiento pago = pago(EstadoMovimiento.REVERTIDO, EstadoCustodia.RETENIDA);
        conInscripcion(null, pago, gastos(EstadoMovimiento.REVERTIDO, "100.00"));

        ComprobantePago comprobante = comprobanteService.deInscripcion(JUGADOR, INSCRIPCION);

        assertThat(comprobante.custodia()).isEqualTo(EstadoCustodia.REINTEGRADA);
        assertThat(comprobante.concepto()).isEqualTo("Inscripción al torneo Copa PICA");
        assertThat(comprobante.gastosAdministrativos()).isEqualByComparingTo("0");
        assertThat(comprobante.total()).isEqualByComparingTo("1000.00");
    }

    @Test
    void unPagoSinCustodiaNoInformaSuEstado() {
        conInscripcion(null, pago(EstadoMovimiento.CONFIRMADO, null));

        assertThat(comprobanteService.deInscripcion(JUGADOR, INSCRIPCION).custodia()).isNull();
    }

    // --- ayudas -------------------------------------------------------------------------------------

    private void conInscripcion(String equipo, Movimiento... movimientos) {
        Torneo torneo = new Torneo();
        ReflectionTestUtils.setField(torneo, "id", 3L);
        torneo.setNombre("Copa PICA");
        Inscripcion inscripcion = new Inscripcion();
        inscripcion.setTorneo(torneo);
        if (equipo != null) {
            Equipo deLaInscripcion = new Equipo();
            deLaInscripcion.setNombre(equipo);
            inscripcion.setEquipo(deLaInscripcion);
        }
        when(inscripcionRepository.torneoIdDeInscripcionPropia(INSCRIPCION, JUGADOR)).thenReturn(Optional.of(3L));
        when(movimientoRepository.pagosDeLaInscripcion(INSCRIPCION)).thenReturn(List.of(movimientos));
        when(inscripcionRepository.findById(INSCRIPCION)).thenReturn(Optional.of(inscripcion));
    }

    /** El pago 40 de $1000 de Ana. */
    private static Movimiento pago(EstadoMovimiento estado, EstadoCustodia custodia) {
        Persona persona = new Persona();
        persona.setNombres("Ana");
        persona.setApellidos("Pérez");
        Usuario ana = new Usuario();
        ana.setUsername("ana");
        ana.setPersona(persona);
        Movimiento pago = movimiento(TipoMovimiento.INSCRIPCION, estado, "1000.00");
        ReflectionTestUtils.setField(pago, "id", 40L);
        ReflectionTestUtils.setField(pago, "creadoEn", PAGADO_EN);
        pago.setBilletera(Billetera.nuevaPara(ana));
        if (custodia != null) {
            Custodia deLaInscripcion = new Custodia();
            deLaInscripcion.setEstado(custodia);
            pago.setCustodia(deLaInscripcion);
        }
        return pago;
    }

    private static Movimiento gastos(EstadoMovimiento estado, String monto) {
        return movimiento(TipoMovimiento.COMISION, estado, monto);
    }

    private static Movimiento movimiento(TipoMovimiento tipo, EstadoMovimiento estado, String monto) {
        Movimiento movimiento = new Movimiento();
        movimiento.setTipo(tipo);
        movimiento.setEstado(estado);
        movimiento.setMonto(new BigDecimal(monto));
        return movimiento;
    }
}
