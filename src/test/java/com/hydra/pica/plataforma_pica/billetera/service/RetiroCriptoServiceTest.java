package com.hydra.pica.plataforma_pica.billetera.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import com.hydra.pica.plataforma_pica.billetera.domain.EstadoMovimiento;
import com.hydra.pica.plataforma_pica.billetera.domain.EstadoRetiroCripto;
import com.hydra.pica.plataforma_pica.billetera.domain.Movimiento;
import com.hydra.pica.plataforma_pica.billetera.domain.RetiroCripto;
import com.hydra.pica.plataforma_pica.billetera.repository.BilleteraRepository;
import com.hydra.pica.plataforma_pica.billetera.repository.CargaCriptoRepository;
import com.hydra.pica.plataforma_pica.billetera.repository.RetiroCriptoRepository;
import com.hydra.pica.plataforma_pica.billetera.service.LectorDeCadena.RetiroCobrado;
import com.hydra.pica.plataforma_pica.billetera.service.LectorDeCadena.Transaccion;
import com.hydra.pica.plataforma_pica.common.config.CriptoConfig.CriptoProperties;
import com.hydra.pica.plataforma_pica.common.config.CriptoConfig.RetirosCriptoProperties;
import com.hydra.pica.plataforma_pica.common.error.ApiException;
import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import com.hydra.pica.plataforma_pica.control.domain.AccionAuditoria;
import com.hydra.pica.plataforma_pica.control.domain.EntidadAuditoria;
import com.hydra.pica.plataforma_pica.control.service.AuditoriaService;
import com.hydra.pica.plataforma_pica.user.domain.Usuario;
import com.hydra.pica.plataforma_pica.user.repository.UsuarioRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * El retiro a la wallet (HU-610): sin firmante no se pide, y al confirmarlo solo vale el cobro que el nodo muestra para
 * esa referencia, esa wallet y ese monto. El retiro 6 es de $3000 (3·10^13 wei) del usuario 7.
 */
@ExtendWith(MockitoExtension.class)
class RetiroCriptoServiceTest {

    private static final String CONTRATO = "0x00000000000000000000000000000000000ca5a5";
    private static final String WALLET = "0x262dfbfa37436e5b99a53377e633509d1a9b301a";
    private static final String REFERENCIA = "0x" + "ab".repeat(32);
    private static final String HASH = "0x" + "1f".repeat(32);
    private static final BigInteger WEI = new BigInteger("30000000000000");
    private static final long BLOQUE = 57254703;
    private static final Long USUARIO_ID = 7L;

    @Mock private RetiroCriptoRepository retiroCriptoRepository;
    @Mock private BilleteraRepository billeteraRepository;
    @Mock private LectorDeCadena cadena;
    @Mock private AuditoriaService auditoriaService;

    private RetiroCriptoService retiroCriptoService;
    private RetiroCripto retiro;

    @BeforeEach
    void setUp() {
        CriptoProperties cripto = new CriptoProperties("https://sepolia.base.org", "0xcarga", 84532, 3,
                Duration.ofSeconds(5), new BigInteger("10000000000"), "https://sepolia.basescan.org", 0,
                "https://api.etherscan.io/v2/api", "");
        RetirosCriptoProperties retiros = new RetirosCriptoProperties(CONTRATO, "0xclave", Duration.ofHours(1),
                Duration.ofMinutes(5));
        retiroCriptoService = new RetiroCriptoService(retiroCriptoRepository, mock(CargaCriptoRepository.class),
                billeteraRepository,
                mock(UsuarioRepository.class), mock(RetiroService.class), mock(FirmanteDeRetiros.class), cadena,
                cripto, retiros, new TransactionTemplate(mock(PlatformTransactionManager.class)), auditoriaService,
                Clock.systemUTC());
        retiro = retiroPendiente();
    }

