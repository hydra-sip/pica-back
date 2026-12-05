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
import com.hydra.pica.plataforma_pica.billetera.domain.Custodia;
import com.hydra.pica.plataforma_pica.billetera.domain.EstadoBilletera;
import com.hydra.pica.plataforma_pica.billetera.domain.EstadoMovimiento;
import com.hydra.pica.plataforma_pica.billetera.domain.Movimiento;
import com.hydra.pica.plataforma_pica.billetera.domain.TipoMovimiento;
import com.hydra.pica.plataforma_pica.billetera.repository.BilleteraRepository;
import com.hydra.pica.plataforma_pica.billetera.repository.MovimientoRepository;
import com.hydra.pica.plataforma_pica.common.error.ApiException;
import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import com.hydra.pica.plataforma_pica.inscripcion.repository.InscripcionRepository;
import com.hydra.pica.plataforma_pica.torneo.repository.TorneoRepository;
import com.hydra.pica.plataforma_pica.user.domain.Usuario;
import com.hydra.pica.plataforma_pica.user.repository.UsuarioRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * Las reglas del cobro con saldo (HU-603): el disponible tiene que alcanzar, la billetera no puede estar bloqueada y la
 * misma clave no cobra dos veces. El cobro contra Postgres está en {@link CobroConSaldoIntegracionTest}.
 */
@ExtendWith(MockitoExtension.class)
class CobroConSaldoTest {

    private static final Long USUARIO_ID = 7L;
    private static final BigDecimal MIL = new BigDecimal("1000.00");

    @Mock private BilleteraRepository billeteraRepository;
    @Mock private MovimientoRepository movimientoRepository;
    @Mock private UsuarioRepository usuarioRepository;
    @Mock private TorneoRepository torneoRepository;
    @Mock private InscripcionRepository inscripcionRepository;
    @Mock private CustodiaService custodiaService;

    @InjectMocks private CobroConSaldo cobroConSaldo;

    @Test
    void conElSaldoJustoLoDejaEnCero() {
        Billetera billetera = billeteraCon("1000.00");
        Custodia custodia = new Custodia();
        SolicitudCobro pago = pagoDeInscripcion("inscripcion-1", MIL);
        sinCobroAnterior("pago-inscripcion-1");
        when(custodiaService.paraIngresar(pago)).thenReturn(custodia);
        when(movimientoRepository.save(any(Movimiento.class))).thenAnswer(i -> i.getArgument(0));

        Movimiento movimiento = cobroConSaldo.cobrar(pago);

        assertThat(billetera.getSaldoDisponible()).isEqualByComparingTo("0.00");
        assertThat(billetera.getSaldoRetenido()).isEqualByComparingTo("1000.00");
        assertThat(movimiento.getEstado()).isEqualTo(EstadoMovimiento.CONFIRMADO);
        assertThat(movimiento.getTipo()).isEqualTo(TipoMovimiento.INSCRIPCION);
        assertThat(movimiento.getSaldoResultante()).isEqualByComparingTo("0.00");
        assertThat(movimiento.getReferenciaExterna()).isEqualTo("pago-inscripcion-1");
        assertThat(movimiento.getCustodia()).isSameAs(custodia);
        verify(custodiaService).registrarIngreso(movimiento, USUARIO_ID);
    }

