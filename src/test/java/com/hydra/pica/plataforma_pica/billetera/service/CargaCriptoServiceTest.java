package com.hydra.pica.plataforma_pica.billetera.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import com.hydra.pica.plataforma_pica.billetera.domain.CargaCripto;
import com.hydra.pica.plataforma_pica.billetera.domain.EstadoCargaCripto;
import com.hydra.pica.plataforma_pica.billetera.domain.Movimiento;
import com.hydra.pica.plataforma_pica.billetera.repository.CargaCriptoRepository;
import com.hydra.pica.plataforma_pica.billetera.service.LectorDeCadena.CargaRegistrada;
import com.hydra.pica.plataforma_pica.billetera.service.LectorDeCadena.Transaccion;
import com.hydra.pica.plataforma_pica.common.config.CriptoConfig.CriptoProperties;
import com.hydra.pica.plataforma_pica.common.error.ApiException;
import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import com.hydra.pica.plataforma_pica.control.domain.AccionAuditoria;
import com.hydra.pica.plataforma_pica.control.domain.EntidadAuditoria;
import com.hydra.pica.plataforma_pica.control.service.AuditoriaService;
import com.hydra.pica.plataforma_pica.user.domain.Usuario;
import com.hydra.pica.plataforma_pica.user.repository.UsuarioRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * La carga con cripto (HU-609): qué hace con lo que ve el nodo. La cotización es la de por defecto, 10^10 wei por peso:
 * la carga de $10.000 se paga con 10^14 wei. Las carreras entre confirmaciones están en CargaCriptoIntegracionTest.
 */
@ExtendWith(MockitoExtension.class)
class CargaCriptoServiceTest {

    private static final String CONTRATO = "0x36e633eDD1E79Ef2b9A3c6A099D873D52e44EDF0";
    private static final String PAGADOR = "0x262dfbfa37436e5b99a53377e633509d1a9b301a";
    private static final String REFERENCIA = "0x" + "ab".repeat(32);
    private static final String HASH = "0x" + "1f".repeat(32);
    private static final String OTRO_HASH = "0x" + "2e".repeat(32);
    private static final BigInteger WEI = new BigInteger("100000000000000");
    private static final long BLOQUE = 57254703;
    private static final Long USUARIO_ID = 7L;

    @Mock private CargaCriptoRepository cargaCriptoRepository;
    @Mock private UsuarioRepository usuarioRepository;
    @Mock private LectorDeCadena cadena;
    @Mock private CargaService cargaService;
    @Mock private AuditoriaService auditoriaService;
    @Mock private EntityManager entityManager;

    private CargaCriptoService servicio;
    private CargaCripto carga;

    @BeforeEach
    void setUp() {
        CriptoProperties cripto = new CriptoProperties("https://sepolia.base.org", CONTRATO, 84532, 3,
                Duration.ofSeconds(5), new BigInteger("10000000000"), "https://sepolia.basescan.org", 0,
                "https://api.etherscan.io/v2/api", "");
        servicio = new CargaCriptoService(cargaCriptoRepository, usuarioRepository, cripto, cadena, cargaService,
                new TransactionTemplate(mock(PlatformTransactionManager.class)), auditoriaService, entityManager);
        carga = cargaPendiente();
    }

    // --- iniciar ------------------------------------------------------------------------------------

    @ParameterizedTest
    @CsvSource({"10000, 100000000000000", "0.01, 100000000", "1234.56, 12345600000000"})
    void conCentavosLosWeiSonExactos(String pesos, String wei) {
        conUsuarioYGuardado();

        CargaCripto iniciada = servicio.iniciar(USUARIO_ID, new BigDecimal(pesos));

        assertThat(iniciada.getMontoWei()).isEqualTo(new BigInteger(wei));
        assertThat(iniciada.getMontoPesos()).isEqualByComparingTo(pesos);
        assertThat(iniciada.getEstado()).isEqualTo(EstadoCargaCripto.PENDIENTE);
    }

    @Test
    void cadaCargaTieneSuPropiaReferencia() {
        conUsuarioYGuardado();

        String primera = servicio.iniciar(USUARIO_ID, new BigDecimal("500")).getReferencia();
        String segunda = servicio.iniciar(USUARIO_ID, new BigDecimal("500")).getReferencia();

        assertThat(primera).matches("^0x[0-9a-f]{64}$").isNotEqualTo(segunda);
        assertThat(segunda).matches("^0x[0-9a-f]{64}$");
    }

    // --- lo que ve el nodo --------------------------------------------------------------------------

    @Test
    void conUnPagoConfirmadoAcreditaConElHashYElPagador() {
        Movimiento movimiento = conAcreditacion();
        laCadenaVe(HASH, pagoDe(CONTRATO.toLowerCase(Locale.ROOT), REFERENCIA, WEI), BLOQUE + 10);

        assertThat(servicio.confirmar(USUARIO_ID, REFERENCIA, HASH)).isSameAs(movimiento);

        assertThat(carga.getEstado()).isEqualTo(EstadoCargaCripto.ACREDITADA);
        assertThat(carga.getHash()).isEqualTo(HASH);
        assertThat(carga.getPagador()).isEqualTo(PAGADOR);
        assertThat(carga.getMovimiento()).isSameAs(movimiento);
    }