    @Test
    void sinFirmanteConfiguradoResponde503YNoTocaElSaldo() {
        FirmanteDeRetiros firmante = mock(FirmanteDeRetiros.class);
        when(firmante.habilitado()).thenReturn(false);
        RetiroService retiroService = mock(RetiroService.class);
        RetiroCriptoService servicio = new RetiroCriptoService(mock(RetiroCriptoRepository.class),
                mock(CargaCriptoRepository.class), mock(BilleteraRepository.class), mock(UsuarioRepository.class), retiroService, firmante,
                mock(LectorDeCadena.class), mock(CriptoProperties.class), mock(RetirosCriptoProperties.class),
                mock(TransactionTemplate.class), mock(AuditoriaService.class), Clock.systemUTC());

        assertThatThrownBy(() -> servicio.solicitar(1L, new BigDecimal("1000"),
                "0x262dfbfa37436e5b99a53377e633509d1a9b301a"))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                    assertThat(e.getCodigo())
                            .isEqualTo(CodigoError.RETIROS_CRIPTO_NO_DISPONIBLES);
                });
        verify(firmante).habilitado();
        verifyNoInteractions(retiroService);
    }

    @Test
    void laClaveDelFirmanteNoApareceAlImprimirLaConfiguracion() {
        RetirosCriptoProperties props = new RetirosCriptoProperties("0xabc", "0x59c6995e998f97a5",
                Duration.ofHours(1), Duration.ofMinutes(5));

        assertThat(props.toString())
                .doesNotContain("59c6995e")
                .contains("claveFirmante=***");
        assertThat(props.habilitados()).isTrue();
    }

    // --- confirmar ----------------------------------------------------------------------------------

    @Test
    void sinLasConfirmacionesSigueEnEsperaYDespuesSeConfirma() {
        laCadenaVe(cobroDe(CONTRATO, REFERENCIA, WALLET, WEI), BLOQUE + 1);
        assertThatThrownBy(() -> retiroCriptoService.confirmar(USUARIO_ID, REFERENCIA, HASH))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.TRANSACCION_PENDIENTE);
                });
        when(cadena.bloqueActual()).thenReturn(BLOQUE + 2);
        when(retiroCriptoRepository.findConBloqueoPorId(6L)).thenReturn(Optional.of(retiro));

        RetiroCripto confirmado = retiroCriptoService.confirmar(USUARIO_ID, REFERENCIA, HASH);

        assertThat(confirmado.getEstado()).isEqualTo(EstadoRetiroCripto.COBRADO);
        assertThat(confirmado.getHash()).isEqualTo(HASH);
        assertThat(confirmado.getMovimiento().getEstado()).isEqualTo(EstadoMovimiento.CONFIRMADO);
        assertThat(confirmado.getMovimiento().getReferenciaExterna()).isEqualTo(HASH);
        verify(auditoriaService).registrar(eq(USUARIO_ID), eq(AccionAuditoria.MODIFICACION),
                eq(EntidadAuditoria.RETIRO), eq("60"), anyMap());
    }

    @ParameterizedTest
    @MethodSource("transaccionesQueNoCobranEsteRetiro")
    void unaTransaccionQueNoCobraEsteRetiroNoLoConfirma(Transaccion transaccion, CodigoError codigo,
                                                         boolean miraElBloque) {
        laCadenaVe(transaccion, miraElBloque ? BLOQUE + 10 : null);

        assertThatThrownBy(() -> retiroCriptoService.confirmar(USUARIO_ID, REFERENCIA, HASH))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(e.getCodigo()).isEqualTo(codigo);
                });
        assertThat(retiro.getEstado()).isEqualTo(EstadoRetiroCripto.PENDIENTE);
        verify(auditoriaService).registrarEnTransaccionNueva(eq(USUARIO_ID), eq(AccionAuditoria.MODIFICACION),
                eq(EntidadAuditoria.RETIRO_CRIPTO), eq("6"), anyMap());
    }

    static Stream<Arguments> transaccionesQueNoCobranEsteRetiro() {
        String otraWallet = "0x70997970c51812dc3a010c7d01b50e0d17dc79c8";
        return Stream.of(
                Arguments.of(cobroDe("0x36e633edd1e79ef2b9a3c6a099d873d52e44edf0", REFERENCIA, WALLET, WEI),
                        CodigoError.TRANSACCION_SIN_RETIRO, true),
                Arguments.of(cobroDe(CONTRATO, "0x" + "cd".repeat(32), WALLET, WEI),
                        CodigoError.TRANSACCION_SIN_RETIRO, true),
                Arguments.of(cobroDe(CONTRATO, REFERENCIA, otraWallet, WEI), CodigoError.TRANSACCION_SIN_RETIRO, true),
                Arguments.of(cobroDe(CONTRATO, REFERENCIA, WALLET, BigInteger.ONE),
                        CodigoError.TRANSACCION_SIN_RETIRO, true),
                Arguments.of(new Transaccion.Minada(false, BLOQUE, List.of()), CodigoError.TRANSACCION_FALLIDA, false),
                Arguments.of(new Transaccion.Inexistente(), CodigoError.TRANSACCION_INEXISTENTE, false));
    }

    @Test
    void confirmarDosVecesConElMismoHashNoVuelveAConsultarLaRedYConOtroHashSeRechaza() {
        retiro.setEstado(EstadoRetiroCripto.COBRADO);
        retiro.setHash(HASH);
        when(retiroCriptoRepository.findByReferenciaAndUsuarioId(REFERENCIA, USUARIO_ID)).thenReturn(Optional.of(retiro));

        RetiroCripto reintento = retiroCriptoService.confirmar(USUARIO_ID, REFERENCIA, "0x" + "1F".repeat(32));

        assertThat(reintento).isSameAs(retiro);
        assertThatThrownBy(() -> retiroCriptoService.confirmar(USUARIO_ID, REFERENCIA, "0x" + "2e".repeat(32)))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.RETIRO_YA_COBRADO);
                });
        verifyNoInteractions(cadena);
    }

    @Test
    void unRetiroDevueltoYaNoSePuedeConfirmar() {
        retiro.setEstado(EstadoRetiroCripto.DEVUELTO);
        when(retiroCriptoRepository.findByReferenciaAndUsuarioId(REFERENCIA, USUARIO_ID)).thenReturn(Optional.of(retiro));

        assertThatThrownBy(() -> retiroCriptoService.confirmar(USUARIO_ID, REFERENCIA, HASH))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.RETIRO_VENCIDO);
                });
        verifyNoInteractions(cadena);
    }

    // --- vencidos -----------------------------------------------------------------------------------

    @Test
    void unPermisoVencidoQueElContratoPagoQuedaCobradoSinDevolverNada() {
        when(retiroCriptoRepository.findById(6L)).thenReturn(Optional.of(retiro));
        when(cadena.retiroCobrado(CONTRATO, REFERENCIA)).thenReturn(true);
        when(retiroCriptoRepository.findConBloqueoPorId(6L)).thenReturn(Optional.of(retiro));

        assertThat(retiroCriptoService.devolverSiVencio(6L)).isEqualTo(EstadoRetiroCripto.COBRADO);

        assertThat(retiro.getHash()).isNull();
        assertThat(retiro.getMovimiento().getEstado()).isEqualTo(EstadoMovimiento.CONFIRMADO);
        assertThat(retiro.getMovimiento().getReferenciaExterna()).isEqualTo("retiro-cripto-" + REFERENCIA);
        verifyNoInteractions(billeteraRepository);
    }

    @Test
    void unRetiroYaResueltoNoSeVuelveARevisar() {
        retiro.setEstado(EstadoRetiroCripto.DEVUELTO);
        when(retiroCriptoRepository.findById(6L)).thenReturn(Optional.of(retiro));

        assertThat(retiroCriptoService.devolverSiVencio(6L)).isEqualTo(EstadoRetiroCripto.DEVUELTO);

        verifyNoInteractions(cadena, billeteraRepository);
    }

    // --- ayudas -------------------------------------------------------------------------------------

    /** El retiro 6, pendiente, con su movimiento 60 RETIRO PENDIENTE. */
    private static RetiroCripto retiroPendiente() {
        Usuario usuario = new Usuario();
        ReflectionTestUtils.setField(usuario, "id", USUARIO_ID);
        Movimiento movimiento = new Movimiento();
        ReflectionTestUtils.setField(movimiento, "id", 60L);
        movimiento.setReferenciaExterna("retiro-cripto-" + REFERENCIA);
        RetiroCripto retiro = new RetiroCripto();
        ReflectionTestUtils.setField(retiro, "id", 6L);
        retiro.setUsuario(usuario);
        retiro.setReferencia(REFERENCIA);
        retiro.setDestino(WALLET);
        retiro.setMontoPesos(new BigDecimal("3000.00"));
        retiro.setMontoWei(WEI);
        retiro.setVenceEn(Instant.parse("2026-12-01T12:00:00Z"));
        retiro.setMovimiento(movimiento);
        return retiro;
    }

    /** El nodo ve esa transacción con el hash; con {@code bloqueActual} null no hace falta preguntar por el bloque. */
    private void laCadenaVe(Transaccion transaccion, Long bloqueActual) {
        when(retiroCriptoRepository.findByReferenciaAndUsuarioId(REFERENCIA, USUARIO_ID)).thenReturn(Optional.of(retiro));
        when(retiroCriptoRepository.existsByHash(HASH)).thenReturn(false);
        when(cadena.transaccion(HASH)).thenReturn(transaccion);
        if (bloqueActual != null) {
            when(cadena.bloqueActual()).thenReturn(bloqueActual);
        }
    }

    private static Transaccion cobroDe(String contrato, String referencia, String destino, BigInteger wei) {
        return new Transaccion.Minada(true, BLOQUE, List.of(),
                List.of(new RetiroCobrado(contrato, referencia, destino, wei)));
    }
}