    @Test
    void sinSaldoSuficienteRechazaConElFaltanteYNoTocaLaBilletera() {
        Billetera billetera = billeteraCon("400.00");
        sinCobroAnterior("pago-inscripcion-1");

        assertThatThrownBy(() -> cobroConSaldo.cobrar(pagoDeInscripcion("inscripcion-1", MIL)))
                .isInstanceOfSatisfying(SaldoInsuficienteException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.SALDO_INSUFICIENTE);
                    assertThat(e.getPropiedades()).containsEntry("faltante", new BigDecimal("600.00"));
                });
        assertThat(billetera.getSaldoDisponible()).isEqualByComparingTo("400.00");
        assertThat(billetera.getSaldoRetenido()).isEqualByComparingTo("0");
        verify(movimientoRepository, never()).save(any());
    }

    @Test
    void sinBilleteraLaCreaVaciaYRechaza() {
        when(billeteraRepository.findConBloqueoPorUsuarioId(USUARIO_ID)).thenReturn(Optional.empty());
        sinCobroAnterior("pago-inscripcion-1");

        assertThatThrownBy(() -> cobroConSaldo.cobrar(pagoDeInscripcion("inscripcion-1", MIL)))
                .isInstanceOfSatisfying(SaldoInsuficienteException.class,
                        e -> assertThat(e.getPropiedades()).containsEntry("faltante", new BigDecimal("1000.00")));
        ArgumentCaptor<Billetera> creada = ArgumentCaptor.forClass(Billetera.class);
        verify(billeteraRepository).saveAndFlush(creada.capture());
        assertThat(creada.getValue().getSaldoDisponible()).isEqualByComparingTo("0");
        assertThat(creada.getValue().getEstado()).isEqualTo(EstadoBilletera.ACTIVA);
    }

    @Test
    void exigirSaldoDaElFaltanteDelTotalSinCobrar() {
        billeteraCon("1000.00");

        assertThatThrownBy(() -> cobroConSaldo.exigirSaldo(USUARIO_ID, new BigDecimal("1100.00")))
                .isInstanceOfSatisfying(SaldoInsuficienteException.class,
                        e -> assertThat(e.getPropiedades()).containsEntry("faltante", new BigDecimal("100.00")));
        verify(movimientoRepository, never()).save(any());
    }

    @Test
    void exigirSaldoConSaldoSuficienteNoFallaNiCobra() {
        Billetera billetera = billeteraCon("1100.00");

        cobroConSaldo.exigirSaldo(USUARIO_ID, new BigDecimal("1100.00"));

        assertThat(billetera.getSaldoDisponible()).isEqualByComparingTo("1100.00");
        verify(movimientoRepository, never()).save(any());
    }

    @Test
    void conLaMismaClaveDevuelveElMismoMovimientoSinCobrarDeNuevo() {
        Billetera billetera = billeteraCon("4000.00");
        Movimiento anterior = anterior(billetera, TipoMovimiento.INSCRIPCION, MIL);
        when(movimientoRepository.findByReferenciaExterna("pago-inscripcion-1")).thenReturn(Optional.of(anterior));

        Movimiento segundo = cobroConSaldo.cobrar(pagoDeInscripcion("inscripcion-1", MIL));

        assertThat(segundo).isSameAs(anterior);
        assertThat(billetera.getSaldoDisponible()).isEqualByComparingTo("4000.00");
        verify(movimientoRepository, never()).save(any());
    }

    @Test
    void laMismaClaveEnOtroCobroEsUn409() {
        Billetera billetera = billeteraCon("5000.00");
        Movimiento anterior = anterior(billetera, TipoMovimiento.INSCRIPCION, MIL);
        when(movimientoRepository.findByReferenciaExterna("pago-inscripcion-1")).thenReturn(Optional.of(anterior));

        assertThatThrownBy(() -> cobroConSaldo.cobrar(pagoDeInscripcion("inscripcion-1", new BigDecimal("999.00"))))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.CLAVE_IDEMPOTENCIA_USADA);
                })
                .hasMessage("La clave inscripcion-1 ya se usó en otro cobro");
    }

    @Test
    void laClaveDeUnCobroDeOtraBilleteraEsUn409YNoCobra() {
        Billetera billetera = billeteraCon("5000.00");
        Billetera ajena = Billetera.nuevaPara(new Usuario());
        ReflectionTestUtils.setField(ajena, "id", 71L);
        when(movimientoRepository.findByReferenciaExterna("pago-inscripcion-1"))
                .thenReturn(Optional.of(anterior(ajena, TipoMovimiento.INSCRIPCION, MIL)));

        assertThatThrownBy(() -> cobroConSaldo.cobrar(pagoDeInscripcion("inscripcion-1", MIL)))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getCodigo()).isEqualTo(CodigoError.CLAVE_IDEMPOTENCIA_USADA));
        assertThat(billetera.getSaldoDisponible()).isEqualByComparingTo("5000.00");
        verify(movimientoRepository, never()).save(any());
    }

    @Test
    void conLaBilleteraBloqueadaRechazaElCobroAunqueTengaSaldo() {
        Billetera billetera = billeteraCon("5000.00");
        billetera.setEstado(EstadoBilletera.BLOQUEADA);
        sinCobroAnterior("pago-inscripcion-1");

        assertThatThrownBy(() -> cobroConSaldo.cobrar(pagoDeInscripcion("inscripcion-1", MIL)))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.COBRO_RECHAZADO);
                });
        assertThat(billetera.getSaldoDisponible()).isEqualByComparingTo("5000.00");
        verify(movimientoRepository, never()).save(any());
    }

    // --- ayudas -------------------------------------------------------------------------------------

    /** La billetera 70 del jugador, ya bloqueada para el cobro. */
    private Billetera billeteraCon(String disponible) {
        Usuario jugador = new Usuario();
        ReflectionTestUtils.setField(jugador, "id", USUARIO_ID);
        Billetera billetera = Billetera.nuevaPara(jugador);
        ReflectionTestUtils.setField(billetera, "id", 70L);
        billetera.setSaldoDisponible(new BigDecimal(disponible));
        when(billeteraRepository.findConBloqueoPorUsuarioId(USUARIO_ID)).thenReturn(Optional.of(billetera));
        return billetera;
    }

    private void sinCobroAnterior(String referencia) {
        when(movimientoRepository.findByReferenciaExterna(referencia)).thenReturn(Optional.empty());
    }

    private static Movimiento anterior(Billetera billetera, TipoMovimiento tipo, BigDecimal monto) {
        Movimiento movimiento = new Movimiento();
        movimiento.setBilletera(billetera);
        movimiento.setTipo(tipo);
        movimiento.setMonto(monto);
        return movimiento;
    }

    private static SolicitudCobro pagoDeInscripcion(String clave, BigDecimal monto) {
        return new SolicitudCobro(USUARIO_ID, TipoMovimiento.INSCRIPCION, monto, 3L, 9L, clave,
                "Inscripción al torneo");
    }
}