    @Test
    void unEventoIgualEmitidoPorOtroContratoNoPagaLaCarga() {
        laCadenaVe(HASH, pagoDe("0x000000000000000000000000000000000000dead", REFERENCIA, WEI), BLOQUE + 10);

        assertRechazo(HASH, CodigoError.TRANSACCION_SIN_CARGA);

        assertThat(rechazoAuditado()).containsEntry("referencia", REFERENCIA).containsEntry("hash", HASH)
                .containsEntry("estado", "RECHAZADA");
    }

    @Test
    void elPagoDeOtraReferenciaNoPagaEstaCarga() {
        laCadenaVe(HASH, pagoDe(CONTRATO, "0x" + "cd".repeat(32), WEI), BLOQUE + 10);

        assertRechazo(HASH, CodigoError.TRANSACCION_SIN_CARGA);
    }

    @ParameterizedTest
    @ValueSource(strings = {"100000000000001", "99999999999999"})
    void unPagoDeMasODeMenosNoAcredita(String wei) {
        laCadenaVe(HASH, pagoDe(CONTRATO, REFERENCIA, new BigInteger(wei)), BLOQUE + 10);

        assertRechazo(HASH, CodigoError.MONTO_NO_COINCIDE);

        assertThat(rechazoAuditado().get("motivo")).isEqualTo(
                "La transacción pagó " + wei + " wei y la carga es de 100000000000000");
    }

    @Test
    void unaTransaccionQueRevirtioSeRechazaSinEsperarLasConfirmaciones() {
        laCadenaVe(HASH, new Transaccion.Minada(false, BLOQUE, List.of()), null);

        assertRechazo(HASH, CodigoError.TRANSACCION_FALLIDA);

        verify(cadena, never()).bloqueActual();
    }

    @Test
    void unHashQueElNodoNoConoceNoExisteYQuedaEnAuditoria() {
        laCadenaVe(HASH, new Transaccion.Inexistente(), null);

        assertRechazo(HASH, CodigoError.TRANSACCION_INEXISTENTE);

        assertThat(rechazoAuditado()).containsEntry("motivo", "La red no tiene una transacción con ese hash");
    }

    @Test
    void unaTransaccionQueTodaviaNoEntroEnUnBloqueEstaPendiente() {
        laCadenaVe(HASH, new Transaccion.Pendiente(), null);

        assertPendiente(HASH);

        verifyNoInteractions(auditoriaService);
    }

    @Test
    void conMenosConfirmacionesQueLasMinimasEstaPendienteYConLasSuficientesAcredita() {
        // 3 confirmaciones contando el bloque de la transacción: con 2 todavía no
        laCadenaVe(HASH, pagoDe(CONTRATO, REFERENCIA, WEI), BLOQUE + 1);
        assertPendiente(HASH);
        Movimiento movimiento = conAcreditacion();
        when(cadena.bloqueActual()).thenReturn(BLOQUE + 2);

        assertThat(servicio.confirmar(USUARIO_ID, REFERENCIA, HASH)).isSameAs(movimiento);
    }

