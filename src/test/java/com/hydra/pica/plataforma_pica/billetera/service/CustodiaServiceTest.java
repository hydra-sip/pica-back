package com.hydra.pica.plataforma_pica.billetera.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Map;
import java.util.Optional;

import com.hydra.pica.plataforma_pica.billetera.domain.Custodia;
import com.hydra.pica.plataforma_pica.billetera.domain.EstadoCustodia;
import com.hydra.pica.plataforma_pica.billetera.domain.TipoMovimiento;
import com.hydra.pica.plataforma_pica.billetera.dto.CustodiaResumen;
import com.hydra.pica.plataforma_pica.billetera.repository.CustodiaRepository;
import com.hydra.pica.plataforma_pica.billetera.repository.MovimientoRepository;
import com.hydra.pica.plataforma_pica.common.error.ApiException;
import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import com.hydra.pica.plataforma_pica.control.domain.AccionAuditoria;
import com.hydra.pica.plataforma_pica.control.domain.EntidadAuditoria;
import com.hydra.pica.plataforma_pica.control.service.AuditoriaService;
import com.hydra.pica.plataforma_pica.rifa.domain.EstadoRifa;
import com.hydra.pica.plataforma_pica.rifa.domain.Rifa;
import com.hydra.pica.plataforma_pica.rifa.repository.RifaRepository;
import com.hydra.pica.plataforma_pica.torneo.domain.EstadoTorneo;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;
import com.hydra.pica.plataforma_pica.torneo.repository.TorneoRepository;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * Las reglas de la custodia (HU-603): a qué custodia entra un pago, quién la ve y cuándo se abre la puerta de salida.
 * El organizador 1 tiene el torneo 3 y la rifa 5; la custodia es la 4.
 */
@ExtendWith(MockitoExtension.class)
class CustodiaServiceTest {

    private static final Instant AHORA = Instant.parse("2026-12-01T12:00:00Z");
    private static final Long ORGANIZADOR = 1L;
    private static final Long TORNEO = 3L;
    private static final Long RIFA = 5L;

    @Mock private CustodiaRepository custodiaRepository;
    @Mock private MovimientoRepository movimientoRepository;
    @Mock private TorneoRepository torneoRepository;
    @Mock private RifaRepository rifaRepository;
    @Mock private AuditoriaService auditoriaService;

    private CustodiaService custodiaService;

    @BeforeEach
    void setUp() {
        custodiaService = new CustodiaService(custodiaRepository, movimientoRepository, torneoRepository,
                rifaRepository, auditoriaService, Clock.fixed(AHORA, ZoneOffset.UTC));
    }

    // --- ingreso ------------------------------------------------------------------------------------

    @Test
    void unPagoSinTorneoNiRifaEsUnErrorDeQuienCobra() {
        SolicitudCobro sinEvento = new SolicitudCobro(7L, TipoMovimiento.COMISION, new BigDecimal("1000.00"), null,
                null, "sin-evento", "Sin evento");

        assertThatThrownBy(() -> custodiaService.paraIngresar(sinEvento))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Un pago con saldo entra a la custodia de un torneo o de una rifa");
    }

    @Test
    void laCompraEntraALaCustodiaDeLaRifaAunqueLaRifaTengaTorneo() {
        Custodia deLaRifa = custodia(EstadoCustodia.RETENIDA);
        when(custodiaRepository.findParaIngresarPorRifaId(RIFA)).thenReturn(Optional.of(deLaRifa));

        Custodia custodia = custodiaService.paraIngresar(new SolicitudCobro(7L, TipoMovimiento.COMPRA_NUMERO,
                new BigDecimal("500.00"), TORNEO, null, "ticket-1", "Rifa", RIFA));

        assertThat(custodia).isSameAs(deLaRifa);
        verify(custodiaRepository).crearDeLaRifa(RIFA);
        verify(custodiaRepository, never()).crearDelTorneo(any());
    }

