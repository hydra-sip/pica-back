package com.hydra.pica.plataforma_pica.billetera.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.util.Map;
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
import com.hydra.pica.plataforma_pica.control.domain.AccionAuditoria;
import com.hydra.pica.plataforma_pica.control.domain.EntidadAuditoria;
import com.hydra.pica.plataforma_pica.control.service.AuditoriaService;
import com.hydra.pica.plataforma_pica.user.domain.Usuario;
import com.hydra.pica.plataforma_pica.user.repository.UsuarioRepository;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

/** La acreditación de una carga de saldo (HU-602, T602-2): las reglas que se deciden en Java. */
@ExtendWith(MockitoExtension.class)
class CargaServiceTest {

    private static final Long USUARIO_ID = 7L;

    @Mock private BilleteraRepository billeteraRepository;
    @Mock private MovimientoRepository movimientoRepository;
    @Mock private UsuarioRepository usuarioRepository;
    @Mock private AuditoriaService auditoriaService;
    @Mock private ApplicationEventPublisher eventos;

    @InjectMocks private CargaService cargaService;

    @Test
    void acreditaElMontoRedondeadoYGuardaUnaCargaConfirmadaAuditada() {
        Billetera billetera = billetera(USUARIO_ID, "1000.00", EstadoBilletera.ACTIVA);
        when(movimientoRepository.findByReferenciaExterna("ref-1")).thenReturn(Optional.empty());
        when(billeteraRepository.findConBloqueoPorUsuarioId(USUARIO_ID)).thenReturn(Optional.of(billetera));
        when(movimientoRepository.saveAndFlush(any(Movimiento.class))).thenAnswer(i -> conId(i.getArgument(0), 50L));

        Movimiento movimiento = cargaService.acreditar(USUARIO_ID, new BigDecimal("2500.005"), "ref-1", null);

        assertThat(movimiento.getTipo()).isEqualTo(TipoMovimiento.CARGA);
        assertThat(movimiento.getEstado()).isEqualTo(EstadoMovimiento.CONFIRMADO);
        assertThat(movimiento.getMonto()).isEqualByComparingTo("2500.01");
        assertThat(movimiento.getSaldoResultante()).isEqualByComparingTo("3500.01");
        assertThat(movimiento.getReferenciaExterna()).isEqualTo("ref-1");
        assertThat(movimiento.getDescripcion()).isEqualTo("Carga de saldo");
        assertThat(billetera.getSaldoDisponible()).isEqualByComparingTo("3500.01");
        ArgumentCaptor<Map<String, Object>> detalle = detalleAuditado();
        verify(auditoriaService).registrar(eq(USUARIO_ID), eq(AccionAuditoria.PAGO), eq(EntidadAuditoria.BILLETERA),
                eq("70"), detalle.capture());
        assertThat(detalle.getValue()).containsEntry("referencia", "ref-1").containsEntry("movimientoId", 50L);
    }

    @Test
    void idempotenciaSecuencialMismaReferenciaNoDuplicaSaldo() {
        Billetera billetera = billetera(USUARIO_ID, "6000.00", EstadoBilletera.ACTIVA);
        Movimiento anterior = movimiento(billetera, TipoMovimiento.CARGA, EstadoMovimiento.CONFIRMADO);
        when(movimientoRepository.findByReferenciaExterna("ref-sec")).thenReturn(Optional.of(anterior));

        Movimiento reintento = cargaService.acreditar(USUARIO_ID, new BigDecimal("5000.00"), "ref-sec", "Reintento");

        assertThat(reintento).isSameAs(anterior);
        assertThat(billetera.getSaldoDisponible()).isEqualByComparingTo("6000.00");
        verify(billeteraRepository, never()).save(any());
    }

