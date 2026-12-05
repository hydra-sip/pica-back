package com.hydra.pica.plataforma_pica.billetera.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.Optional;

import com.hydra.pica.plataforma_pica.billetera.domain.Billetera;
import com.hydra.pica.plataforma_pica.billetera.domain.EstadoBilletera;
import com.hydra.pica.plataforma_pica.billetera.domain.EstadoMovimiento;
import com.hydra.pica.plataforma_pica.billetera.domain.Movimiento;
import com.hydra.pica.plataforma_pica.billetera.domain.TipoMovimiento;
import com.hydra.pica.plataforma_pica.billetera.repository.BilleteraRepository;
import com.hydra.pica.plataforma_pica.billetera.repository.MovimientoRepository;
import com.hydra.pica.plataforma_pica.common.error.ApiException;
import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import com.hydra.pica.plataforma_pica.inscripcion.domain.Inscripcion;
import com.hydra.pica.plataforma_pica.inscripcion.repository.InscripcionRepository;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;
import com.hydra.pica.plataforma_pica.torneo.repository.TorneoRepository;
import com.hydra.pica.plataforma_pica.user.domain.Usuario;
import com.hydra.pica.plataforma_pica.user.repository.UsuarioRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * El cobro simulado (el modo de los tests de integración): aprueba sin tocar el saldo, salvo con la billetera
 * bloqueada, y con la misma clave no cobra dos veces.
 */
@ExtendWith(MockitoExtension.class)
class CobroSimuladoTest {

    private static final Long USUARIO_ID = 7L;
    private static final BigDecimal MIL = new BigDecimal("1000.00");

    @Mock private BilleteraRepository billeteraRepository;
    @Mock private MovimientoRepository movimientoRepository;
    @Mock private UsuarioRepository usuarioRepository;
    @Mock private TorneoRepository torneoRepository;
    @Mock private InscripcionRepository inscripcionRepository;

    @InjectMocks private CobroSimulado cobroSimulado;

    @Test
    void cobraLaInscripcionConUnMovimientoConfirmadoYCreaLaBilletera() {
        Usuario jugador = jugador();
        Torneo torneo = new Torneo();
        Inscripcion inscripcion = new Inscripcion();
        when(billeteraRepository.findByUsuarioId(USUARIO_ID)).thenReturn(Optional.empty());
        when(usuarioRepository.getReferenceById(USUARIO_ID)).thenReturn(jugador);
        when(billeteraRepository.save(any(Billetera.class))).thenAnswer(i -> i.getArgument(0));
        when(movimientoRepository.findByReferenciaExterna("sim-inscripcion-1")).thenReturn(Optional.empty());
        when(torneoRepository.getReferenceById(3L)).thenReturn(torneo);
        when(inscripcionRepository.getReferenceById(9L)).thenReturn(inscripcion);
        when(movimientoRepository.save(any(Movimiento.class))).thenAnswer(i -> i.getArgument(0));

        Movimiento movimiento = cobroSimulado.cobrar(pagoDeInscripcion("inscripcion-1", MIL));

        assertThat(movimiento.getEstado()).isEqualTo(EstadoMovimiento.CONFIRMADO);
        assertThat(movimiento.getTipo()).isEqualTo(TipoMovimiento.INSCRIPCION);
        assertThat(movimiento.getMonto()).isEqualByComparingTo("1000.00");
        assertThat(movimiento.getReferenciaExterna()).isEqualTo("sim-inscripcion-1");
        assertThat(movimiento.getTorneo()).isSameAs(torneo);
        assertThat(movimiento.getInscripcion()).isSameAs(inscripcion);
        assertThat(movimiento.getBilletera().getUsuario()).isSameAs(jugador);
        assertThat(movimiento.getBilletera().getSaldoDisponible()).isEqualByComparingTo("0");
        assertThat(movimiento.getSaldoResultante()).isEqualByComparingTo("0");
    }

    @Test
    void unaCompraDeNumerosNoNecesitaInscripcion() {
        billeteraActiva();
        when(movimientoRepository.findByReferenciaExterna("sim-ticket-abc")).thenReturn(Optional.empty());
        when(movimientoRepository.save(any(Movimiento.class))).thenAnswer(i -> i.getArgument(0));

        Movimiento movimiento = cobroSimulado.cobrar(new SolicitudCobro(USUARIO_ID, TipoMovimiento.COMPRA_NUMERO,
                new BigDecimal("300.00"), null, null, "ticket-abc", "Rifa: números 7 y 13"));

        assertThat(movimiento.getEstado()).isEqualTo(EstadoMovimiento.CONFIRMADO);
        assertThat(movimiento.getInscripcion()).isNull();
        assertThat(movimiento.getTorneo()).isNull();
    }

    @Test
    void conLaMismaClaveDevuelveElMismoMovimientoSinCobrarDeNuevo() {
        Movimiento anterior = anterior(billeteraActiva(), MIL);
        when(movimientoRepository.findByReferenciaExterna("sim-inscripcion-1")).thenReturn(Optional.of(anterior));

        Movimiento segundo = cobroSimulado.cobrar(pagoDeInscripcion("inscripcion-1", MIL));

        assertThat(segundo).isSameAs(anterior);
        verify(movimientoRepository, never()).save(any());
    }

    @Test
    void laMismaClaveEnOtroCobroEsUn409() {
        Movimiento anterior = anterior(billeteraActiva(), MIL);
        when(movimientoRepository.findByReferenciaExterna("sim-inscripcion-1")).thenReturn(Optional.of(anterior));

        assertThatThrownBy(() -> cobroSimulado.cobrar(pagoDeInscripcion("inscripcion-1", new BigDecimal("999.00"))))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.CLAVE_IDEMPOTENCIA_USADA);
                })
                .hasMessage("La clave inscripcion-1 ya se usó en otro cobro");
    }

    @Test
    void conLaBilleteraBloqueadaRechazaElCobro() {
        billeteraActiva().setEstado(EstadoBilletera.BLOQUEADA);
        when(movimientoRepository.findByReferenciaExterna("sim-inscripcion-1")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> cobroSimulado.cobrar(pagoDeInscripcion("inscripcion-1", MIL)))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.COBRO_RECHAZADO);
                });
        verify(movimientoRepository, never()).save(any());
    }

    // --- ayudas -------------------------------------------------------------------------------------

    private static Usuario jugador() {
        Usuario jugador = new Usuario();
        ReflectionTestUtils.setField(jugador, "id", USUARIO_ID);
        return jugador;
    }

    private Billetera billeteraActiva() {
        Billetera billetera = Billetera.nuevaPara(jugador());
        ReflectionTestUtils.setField(billetera, "id", 70L);
        when(billeteraRepository.findByUsuarioId(USUARIO_ID)).thenReturn(Optional.of(billetera));
        return billetera;
    }

    private static Movimiento anterior(Billetera billetera, BigDecimal monto) {
        Movimiento movimiento = new Movimiento();
        movimiento.setBilletera(billetera);
        movimiento.setTipo(TipoMovimiento.INSCRIPCION);
        movimiento.setMonto(monto);
        return movimiento;
    }

    private static SolicitudCobro pagoDeInscripcion(String clave, BigDecimal monto) {
        return new SolicitudCobro(USUARIO_ID, TipoMovimiento.INSCRIPCION, monto, 3L, 9L, clave,
                "Inscripción al torneo");
    }
}
