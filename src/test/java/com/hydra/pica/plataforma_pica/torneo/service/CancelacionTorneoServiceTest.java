package com.hydra.pica.plataforma_pica.torneo.service;

import static com.hydra.pica.plataforma_pica.torneo.service.DatosDePrueba.error;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.IntStream;
import com.hydra.pica.plataforma_pica.billetera.domain.Movimiento;
import com.hydra.pica.plataforma_pica.billetera.repository.MovimientoRepository;
import com.hydra.pica.plataforma_pica.billetera.service.CustodiaService;
import com.hydra.pica.plataforma_pica.common.almacenamiento.AlmacenArchivos;
import com.hydra.pica.plataforma_pica.common.error.ApiException;
import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import com.hydra.pica.plataforma_pica.common.error.ErrorCampo;
import com.hydra.pica.plataforma_pica.control.domain.AccionAuditoria;
import com.hydra.pica.plataforma_pica.control.domain.EntidadAuditoria;
import com.hydra.pica.plataforma_pica.control.service.AuditoriaService;
import com.hydra.pica.plataforma_pica.control.service.ParametrosPlataforma;
import com.hydra.pica.plataforma_pica.torneo.domain.Cancelacion;
import com.hydra.pica.plataforma_pica.torneo.domain.EstadoCancelacion;
import com.hydra.pica.plataforma_pica.torneo.domain.EstadoTorneo;
import com.hydra.pica.plataforma_pica.torneo.domain.Gasto;
import com.hydra.pica.plataforma_pica.torneo.domain.GastoCancelacion;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;
import com.hydra.pica.plataforma_pica.torneo.dto.CancelacionDelTorneo;
import com.hydra.pica.plataforma_pica.torneo.dto.CancelacionRealizada;
import com.hydra.pica.plataforma_pica.torneo.dto.GastoDeLaCancelacion;
import com.hydra.pica.plataforma_pica.torneo.dto.GastoDeclarado;
import com.hydra.pica.plataforma_pica.torneo.dto.SolicitudCancelacion;
import com.hydra.pica.plataforma_pica.torneo.event.CancelacionResuelta;
import com.hydra.pica.plataforma_pica.torneo.event.TorneoEstadoCambiado;
import com.hydra.pica.plataforma_pica.torneo.repository.CancelacionRepository;
import com.hydra.pica.plataforma_pica.torneo.repository.GastoCancelacionRepository;
import com.hydra.pica.plataforma_pica.torneo.repository.GastoRepository;
import com.hydra.pica.plataforma_pica.torneo.repository.TorneoRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;

/**
 * El organizador cancela su torneo (HU-605) y la tarea programada lo cancela si no llegó al mínimo (PICA-447). La
 * plata que vuelve a cada billetera la cubre CancelacionTorneoIntegracionTest.
 */
@ExtendWith(MockitoExtension.class)
class CancelacionTorneoServiceTest {

    private static final Long ORGANIZADOR_ID = 1L;
    private static final Long TORNEO_ID = 17L;
    private static final Long CANCELACION_ID = 40L;
    private static final byte[] PDF = "%PDF-1.7\nfactura".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n', 1, 2};

    @Mock private TorneosPropios torneosPropios;
    @Mock private TorneoRepository torneoRepository;
    @Mock private CancelacionRepository cancelacionRepository;
    @Mock private CustodiaService custodiaService;
    @Mock private CierreDeCancelacion cierreDeCancelacion;
    @Mock private GastoCancelacionRepository gastoCancelacionRepository;
    @Mock private AlmacenArchivos almacen;
    @Mock private ParametrosPlataforma parametrosPlataforma;
    @Mock private ApplicationEventPublisher eventos;
    @Mock private MovimientoRepository movimientoRepository;
    @Mock private AuditoriaService auditoriaService;
    @Mock private GastoRepository gastoRepository;

    @InjectMocks private CancelacionTorneoService cancelacionService;

    private final Torneo torneo = DatosDePrueba.torneo(TORNEO_ID, DatosDePrueba.usuario(ORGANIZADOR_ID, "org_can"),
            EstadoTorneo.INSCRIPCION_ABIERTA);