    // PICA-544: la misma clave con otro monto no es un reintento
    @Test
    void laMismaReferenciaConOtroMontoEsUnConflictoYNoAcredita() {
        Billetera billetera = billetera(USUARIO_ID, "6000.00", EstadoBilletera.ACTIVA);
        Movimiento anterior = movimiento(billetera, TipoMovimiento.CARGA, EstadoMovimiento.CONFIRMADO);
        when(movimientoRepository.findByReferenciaExterna("ref-sec")).thenReturn(Optional.of(anterior));

        assertThatThrownBy(() -> cargaService.acreditar(USUARIO_ID, new BigDecimal("7000.00"), "ref-sec", null))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getCodigo()).isEqualTo(CodigoError.CLAVE_IDEMPOTENCIA_USADA));
        assertThat(billetera.getSaldoDisponible()).isEqualByComparingTo("6000.00");
        verify(billeteraRepository, never()).save(any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "0.00", "-500.00"})
    void unMontoQueNoEsPositivoEsInvalido(String monto) {
        assertThatThrownBy(() -> cargaService.acreditar(USUARIO_ID, new BigDecimal(monto), "ref-x", null))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.VALIDACION);
                    assertThat(e.getMessage()).isEqualTo("El monto debe ser mayor a cero");
                });
    }

    @Test
    void sinReferenciaNoSeAcredita() {
        assertThatThrownBy(() -> cargaService.acreditar(USUARIO_ID, new BigDecimal("100"), " ", null))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.VALIDACION);
                });
    }

    @Test
    void billeteraBloqueadaRechazaCon403() {
        Billetera billetera = billetera(USUARIO_ID, "1000.00", EstadoBilletera.BLOQUEADA);
        when(movimientoRepository.findByReferenciaExterna("ref-bloq")).thenReturn(Optional.empty());
        when(billeteraRepository.findConBloqueoPorUsuarioId(USUARIO_ID)).thenReturn(Optional.of(billetera));

        assertThatThrownBy(() -> cargaService.acreditar(USUARIO_ID, new BigDecimal("500.00"), "ref-bloq", null))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.BILLETERA_BLOQUEADA);
                });
        assertThat(billetera.getSaldoDisponible()).isEqualByComparingTo("1000.00");
    }

    @Test
    void referenciaDeOtroUsuarioLanzaConflicto() {
        Movimiento deOtro = movimiento(billetera(99L, "1000.00", EstadoBilletera.ACTIVA), TipoMovimiento.CARGA,
                EstadoMovimiento.CONFIRMADO);
        when(movimientoRepository.findByReferenciaExterna("ref-compartida")).thenReturn(Optional.of(deOtro));

        assertThatThrownBy(() -> cargaService.acreditar(USUARIO_ID, new BigDecimal("1000.00"), "ref-compartida", null))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.CLAVE_IDEMPOTENCIA_USADA);
                });
    }

    @Test
    void referenciaDeOtroTipoMovimientoLanzaConflicto() {
        Movimiento premio = movimiento(billetera(USUARIO_ID, "500.00", EstadoBilletera.ACTIVA), TipoMovimiento.PREMIO,
                EstadoMovimiento.CONFIRMADO);
        when(movimientoRepository.findByReferenciaExterna("ref-premio")).thenReturn(Optional.of(premio));

        assertThatThrownBy(() -> cargaService.acreditar(USUARIO_ID, new BigDecimal("500.00"), "ref-premio", null))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.CLAVE_IDEMPOTENCIA_USADA);
                });
    }

    @Test
    void laConstraintDeReferenciaUnicaEsUnConflicto() {
        sinCargaPrevia();
        when(movimientoRepository.saveAndFlush(any(Movimiento.class))).thenThrow(new DataIntegrityViolationException(
                "duplicada", new ConstraintViolationException("duplicada", new SQLException(),
                        "uq_movimiento_referencia_externa")));

        assertThatThrownBy(() -> cargaService.acreditar(USUARIO_ID, new BigDecimal("100.00"), "ref-carrera", null))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.CLAVE_IDEMPOTENCIA_USADA);
                });
    }

    @Test
    void otraViolacionDeIntegridadSePropaga() {
        sinCargaPrevia();
        DataIntegrityViolationException otra = new DataIntegrityViolationException("ck_movimiento_monto");
        when(movimientoRepository.saveAndFlush(any(Movimiento.class))).thenThrow(otra);

        assertThatThrownBy(() -> cargaService.acreditar(USUARIO_ID, new BigDecimal("100.00"), "ref-otra", null))
                .isSameAs(otra);
    }

    @Test
    void cargaRechazadaNoModificaSaldoYQuedaEnAuditoria() {
        Billetera billetera = billetera(USUARIO_ID, "7000.00", EstadoBilletera.ACTIVA);
        when(billeteraRepository.findByUsuarioId(USUARIO_ID)).thenReturn(Optional.of(billetera));

        cargaService.registrarRechazo(USUARIO_ID, new BigDecimal("3000"), "ref-rechazo", "Tarjeta rechazada");

        ArgumentCaptor<Map<String, Object>> detalle = detalleAuditado();
        verify(auditoriaService).registrarEnTransaccionNueva(eq(USUARIO_ID), eq(AccionAuditoria.PAGO),
                eq(EntidadAuditoria.BILLETERA), eq("70"), detalle.capture());
        assertThat(detalle.getValue()).containsEntry("monto", new BigDecimal("3000.00"))
                .containsEntry("referencia", "ref-rechazo")
                .containsEntry("motivo", "Tarjeta rechazada")
                .containsEntry("estado", "RECHAZADA");
        assertThat(billetera.getSaldoDisponible()).isEqualByComparingTo("7000.00");
        verify(billeteraRepository, never()).save(any());
    }

    @Test
    void unRechazoSinBilleteraSeAuditaConElIdDelUsuario() {
        when(billeteraRepository.findByUsuarioId(USUARIO_ID)).thenReturn(Optional.empty());

        cargaService.registrarRechazo(USUARIO_ID, null, null, null);

        verify(auditoriaService).registrarEnTransaccionNueva(eq(USUARIO_ID), eq(AccionAuditoria.PAGO),
                eq(EntidadAuditoria.BILLETERA), eq("7"), eq(Map.of("estado", "RECHAZADA")));
    }

    // --- ayudas -------------------------------------------------------------------------------------

    private void sinCargaPrevia() {
        when(movimientoRepository.findByReferenciaExterna(anyString())).thenReturn(Optional.empty());
        when(billeteraRepository.findConBloqueoPorUsuarioId(anyLong()))
                .thenReturn(Optional.of(billetera(USUARIO_ID, "0.00", EstadoBilletera.ACTIVA)));
    }

    @SuppressWarnings("unchecked")
    private static ArgumentCaptor<Map<String, Object>> detalleAuditado() {
        return ArgumentCaptor.forClass(Map.class);
    }

    /** La billetera 70 de ese usuario. */
    private static Billetera billetera(Long usuarioId, String disponible, EstadoBilletera estado) {
        Usuario usuario = new Usuario();
        ReflectionTestUtils.setField(usuario, "id", usuarioId);
        Billetera billetera = Billetera.nuevaPara(usuario);
        ReflectionTestUtils.setField(billetera, "id", 70L);
        billetera.setSaldoDisponible(new BigDecimal(disponible));
        billetera.setEstado(estado);
        return billetera;
    }

    private static Movimiento movimiento(Billetera billetera, TipoMovimiento tipo, EstadoMovimiento estado) {
        Movimiento movimiento = new Movimiento();
        movimiento.setBilletera(billetera);
        movimiento.setTipo(tipo);
        movimiento.setEstado(estado);
        movimiento.setMonto(new BigDecimal("5000.00"));
        return movimiento;
    }

    private static Movimiento conId(Movimiento movimiento, Long id) {
        ReflectionTestUtils.setField(movimiento, "id", id);
        return movimiento;
    }
}