    @Test
    void unaCustodiaYaLiberadaNoRecibeMasPagos() {
        when(custodiaRepository.findParaIngresarPorTorneoId(TORNEO))
                .thenReturn(Optional.of(custodia(EstadoCustodia.LIBERADA)));

        assertThatThrownBy(() -> custodiaService.paraIngresar(new SolicitudCobro(7L, TipoMovimiento.INSCRIPCION,
                new BigDecimal("1000.00"), TORNEO, 9L, "inscripcion-9", "Inscripción")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("La custodia 4 ya se liberó");
    }

    // --- el organizador -----------------------------------------------------------------------------

    @Test
    void sinPagosLaCustodiaEstaVacia() {
        delOrganizador(torneo(EstadoTorneo.INSCRIPCION_ABIERTA));
        when(custodiaRepository.findByTorneoId(TORNEO)).thenReturn(Optional.empty());

        CustodiaResumen resumen = custodiaService.resumenDelTorneo(ORGANIZADOR, TORNEO);

        assertThat(resumen.estado()).isEqualTo(EstadoCustodia.RETENIDA);
        assertThat(resumen.total()).isEqualByComparingTo("0");
        assertThat(resumen.recaudado()).isEqualByComparingTo("0");
        assertThat(resumen.pagos()).isZero();
        assertThat(resumen.eventoTerminado()).isFalse();
    }

    @Test
    void elResumenSeparaLoRecaudadoDeLosGastosAdministrativos() {
        delOrganizador(torneo(EstadoTorneo.FINALIZADO));
        when(custodiaRepository.findByTorneoId(TORNEO)).thenReturn(Optional.of(custodia(EstadoCustodia.RETENIDA)));
        conTotales(fila(TipoMovimiento.INSCRIPCION, "3000.00", 3), fila(TipoMovimiento.COMISION, "300.00", 3));

        CustodiaResumen resumen = custodiaService.resumenDelTorneo(ORGANIZADOR, TORNEO);

        assertThat(resumen.total()).isEqualByComparingTo("3300.00");
        assertThat(resumen.recaudado()).isEqualByComparingTo("3000.00");
        assertThat(resumen.gastosAdministrativos()).isEqualByComparingTo("300.00");
        assertThat(resumen.pagos()).isEqualTo(3);
        assertThat(resumen.eventoTerminado()).isTrue();
    }

    @Test
    void soloElOrganizadorVeLaCustodia() {
        when(torneoRepository.findByIdAndOrganizadorIdAndEliminadoEnIsNull(TORNEO, 7L)).thenReturn(Optional.empty());

        assertError(() -> custodiaService.resumenDelTorneo(7L, TORNEO), HttpStatus.NOT_FOUND,
                CodigoError.TORNEO_NO_ENCONTRADO);
    }

    @Test
    void elOrganizadorNoRetiraLosFondosDeSuTorneoAntesDelCierre() {
        delOrganizador(torneo(EstadoTorneo.INSCRIPCION_ABIERTA));

        assertError(() -> custodiaService.retirarDelTorneo(ORGANIZADOR, TORNEO), HttpStatus.CONFLICT,
                CodigoError.FONDOS_EN_CUSTODIA);
    }

    @Test
    void niDespuesDelCierreElOrganizadorLosSacaDirecto() {
        delOrganizador(torneo(EstadoTorneo.FINALIZADO));
        when(custodiaRepository.findByTorneoId(TORNEO)).thenReturn(Optional.of(custodia(EstadoCustodia.RETENIDA)));

        assertError(() -> custodiaService.retirarDelTorneo(ORGANIZADOR, TORNEO), HttpStatus.CONFLICT,
                CodigoError.FONDOS_EN_CUSTODIA);
    }

    @Test
    void conLaCustodiaYaLiquidadaLoSuyoEstaEnLaBilletera() {
        delOrganizador(torneo(EstadoTorneo.FINALIZADO));
        when(custodiaRepository.findByTorneoId(TORNEO)).thenReturn(Optional.of(custodia(EstadoCustodia.LIBERADA)));

        assertThatThrownBy(() -> custodiaService.retirarDelTorneo(ORGANIZADOR, TORNEO))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.CUSTODIA_LIBERADA);
                    assertThat(e.getPropiedades()).containsEntry("estado", EstadoCustodia.LIBERADA);
                });
    }

    // --- la puerta de salida ------------------------------------------------------------------------

    @ParameterizedTest
    @EnumSource(value = EstadoTorneo.class, names = {"EN_CURSO", "CANCELACION_EN_REVISION"})
    void conElTorneoSinTerminarLaPuertaDeSalidaFallaConFondosEnCustodia(EstadoTorneo estado) {
        when(torneoRepository.findByIdAndEliminadoEnIsNull(TORNEO)).thenReturn(Optional.of(torneo(estado)));

        assertError(() -> custodiaService.liberarTorneo(TORNEO), HttpStatus.CONFLICT, CodigoError.FONDOS_EN_CUSTODIA);

        verify(custodiaRepository, never()).descontarDelRetenido(any());
    }

    @Test
    void conElTorneoCanceladoQuedaParaReintegrar() {
        Custodia custodia = custodia(EstadoCustodia.RETENIDA);
        when(torneoRepository.findByIdAndEliminadoEnIsNull(TORNEO)).thenReturn(Optional.of(torneo(EstadoTorneo.CANCELADO)));
        when(custodiaRepository.findParaLiberarPorTorneoId(TORNEO)).thenReturn(Optional.of(custodia));
        conTotales(fila(TipoMovimiento.INSCRIPCION, "1000.00", 1), fila(TipoMovimiento.COMISION, "100.00", 1));

        LiberacionCustodia liberacion = custodiaService.liberarTorneo(TORNEO);

        assertThat(liberacion).isEqualTo(new LiberacionCustodia(4L, EstadoCustodia.REINTEGRADA,
                new BigDecimal("1100.00"), new BigDecimal("100.00")));
        assertThat(custodia.getEstado()).isEqualTo(EstadoCustodia.REINTEGRADA);
        assertThat(custodia.getLiberadaEn()).isEqualTo(AHORA);
        verify(custodiaRepository).descontarDelRetenido(4L);
        verify(auditoriaService).registrar(eq(null), eq(AccionAuditoria.PAGO), eq(EntidadAuditoria.CUSTODIA), eq("4"),
                eq(Map.of("estado", EstadoCustodia.REINTEGRADA, "total", new BigDecimal("1100.00"),
                        "gastosAdministrativos", new BigDecimal("100.00"))));
    }

    @Test
    void unEventoTerminadoSinPagosSeLiberaVacio() {
        when(torneoRepository.findByIdAndEliminadoEnIsNull(TORNEO)).thenReturn(Optional.of(torneo(EstadoTorneo.FINALIZADO)));
        when(custodiaRepository.findParaLiberarPorTorneoId(TORNEO)).thenReturn(Optional.empty());

        LiberacionCustodia liberacion = custodiaService.liberarTorneo(TORNEO);

        assertThat(liberacion).isEqualTo(new LiberacionCustodia(null, EstadoCustodia.LIBERADA, BigDecimal.ZERO,
                BigDecimal.ZERO));
    }

    @Test
    void laRifaEnVentaTampocoSeLibera() {
        Rifa enVenta = rifa(EstadoRifa.EN_VENTA, null);
        when(rifaRepository.findByIdAndEliminadoEnIsNull(RIFA)).thenReturn(Optional.of(enVenta));
        when(rifaRepository.findByIdAndOrganizadorIdAndEliminadoEnIsNull(RIFA, ORGANIZADOR))
                .thenReturn(Optional.of(enVenta));

        assertError(() -> custodiaService.liberarRifa(RIFA), HttpStatus.CONFLICT, CodigoError.FONDOS_EN_CUSTODIA);
        assertError(() -> custodiaService.retirarDeLaRifa(ORGANIZADOR, RIFA), HttpStatus.CONFLICT,
                CodigoError.FONDOS_EN_CUSTODIA);
    }

    @Test
    void laRifaSeLiberaAlVencerElPlazoDeReclamo() {
        // sorteada hace una hora: el plazo de 48 h sigue abierto
        Rifa rifa = rifa(EstadoRifa.SORTEADA, AHORA.minus(Duration.ofHours(1)));
        when(rifaRepository.findByIdAndEliminadoEnIsNull(RIFA)).thenReturn(Optional.of(rifa));
        assertError(() -> custodiaService.liberarRifa(RIFA), HttpStatus.CONFLICT, CodigoError.FONDOS_EN_CUSTODIA);
        rifa.setSemillaObtenidaEn(AHORA.minus(Duration.ofHours(49)));
        when(custodiaRepository.findParaLiberarPorRifaId(RIFA)).thenReturn(Optional.of(custodia(EstadoCustodia.RETENIDA)));
        conTotales(fila(TipoMovimiento.COMPRA_NUMERO, "500.00", 1), fila(TipoMovimiento.COMISION, "50.00", 1));

        LiberacionCustodia liberacion = custodiaService.liberarRifa(RIFA);

        assertThat(liberacion.estado()).isEqualTo(EstadoCustodia.LIBERADA);
        assertThat(liberacion.total()).isEqualByComparingTo("550.00");
        verify(custodiaRepository).descontarDelRetenido(4L);
    }

    @Test
    void unaRifaCanceladaQuedaParaReintegrar() {
        when(rifaRepository.findByIdAndEliminadoEnIsNull(RIFA)).thenReturn(Optional.of(rifa(EstadoRifa.CANCELADA, null)));
        when(custodiaRepository.findParaLiberarPorRifaId(RIFA)).thenReturn(Optional.of(custodia(EstadoCustodia.RETENIDA)));
        conTotales();

        assertThat(custodiaService.liberarRifa(RIFA).estado()).isEqualTo(EstadoCustodia.REINTEGRADA);
    }

    // --- ayudas -------------------------------------------------------------------------------------

    private void delOrganizador(Torneo torneo) {
        when(torneoRepository.findByIdAndOrganizadorIdAndEliminadoEnIsNull(TORNEO, ORGANIZADOR))
                .thenReturn(Optional.of(torneo));
    }

    private void conTotales(Object[]... filas) {
        when(movimientoRepository.totalesDeLaCustodia(4L)).thenReturn(Arrays.asList(filas));
    }

    private static Object[] fila(TipoMovimiento tipo, String suma, long cantidad) {
        return new Object[] {tipo, new BigDecimal(suma), cantidad};
    }

    private static Torneo torneo(EstadoTorneo estado) {
        Torneo torneo = new Torneo();
        ReflectionTestUtils.setField(torneo, "id", TORNEO);
        torneo.setEstado(estado);
        return torneo;
    }

    private static Rifa rifa(EstadoRifa estado, Instant semillaObtenidaEn) {
        Rifa rifa = new Rifa();
        ReflectionTestUtils.setField(rifa, "id", RIFA);
        rifa.setEstado(estado);
        rifa.setSemillaObtenidaEn(semillaObtenidaEn);
        return rifa;
    }

    private static Custodia custodia(EstadoCustodia estado) {
        Custodia custodia = new Custodia();
        ReflectionTestUtils.setField(custodia, "id", 4L);
        custodia.setEstado(estado);
        return custodia;
    }

    private static void assertError(ThrowingCallable accion, HttpStatus status, CodigoError codigo) {
        assertThatThrownBy(accion).isInstanceOfSatisfying(ApiException.class, e -> {
            assertThat(e.getStatus()).isEqualTo(status);
            assertThat(e.getCodigo()).isEqualTo(codigo);
        });
    }
}