    @Test
    void siLaRedNoEstaDisponibleNoCambiaNada() {
        when(cargaCriptoRepository.findByReferenciaAndUsuarioId(REFERENCIA, USUARIO_ID)).thenReturn(Optional.of(carga));
        when(cadena.transaccion(anyString())).thenThrow(new ApiException(HttpStatus.SERVICE_UNAVAILABLE,
                CodigoError.RED_NO_DISPONIBLE, "No se pudo consultar la red"));

        assertThatThrownBy(() -> servicio.confirmar(USUARIO_ID, REFERENCIA, HASH))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.RED_NO_DISPONIBLE);
                });
        assertThat(carga.getEstado()).isEqualTo(EstadoCargaCripto.PENDIENTE);
        verifyNoInteractions(auditoriaService, cargaService);
    }

    @Test
    void despuesDeUnRechazoLaCargaSeConfirmaConLaTransaccionCorrecta() {
        laCadenaVe(OTRO_HASH, new Transaccion.Minada(false, BLOQUE, List.of()), null);
        assertRechazo(OTRO_HASH, CodigoError.TRANSACCION_FALLIDA);
        Movimiento movimiento = conAcreditacion();
        laCadenaVe(HASH, pagoDe(CONTRATO, REFERENCIA, WEI), BLOQUE + 10);

        assertThat(servicio.confirmar(USUARIO_ID, REFERENCIA, HASH)).isSameAs(movimiento);

        assertThat(carga.getHash()).isEqualTo(HASH);
    }

    @Test
    void siLaConstraintDeHashFrenaOtraCargaLaTransaccionYaSeUso() {
        when(cargaCriptoRepository.findConBloqueoPorId(5L)).thenReturn(Optional.of(carga));
        when(cargaService.acreditar(any(), any(), any(), any()))
                .thenThrow(new DataIntegrityViolationException("uq_carga_cripto_hash"));
        laCadenaVe(HASH, pagoDe(CONTRATO, REFERENCIA, WEI), BLOQUE + 10);

        assertRechazo(HASH, CodigoError.TRANSACCION_YA_USADA);
    }

    // --- reintentos de una carga ya acreditada ------------------------------------------------------

    @Test
    void reconfirmarConElMismoHashDevuelveElMismoMovimientoSinConsultarLaRed() {
        Movimiento movimiento = new Movimiento();
        acreditada(HASH, movimiento);

        // un reintento del front, aunque mande el hash en mayúsculas
        Movimiento reintento = servicio.confirmar(USUARIO_ID, REFERENCIA, HASH);
        Movimiento enMayusculas = servicio.confirmar(USUARIO_ID, REFERENCIA, "0x" + HASH.substring(2).toUpperCase());

        assertThat(reintento).isSameAs(movimiento);
        assertThat(enMayusculas).isSameAs(movimiento);
        verifyNoInteractions(cadena, cargaService);
    }

    @Test
    void unaCargaAcreditadaNoSeVuelveAAcreditarConOtraTransaccion() {
        acreditada(HASH, new Movimiento());

        assertThatThrownBy(() -> servicio.confirmar(USUARIO_ID, REFERENCIA, OTRO_HASH))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.CARGA_YA_ACREDITADA);
                });
        verifyNoInteractions(cadena, cargaService);
    }

    // --- ayudas -------------------------------------------------------------------------------------

    /** La carga 5 de $10.000, pendiente, del usuario 7. */
    private static CargaCripto cargaPendiente() {
        Usuario usuario = new Usuario();
        ReflectionTestUtils.setField(usuario, "id", USUARIO_ID);
        CargaCripto carga = new CargaCripto();
        ReflectionTestUtils.setField(carga, "id", 5L);
        carga.setUsuario(usuario);
        carga.setReferencia(REFERENCIA);
        carga.setMontoPesos(new BigDecimal("10000.00"));
        carga.setMontoWei(WEI);
        return carga;
    }

    private void conUsuarioYGuardado() {
        when(usuarioRepository.getReferenceById(USUARIO_ID)).thenReturn(carga.getUsuario());
        when(cargaCriptoRepository.save(any(CargaCripto.class))).thenAnswer(i -> i.getArgument(0));
    }

    private void acreditada(String hash, Movimiento movimiento) {
        carga.setEstado(EstadoCargaCripto.ACREDITADA);
        carga.setHash(hash);
        carga.setMovimiento(movimiento);
        when(cargaCriptoRepository.findByReferenciaAndUsuarioId(REFERENCIA, USUARIO_ID)).thenReturn(Optional.of(carga));
        when(cargaCriptoRepository.findById(5L)).thenReturn(Optional.of(carga));
    }

    /** El nodo ve esa transacción; con {@code bloqueActual} null no hace falta preguntar por el bloque. */
    private void laCadenaVe(String hash, Transaccion transaccion, Long bloqueActual) {
        when(cargaCriptoRepository.findByReferenciaAndUsuarioId(REFERENCIA, USUARIO_ID)).thenReturn(Optional.of(carga));
        when(cargaCriptoRepository.existsByHash(hash)).thenReturn(false);
        when(cadena.transaccion(hash)).thenReturn(transaccion);
        if (bloqueActual != null) {
            when(cadena.bloqueActual()).thenReturn(bloqueActual);
        }
    }

    private Movimiento conAcreditacion() {
        Movimiento movimiento = new Movimiento();
        when(cargaCriptoRepository.findConBloqueoPorId(5L)).thenReturn(Optional.of(carga));
        when(cargaService.acreditar(USUARIO_ID, new BigDecimal("10000.00"), HASH, "Carga con cripto"))
                .thenReturn(movimiento);
        return movimiento;
    }

    private static Transaccion pagoDe(String contrato, String referencia, BigInteger wei) {
        return new Transaccion.Minada(true, BLOQUE, List.of(new CargaRegistrada(contrato, referencia, PAGADOR, wei)));
    }

    private void assertRechazo(String hash, CodigoError codigo) {
        assertThatThrownBy(() -> servicio.confirmar(USUARIO_ID, REFERENCIA, hash))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(e.getCodigo()).isEqualTo(codigo);
                });
        assertThat(carga.getEstado()).isEqualTo(EstadoCargaCripto.PENDIENTE);
    }

    private void assertPendiente(String hash) {
        assertThatThrownBy(() -> servicio.confirmar(USUARIO_ID, REFERENCIA, hash))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.TRANSACCION_PENDIENTE);
                });
        verify(cargaService, never()).acreditar(any(), any(), any(), any());
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> rechazoAuditado() {
        ArgumentCaptor<Map<String, Object>> detalle = ArgumentCaptor.forClass(Map.class);
        verify(auditoriaService).registrarEnTransaccionNueva(eq(USUARIO_ID), eq(AccionAuditoria.PAGO),
                eq(EntidadAuditoria.CARGA_CRIPTO), eq("5"), detalle.capture());
        verify(cargaService, never()).acreditar(any(), any(), any(), any());
        return detalle.getValue();
    }
}