    // --- la solicitud ------------------------------------------------------------------------------

    @Test
    void sinMotivoNoSeCancela() {
        assertThat(erroresAlCancelar("  ", List.of()))
                .containsExactly(new ErrorCampo("motivo", ErrorCampo.Codigo.REQUERIDO,
                        "Indicá el motivo de la cancelación"));
    }

    @Test
    void unGastoSinComprobanteNoSeAcepta() {
        assertThat(erroresAlCancelar("Lluvia", List.of(gasto("300.00", "Cancha", PDF), gasto("100.00", "Árbitro", null))))
                .containsExactly(new ErrorCampo("gastos[1].comprobante", ErrorCampo.Codigo.REQUERIDO,
                        "Debe adjuntar un comprobante válido por cada gasto declarado"));
    }

    @Test
    void unComprobanteQueNoEsPdfNiImagenNoSeAcepta() {
        assertThat(erroresAlCancelar("Lluvia", List.of(gasto("300.00", "Cancha", "hola".getBytes(StandardCharsets.UTF_8)))))
                .containsExactly(new ErrorCampo("gastos[0].comprobante", ErrorCampo.Codigo.FORMATO_INVALIDO,
                        "Tiene que ser un PDF, JPG o PNG"));
    }

    @Test
    void unComprobanteDeMasDe5MbNoSeAcepta() {
        byte[] grande = new byte[5 * 1024 * 1024 + 1];
        System.arraycopy(PDF, 0, grande, 0, PDF.length);

        assertThat(erroresAlCancelar("Lluvia", List.of(gasto("300.00", "Cancha", grande))))
                .containsExactly(new ErrorCampo("gastos[0].comprobante", ErrorCampo.Codigo.LONGITUD, "Hasta 5 MB"));
    }

    @Test
    void masDeDiezGastosNoSeAceptan() {
        List<GastoDeclarado> once = IntStream.range(0, 11).mapToObj(i -> gasto("10.00", "Gasto " + i, PDF)).toList();

        assertThat(erroresAlCancelar("Lluvia", once))
                .containsExactly(new ErrorCampo("gastos", ErrorCampo.Codigo.LONGITUD, "Hasta 10 gastos"));
    }

    @ParameterizedTest
    @CsvSource({
            "0, Cancha, gastos[0].monto, VALOR_INVALIDO, 'Tiene que ser mayor a 0, con hasta dos decimales'",
            "10.555, Cancha, gastos[0].monto, VALOR_INVALIDO, 'Tiene que ser mayor a 0, con hasta dos decimales'",
            "10.00, ' ', gastos[0].concepto, REQUERIDO, Indicá el concepto del gasto"
    })
    void elMontoTieneQueSerPositivoConDosDecimalesYElConceptoObligatorio(String monto, String concepto, String campo,
            ErrorCampo.Codigo codigo, String mensaje) {
        assertThat(erroresAlCancelar("Lluvia", List.of(gasto(monto, concepto, PDF))))
                .containsExactly(new ErrorCampo(campo, codigo, mensaje));
    }

    // --- el estado ----------------------------------------------------------------------------------

    @ParameterizedTest
    @EnumSource(value = EstadoTorneo.class, names = {"BORRADOR", "FINALIZADO", "CANCELACION_EN_REVISION", "CANCELADO"})
    void soloSeCancelaConLaInscripcionAbiertaOCerradaOEnCurso(EstadoTorneo estado) {
        torneo.setEstado(estado);
        when(torneosPropios.buscarBloqueado(ORGANIZADOR_ID, TORNEO_ID)).thenReturn(torneo);

        assertThatThrownBy(() -> cancelar("Lluvia", List.of()))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.TORNEO_NO_CANCELABLE);
                    assertThat(e.getPropiedades()).containsEntry("estado", estado);
                });
    }

    @ParameterizedTest
    @EnumSource(value = EstadoTorneo.class, names = {"INSCRIPCION_CERRADA", "EN_CURSO"})
    void seCancelaConLaInscripcionCerradaOConElTorneoEnCurso(EstadoTorneo estado) {
        torneo.setEstado(estado);
        sinGastos(new BigDecimal("3000.00"));
        when(cierreDeCancelacion.cerrar(torneo)).thenReturn(new BigDecimal("3300.00"));

        CancelacionRealizada cancelacion = cancelar("Lluvia", List.of());

        assertThat(cancelacion.estado()).isEqualTo("AUTOMATICA");
    }

    // --- sin gastos: se aprueba sola ------------------------------------------------------------------

    @Test
    void sinGastosSeApruebaSolaSeAuditaYSeAvisa() {
        sinGastos(new BigDecimal("3000.00"));
        when(cierreDeCancelacion.cerrar(torneo)).thenReturn(new BigDecimal("3300.00"));

        CancelacionRealizada cancelacion = cancelar(" Se inundó la cancha ", List.of());

        assertThat(cancelacion).isEqualTo(new CancelacionRealizada(CANCELACION_ID, TORNEO_ID, "AUTOMATICA",
                BigDecimal.ZERO, new BigDecimal("3000.00"), new BigDecimal("3300.00")));
        assertThat(torneo.getMotivoCancelacion()).isEqualTo("Se inundó la cancha");
        assertThat(guardada().getEstado()).isEqualTo(EstadoCancelacion.AUTOMATICA);
        assertThat(auditoria(ORGANIZADOR_ID)).containsEntry("cancelacionId", CANCELACION_ID)
                .containsEntry("estado", EstadoCancelacion.AUTOMATICA)
                .containsEntry("motivo", "Se inundó la cancha")
                .containsEntry("totalGastos", BigDecimal.ZERO);
        verify(eventos).publishEvent(new CancelacionResuelta(TORNEO_ID));
    }

    // --- con gastos: el tope ------------------------------------------------------------------------

    @Test
    void justoEnElTopeQuedaEnRevisionSinTocarLaPlata() {
        conGastos(new BigDecimal("3000.00"), new BigDecimal("20"));

        CancelacionRealizada cancelacion = cancelar("Lluvia", List.of(gasto("600.00", "Cancha", PDF)));

        assertThat(cancelacion.estado()).isEqualTo("EN_REVISION");
        assertThat(cancelacion.totalGastos()).isEqualByComparingTo("600.00");
        assertThat(cancelacion.reintegrado()).isEqualByComparingTo("0");
        assertThat(torneo.getEstado()).isEqualTo(EstadoTorneo.CANCELACION_EN_REVISION);
        assertThat(guardada().getEstado()).isEqualTo(EstadoCancelacion.EN_REVISION);
        verify(cierreDeCancelacion, never()).cerrar(any());
        verify(eventos, never()).publishEvent(any(CancelacionResuelta.class));
    }

    @Test
    void elTopeSaleDelParametroDeLaPlataforma() {
        when(torneosPropios.buscarBloqueado(ORGANIZADOR_ID, TORNEO_ID)).thenReturn(torneo);
        when(custodiaService.recaudadoDelTorneo(TORNEO_ID)).thenReturn(new BigDecimal("3000.00"));
        when(parametrosPlataforma.topeGastosCancelacion()).thenReturn(new BigDecimal("10.00"));

        assertThatThrownBy(() -> cancelar("Lluvia", List.of(gasto("300.01", "Cancha", PDF))))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.GASTOS_SOBRE_TOPE);
                    assertThat(e.getMessage()).startsWith("Los gastos a retener no pueden superar el 10% del pozo.");
                    assertThat(e.getPropiedades()).containsEntry("maximo", new BigDecimal("300.00"))
                            .containsEntry("declarado", new BigDecimal("300.01"));
                });
    }

    @Test
    void sinPagosNoSePuedeRetenerNada() {
        when(torneosPropios.buscarBloqueado(ORGANIZADOR_ID, TORNEO_ID)).thenReturn(torneo);
        when(custodiaService.recaudadoDelTorneo(TORNEO_ID)).thenReturn(BigDecimal.ZERO);
        when(parametrosPlataforma.topeGastosCancelacion()).thenReturn(new BigDecimal("20.00"));

        assertThatThrownBy(() -> cancelar("Lluvia", List.of(gasto("1.00", "Cancha", PDF))))
                .isInstanceOfSatisfying(ApiException.class,
                        error(HttpStatus.BAD_REQUEST, CodigoError.GASTOS_SOBRE_TOPE));
    }

    @Test
    void losGastosQuedanGuardadosConSuComprobante() {
        conGastos(new BigDecimal("3000.00"), new BigDecimal("20"));

        cancelar("Lluvia", List.of(gasto("300.00", " Alquiler de la cancha ", PDF), gasto("80.00", "Trofeos", PNG)));

        ArgumentCaptor<GastoCancelacion> gastos = ArgumentCaptor.forClass(GastoCancelacion.class);
        verify(gastoCancelacionRepository, times(2)).save(gastos.capture());
        assertThat(gastos.getAllValues())
                .extracting(GastoCancelacion::getConcepto, GastoCancelacion::getMonto, GastoCancelacion::getComprobante,
                        GastoCancelacion::getTipoContenido)
                .containsExactly(
                        tuple("Alquiler de la cancha", new BigDecimal("300.00"),
                                "torneos/17/cancelacion/gasto-1.pdf", "application/pdf"),
                        tuple("Trofeos", new BigDecimal("80.00"),
                                "torneos/17/cancelacion/gasto-2.png", "image/png"));
        verify(almacen).guardar("torneos/17/cancelacion/gasto-1.pdf", PDF, "application/pdf");
        verify(almacen).guardar("torneos/17/cancelacion/gasto-2.png", PNG, "image/png");
    }

    // --- lo que lee el organizador --------------------------------------------------------------------

    @Test
    void antesDeCancelarElOrganizadorVeElPozoYElTope() {
        detalleCon(null);

        CancelacionDelTorneo detalle = cancelacionService.detalle(ORGANIZADOR_ID, TORNEO_ID);

        assertThat(detalle.pozo()).isEqualByComparingTo("3000.00");
        assertThat(detalle.pctMaximo()).isEqualByComparingTo("20");
        assertThat(detalle.maximoGastos()).isEqualByComparingTo("600.00");
        assertThat(detalle.estado()).isNull();
        assertThat(detalle.gastos()).isEmpty();
    }

    @Test
    void conLaCancelacionEnRevisionVeLosGastosQueDeclaro() {
        detalleCon(cancelacion(EstadoCancelacion.EN_REVISION), gastoCancelacion("Cancha", "300.00"));

        CancelacionDelTorneo detalle = cancelacionService.detalle(ORGANIZADOR_ID, TORNEO_ID);

        assertThat(detalle.estado()).isEqualTo("EN_REVISION");
        assertThat(detalle.gastos()).containsExactly(new GastoDeLaCancelacion("Cancha", new BigDecimal("300.00")));
        assertThat(detalle.totalGastos()).isEqualByComparingTo("300.00");
        assertThat(detalle.reintegrado()).isEqualByComparingTo("0");
        assertThat(detalle.retenido()).isEqualByComparingTo("0");
        assertThat(detalle.revisadaEn()).isNull();
    }

    @Test
    void conLaAprobacionVeLoRetenidoYLoReintegrado() {
        Cancelacion aprobada = cancelacion(EstadoCancelacion.APROBADA);
        aprobada.setRevisadaEn(Instant.parse("2026-12-02T12:00:00Z"));
        detalleCon(aprobada, gastoCancelacion("Alquiler de la cancha", "300.00"), gastoCancelacion("Árbitro", "150.50"));
        when(movimientoRepository.reintegrosDelTorneo(TORNEO_ID))
                .thenReturn(List.of(reintegro("949.83"), reintegro("949.83"), reintegro("949.84")));

        CancelacionDelTorneo detalle = cancelacionService.detalle(ORGANIZADOR_ID, TORNEO_ID);

        assertThat(detalle.estado()).isEqualTo("APROBADA");
        assertThat(detalle.revisadaEn()).isEqualTo(Instant.parse("2026-12-02T12:00:00Z"));
        assertThat(detalle.retenido()).isEqualByComparingTo("450.50");
        assertThat(detalle.reintegrado()).isEqualByComparingTo("2849.50");
        assertThat(detalle.motivoRechazo()).isNull();
    }

    @Test
    void conElRechazoVeElMotivoYQueNoSeRetuvoNada() {
        Cancelacion rechazada = cancelacion(EstadoCancelacion.RECHAZADA);
        rechazada.setMotivoRechazo("Los comprobantes no son del torneo");
        detalleCon(rechazada, gastoCancelacion("Alquiler de la cancha", "300.00"));
        when(movimientoRepository.reintegrosDelTorneo(TORNEO_ID))
                .thenReturn(List.of(reintegro("1100.00"), reintegro("1100.00"), reintegro("1100.00")));

        CancelacionDelTorneo detalle = cancelacionService.detalle(ORGANIZADOR_ID, TORNEO_ID);

        assertThat(detalle.estado()).isEqualTo("RECHAZADA");
        assertThat(detalle.motivoRechazo()).isEqualTo("Los comprobantes no son del torneo");
        assertThat(detalle.retenido()).isEqualByComparingTo("0");
        assertThat(detalle.reintegrado()).isEqualByComparingTo("3300.00");
    }

    // --- por inscriptos insuficientes (PICA-447) --------------------------------------------------------

    @Test
    void conGastosPagadosLaCancelacionPorInscriptosInsuficientesQuedaEnRevisionSinTocarNadaMas() {
        Gasto pagado = new Gasto(torneo, 1);
        pagado.setMonto(new BigDecimal("500"));
        pagado.setMontoAbonado(new BigDecimal("500"));
        when(gastoRepository.findByTorneoIdOrderByIdGastoIdAsc(TORNEO_ID)).thenReturn(List.of(pagado));
        cancelacionGuardada();

        cancelacionService.cancelarPorInscriptosInsuficientes(torneo, 1, 2);

        assertThat(torneo.getEstado()).isEqualTo(EstadoTorneo.CANCELACION_EN_REVISION);
        assertThat(torneo.getMotivoCancelacion())
                .isEqualTo("La inscripción cerró con 1 inscripciones confirmadas y hacían falta al menos 2");
        assertThat(guardada().getEstado()).isEqualTo(EstadoCancelacion.EN_REVISION);
        assertThat(auditoria(null)).containsEntry("motivo", "INSCRIPTOS_INSUFICIENTES")
                .containsEntry("confirmadas", 1L).containsEntry("minimo", 2);
        verify(cierreDeCancelacion, never()).cerrar(any());
        verify(eventos).publishEvent(new TorneoEstadoCambiado(TORNEO_ID, EstadoTorneo.INSCRIPCION_ABIERTA,
                EstadoTorneo.CANCELACION_EN_REVISION));
    }

    @Test
    void unGastoPrevistoSinPagarNoFrenaLaCancelacionAutomatica() {
        Gasto previsto = new Gasto(torneo, 1);
        previsto.setMonto(new BigDecimal("500"));
        when(gastoRepository.findByTorneoIdOrderByIdGastoIdAsc(TORNEO_ID)).thenReturn(List.of(previsto));
        cancelacionGuardada();

        cancelacionService.cancelarPorInscriptosInsuficientes(torneo, 1, 2);

        assertThat(guardada().getEstado()).isEqualTo(EstadoCancelacion.AUTOMATICA);
        verify(cierreDeCancelacion).cerrar(torneo);
        verify(eventos).publishEvent(new CancelacionResuelta(TORNEO_ID));
    }

    // --- ayudas ---------------------------------------------------------------------------------------

    private CancelacionRealizada cancelar(String motivo, List<GastoDeclarado> gastos) {
        return cancelacionService.cancelar(ORGANIZADOR_ID, TORNEO_ID, new SolicitudCancelacion(motivo, gastos));
    }

    @SuppressWarnings("unchecked")
    private List<ErrorCampo> erroresAlCancelar(String motivo, List<GastoDeclarado> gastos) {
        ApiException error = catchThrowableOfType(ApiException.class,
                () -> cancelar(motivo, gastos));
        assertThat(error.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(error.getCodigo()).isEqualTo(CodigoError.VALIDACION);
        return (List<ErrorCampo>) error.getPropiedades().get("errores");
    }

    /** El torneo propio, con ese pozo, y la cancelación que se guarda con su id. */
    private void sinGastos(BigDecimal pozo) {
        when(torneosPropios.buscarBloqueado(ORGANIZADOR_ID, TORNEO_ID)).thenReturn(torneo);
        when(custodiaService.recaudadoDelTorneo(TORNEO_ID)).thenReturn(pozo);
        cancelacionGuardada();
    }

    private void conGastos(BigDecimal pozo, BigDecimal pctTope) {
        sinGastos(pozo);
        when(parametrosPlataforma.topeGastosCancelacion()).thenReturn(pctTope);
    }

    private void cancelacionGuardada() {
        when(cancelacionRepository.saveAndFlush(any(Cancelacion.class))).thenAnswer(i -> {
            Cancelacion cancelacion = i.getArgument(0);
            DatosDePrueba.id(cancelacion, CANCELACION_ID);
            return cancelacion;
        });
    }

    private Cancelacion guardada() {
        ArgumentCaptor<Cancelacion> cancelacion = ArgumentCaptor.forClass(Cancelacion.class);
        verify(cancelacionRepository).saveAndFlush(cancelacion.capture());
        return cancelacion.getValue();
    }

    /** El detalle de la auditoría CANCELACION del torneo, con quien la hizo (null si fue la tarea programada). */
    @SuppressWarnings("unchecked")
    private Map<String, Object> auditoria(Long usuarioId) {
        ArgumentCaptor<Map<String, Object>> detalle = ArgumentCaptor.forClass(Map.class);
        if (usuarioId == null) {
            verify(auditoriaService).registrar(isNull(), eq(AccionAuditoria.CANCELACION), eq(EntidadAuditoria.TORNEO),
                    eq("17"), detalle.capture());
        } else {
            verify(auditoriaService).registrar(eq(usuarioId), eq(AccionAuditoria.CANCELACION),
                    eq(EntidadAuditoria.TORNEO), eq("17"), detalle.capture());
        }
        return detalle.getValue();
    }

    private void detalleCon(Cancelacion cancelacion, GastoCancelacion... gastos) {
        when(torneosPropios.buscarPropio(ORGANIZADOR_ID, TORNEO_ID)).thenReturn(torneo);
        when(custodiaService.recaudadoDelTorneo(TORNEO_ID)).thenReturn(new BigDecimal("3000.00"));
        when(parametrosPlataforma.topeGastosCancelacion()).thenReturn(new BigDecimal("20.00"));
        when(cancelacionRepository.findByTorneoId(TORNEO_ID)).thenReturn(Optional.ofNullable(cancelacion));
        if (cancelacion != null) {
            when(gastoCancelacionRepository.findByCancelacionIdOrderByIdAsc(CANCELACION_ID)).thenReturn(List.of(gastos));
        }
    }

    private Cancelacion cancelacion(EstadoCancelacion estado) {
        Cancelacion cancelacion = new Cancelacion();
        DatosDePrueba.id(cancelacion, CANCELACION_ID);
        cancelacion.setTorneo(torneo);
        cancelacion.setEstado(estado);
        torneo.setMotivoCancelacion("Se inundó la cancha");
        return cancelacion;
    }

    private static GastoCancelacion gastoCancelacion(String concepto, String monto) {
        GastoCancelacion gasto = new GastoCancelacion();
        gasto.setConcepto(concepto);
        gasto.setMonto(new BigDecimal(monto));
        return gasto;
    }

    private static Movimiento reintegro(String monto) {
        Movimiento reintegro = new Movimiento();
        reintegro.setMonto(new BigDecimal(monto));
        return reintegro;
    }

    private static GastoDeclarado gasto(String monto, String concepto, byte[] comprobante) {
        return new GastoDeclarado(new BigDecimal(monto), concepto, comprobante);
    }
}
