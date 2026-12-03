package com.hydra.pica.plataforma_pica.billetera.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import com.hydra.pica.plataforma_pica.billetera.domain.Billetera;
import com.hydra.pica.plataforma_pica.billetera.domain.Custodia;
import com.hydra.pica.plataforma_pica.billetera.domain.EstadoCustodia;
import com.hydra.pica.plataforma_pica.billetera.domain.EstadoMovimiento;
import com.hydra.pica.plataforma_pica.billetera.domain.Movimiento;
import com.hydra.pica.plataforma_pica.billetera.domain.TipoMovimiento;
import com.hydra.pica.plataforma_pica.billetera.dto.IngresoInscripcion;
import com.hydra.pica.plataforma_pica.billetera.dto.PanelFinanciero;
import com.hydra.pica.plataforma_pica.billetera.dto.RepartoLiquidacion;
import com.hydra.pica.plataforma_pica.billetera.dto.RepartoLiquidacion.Linea;
import com.hydra.pica.plataforma_pica.billetera.dto.RepartoLiquidacion.Origen;
import com.hydra.pica.plataforma_pica.billetera.repository.CustodiaRepository;
import com.hydra.pica.plataforma_pica.billetera.repository.MovimientoRepository;
import com.hydra.pica.plataforma_pica.billetera.service.Acreditacion.Rol;
import com.hydra.pica.plataforma_pica.common.error.ApiException;
import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import com.hydra.pica.plataforma_pica.common.security.CurrentUserProvider;
import com.hydra.pica.plataforma_pica.equipo.domain.Equipo;
import com.hydra.pica.plataforma_pica.inscripcion.domain.Inscripcion;
import com.hydra.pica.plataforma_pica.rifa.repository.RifaRepository;
import com.hydra.pica.plataforma_pica.torneo.domain.EstadoTorneo;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;
import com.hydra.pica.plataforma_pica.torneo.repository.GastoRepository;
import com.hydra.pica.plataforma_pica.torneo.repository.TorneoRepository;
import com.hydra.pica.plataforma_pica.user.domain.Persona;
import com.hydra.pica.plataforma_pica.user.domain.Usuario;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * Las cuentas del panel financiero (HU-608), como las de la liquidación: 4 inscriptos a $1000 más 10 % en la custodia
 * 4 del torneo 3, del organizador 1.
 */
@ExtendWith(MockitoExtension.class)
class PanelFinancieroServiceTest {

    private static final Long ORGANIZADOR = 1L;
    private static final Long TORNEO = 3L;
    private static final Instant LIQUIDADO_EN = Instant.parse("2026-11-30T20:00:00Z");

    @Mock private TorneoRepository torneoRepository;
    @Mock private CustodiaRepository custodiaRepository;
    @Mock private MovimientoRepository movimientoRepository;
    @Mock private GastoRepository gastoRepository;
    @Mock private RifaRepository rifaRepository;
    @Mock private RepartoLiquidacionService repartoLiquidacionService;
    @Mock private CurrentUserProvider currentUserProvider;

    @InjectMocks private PanelFinancieroService panelFinancieroService;

    @Test
    void conTorneoAdministrarSeVeElDeCualquierOrganizadorConLoEstimado() {
        when(currentUserProvider.getPermisos()).thenReturn(Set.of("TORNEO_ADMINISTRAR"));
        when(torneoRepository.findByIdAndEliminadoEnIsNull(TORNEO)).thenReturn(Optional.of(torneo()));
        conCustodia(EstadoCustodia.RETENIDA, "500.00");
        sinRifas();

        PanelFinanciero panel = panelFinancieroService.delTorneo(99L, TORNEO);

        assertThat(panel.liquidado()).isFalse();
        assertThat(panel.recaudado()).isEqualByComparingTo("4000.00");
        assertThat(panel.gastosAdministrativos()).isEqualByComparingTo("400.00");
        assertThat(panel.gastos()).isEqualByComparingTo("500.00");
        assertThat(panel.reintegroOrganizador()).isEqualByComparingTo("500.00");
        assertThat(panel.comprometidoEnPremios()).isEqualByComparingTo("3500.00");
        assertThat(panel.pozoAlOrganizador()).isEqualByComparingTo("0");
        assertThat(panel.pagos()).isEqualTo(4);
    }

    @Test
    void siLosGastosSuperanLoRecaudadoElReintegroLlegaHastaLoRecaudado() {
        delOrganizador();
        conCustodia(EstadoCustodia.RETENIDA, "6000.00");
        sinRifas();

        PanelFinanciero panel = panelFinancieroService.delTorneo(ORGANIZADOR, TORNEO);

        assertThat(panel.reintegroOrganizador()).isEqualByComparingTo("4000.00");
        assertThat(panel.comprometidoEnPremios()).isEqualByComparingTo("0");
    }

    @Test
    void liquidadoSinGanadoresElPozoQueFueAlOrganizadorVaAparteDeSuReintegro() {
        Torneo torneo = delOrganizador();
        conCustodia(EstadoCustodia.LIBERADA, "500.00");
        sinRifas();
        when(repartoLiquidacionService.delTorneo(torneo)).thenReturn(reparto(true,
                linea(Rol.ORGANIZADOR, Origen.TORNEO, "4000.00"), linea(Rol.PLATAFORMA, Origen.TORNEO, "400.00")));

        PanelFinanciero panel = panelFinancieroService.delTorneo(ORGANIZADOR, TORNEO);

        assertThat(panel.liquidado()).isTrue();
        assertThat(panel.liquidadoEn()).isEqualTo(LIQUIDADO_EN);
        assertThat(panel.reintegroOrganizador()).isEqualByComparingTo("500.00");
        assertThat(panel.comprometidoEnPremios()).isEqualByComparingTo("0");
        assertThat(panel.pozoAlOrganizador()).isEqualByComparingTo("3500.00");
    }

    @Test
    void liquidadoLosPremiosSonLoAcreditadoConElAporteDeLaRifaYaPagado() {
        Torneo torneo = delOrganizador();
        conCustodia(EstadoCustodia.LIBERADA, "500.00");
        sinRifas();
        when(repartoLiquidacionService.delTorneo(torneo)).thenReturn(reparto(true,
                linea(Rol.PREMIO, Origen.TORNEO, "2450.00"), linea(Rol.PREMIO, Origen.TORNEO, "1050.00"),
                linea(Rol.PREMIO, Origen.APORTE_RIFA, "300.00"), linea(Rol.ORGANIZADOR, Origen.TORNEO, "500.00")));

        PanelFinanciero panel = panelFinancieroService.delTorneo(ORGANIZADOR, TORNEO);

        assertThat(panel.comprometidoEnPremios()).isEqualByComparingTo("3800.00");
        assertThat(panel.aporteRifaAcreditado()).isEqualByComparingTo("300.00");
        assertThat(panel.pozoAlOrganizador()).isEqualByComparingTo("0");
    }

    @Test
    void otroOrganizadorNoLoVe() {
        when(currentUserProvider.getPermisos()).thenReturn(Set.of());
        when(torneoRepository.findByIdAndOrganizadorIdAndEliminadoEnIsNull(TORNEO, 7L)).thenReturn(Optional.empty());

        assertError(() -> panelFinancieroService.delTorneo(7L, TORNEO), HttpStatus.NOT_FOUND,
                CodigoError.TORNEO_NO_ENCONTRADO);
        assertError(() -> panelFinancieroService.liquidacionFinal(7L, TORNEO), HttpStatus.NOT_FOUND,
                CodigoError.TORNEO_NO_ENCONTRADO);
    }

    @Test
    void antesDeLiquidarLaDescargaEsFondosEnCustodia() {
        Torneo torneo = delOrganizador();
        when(repartoLiquidacionService.delTorneo(torneo)).thenReturn(reparto(false));

        assertError(() -> panelFinancieroService.liquidacionFinal(ORGANIZADOR, TORNEO), HttpStatus.CONFLICT,
                CodigoError.FONDOS_EN_CUSTODIA);
    }

    @Test
    void laLiquidacionFinalLlevaElRepartoYElReintegroDelOrganizador() {
        Torneo torneo = delOrganizador();
        RepartoLiquidacion reparto = reparto(true, linea(Rol.ORGANIZADOR, Origen.TORNEO, "4000.00"));
        when(repartoLiquidacionService.delTorneo(torneo)).thenReturn(reparto);
        conCustodia(EstadoCustodia.LIBERADA, "500.00");

        PanelFinancieroService.LiquidacionFinal liquidacion = panelFinancieroService.liquidacionFinal(ORGANIZADOR,
                TORNEO);

        assertThat(liquidacion).isEqualTo(new PanelFinancieroService.LiquidacionFinal(TORNEO, "Copa Panel", reparto,
                new BigDecimal("500.00")));
    }

    @Test
    void elLibroDeIngresosDeOtroOrganizadorEs404YSinPagosEsLaListaVacia() {
        when(currentUserProvider.getPermisos()).thenReturn(Set.of());
        when(torneoRepository.findByIdAndOrganizadorIdAndEliminadoEnIsNull(TORNEO, 7L)).thenReturn(Optional.empty());
        delOrganizador();
        when(custodiaRepository.findByTorneoId(TORNEO)).thenReturn(Optional.empty());

        assertError(() -> panelFinancieroService.ingresos(7L, TORNEO), HttpStatus.NOT_FOUND,
                CodigoError.TORNEO_NO_ENCONTRADO);
        assertThat(panelFinancieroService.ingresos(ORGANIZADOR, TORNEO)).isEmpty();
    }

    // --- el libro de ingresos -----------------------------------------------------------------------

    @Test
    void cadaPagoLlevaLosGastosDeSuInscripcionYQuienPago() {
        Inscripcion inscripcion = inscripcion(9L, "Los Pumas");
        Movimiento pago = movimiento(40L, TipoMovimiento.INSCRIPCION, EstadoMovimiento.CONFIRMADO, inscripcion, "1000.00");

        List<IngresoInscripcion> ingresos = PanelFinancieroService.ingresos(TORNEO, List.of(
                movimiento(41L, TipoMovimiento.COMISION, EstadoMovimiento.CONFIRMADO, inscripcion, "100.00"), pago));

        assertThat(ingresos).containsExactly(new IngresoInscripcion(40L, "I3-40", LIQUIDADO_EN, 9L, "Los Pumas",
                "Ana Test", "ana", new BigDecimal("1000.00"), new BigDecimal("100.00"), new BigDecimal("1100.00"),
                EstadoMovimiento.CONFIRMADO));
    }

    @Test
    void unPagoDevueltoYElNuevoDeLaMismaInscripcionNoMezclanSusGastos() {
        Inscripcion inscripcion = inscripcion(9L, null);

        List<IngresoInscripcion> ingresos = PanelFinancieroService.ingresos(TORNEO, List.of(
                movimiento(44L, TipoMovimiento.COMISION, EstadoMovimiento.CONFIRMADO, inscripcion, "120.00"),
                movimiento(43L, TipoMovimiento.INSCRIPCION, EstadoMovimiento.CONFIRMADO, inscripcion, "1200.00"),
                movimiento(42L, TipoMovimiento.COMISION, EstadoMovimiento.REVERTIDO, inscripcion, "100.00"),
                movimiento(41L, TipoMovimiento.INSCRIPCION, EstadoMovimiento.REVERTIDO, inscripcion, "1000.00")));

        assertThat(ingresos).extracting(IngresoInscripcion::movimientoId, IngresoInscripcion::gastosAdministrativos)
                .containsExactly(tuple(43L, new BigDecimal("120.00")),
                        tuple(41L, new BigDecimal("100.00")));
    }

    @Test
    void unPagoSinInscripcionNoTieneGastos() {
        Movimiento pago = movimiento(40L, TipoMovimiento.INSCRIPCION, EstadoMovimiento.CONFIRMADO, null, "1000.00");

        IngresoInscripcion ingreso = PanelFinancieroService.ingresos(TORNEO, List.of(pago)).getFirst();

        assertThat(ingreso.inscripcionId()).isNull();
        assertThat(ingreso.equipoNombre()).isNull();
        assertThat(ingreso.gastosAdministrativos()).isEqualByComparingTo("0");
        assertThat(ingreso.total()).isEqualByComparingTo("1000.00");
    }

    // --- ayudas -------------------------------------------------------------------------------------

    private static Torneo torneo() {
        Torneo torneo = new Torneo();
        ReflectionTestUtils.setField(torneo, "id", TORNEO);
        torneo.setNombre("Copa Panel");
        torneo.setEstado(EstadoTorneo.FINALIZADO);
        return torneo;
    }

    private Torneo delOrganizador() {
        Torneo torneo = torneo();
        when(currentUserProvider.getPermisos()).thenReturn(Set.of());
        when(torneoRepository.findByIdAndOrganizadorIdAndEliminadoEnIsNull(TORNEO, ORGANIZADOR))
                .thenReturn(Optional.of(torneo));
        return torneo;
    }

    /** La custodia 4 con los 4 pagos de $1000 y sus gastos, y esos gastos comunes del torneo. */
    private void conCustodia(EstadoCustodia estado, String gastosComunes) {
        Custodia custodia = new Custodia();
        ReflectionTestUtils.setField(custodia, "id", 4L);
        custodia.setEstado(estado);
        custodia.setLiberadaEn(estado == EstadoCustodia.LIBERADA ? LIQUIDADO_EN : null);
        when(custodiaRepository.findByTorneoId(TORNEO)).thenReturn(Optional.of(custodia));
        when(movimientoRepository.totalesDeLaCustodia(4L)).thenReturn(Arrays.asList(
                new Object[] {TipoMovimiento.INSCRIPCION, new BigDecimal("4000.00"), 4L},
                new Object[] {TipoMovimiento.COMISION, new BigDecimal("400.00"), 4L}));
        when(gastoRepository.honorariosEnCustodia(4L)).thenReturn(List.of());
        when(gastoRepository.totalComunes(TORNEO)).thenReturn(new BigDecimal(gastosComunes));
    }

    /** El panel suma lo que aportan las rifas del torneo: acá no tiene. */
    private void sinRifas() {
        when(rifaRepository.findByTorneoIdAndEliminadoEnIsNull(TORNEO)).thenReturn(List.of());
    }

    private static RepartoLiquidacion reparto(boolean liquidado, Linea... lineas) {
        BigDecimal total = Arrays.stream(lineas).map(Linea::monto).reduce(BigDecimal.ZERO, BigDecimal::add);
        return new RepartoLiquidacion(liquidado, liquidado ? LIQUIDADO_EN : null, total, "ARS", List.of(lineas));
    }

    private static Linea linea(Rol rol, Origen origen, String monto) {
        return new Linea(rol, origen, null, null, null, null, new BigDecimal(monto), LIQUIDADO_EN);
    }

    private static Inscripcion inscripcion(Long id, String equipo) {
        Inscripcion inscripcion = new Inscripcion();
        ReflectionTestUtils.setField(inscripcion, "id", id);
        if (equipo != null) {
            Equipo deLaInscripcion = new Equipo();
            deLaInscripcion.setNombre(equipo);
            inscripcion.setEquipo(deLaInscripcion);
        }
        return inscripcion;
    }

    private static Movimiento movimiento(Long id, TipoMovimiento tipo, EstadoMovimiento estado, Inscripcion inscripcion,
                                         String monto) {
        Persona persona = new Persona();
        persona.setNombres("Ana");
        persona.setApellidos("Test");
        Usuario ana = new Usuario();
        ana.setUsername("ana");
        ana.setPersona(persona);
        Movimiento movimiento = new Movimiento();
        ReflectionTestUtils.setField(movimiento, "id", id);
        ReflectionTestUtils.setField(movimiento, "creadoEn", LIQUIDADO_EN);
        movimiento.setTipo(tipo);
        movimiento.setEstado(estado);
        movimiento.setInscripcion(inscripcion);
        movimiento.setMonto(new BigDecimal(monto));
        movimiento.setBilletera(Billetera.nuevaPara(ana));
        return movimiento;
    }

    private static void assertError(ThrowingCallable accion, HttpStatus status, CodigoError codigo) {
        assertThatThrownBy(accion).isInstanceOfSatisfying(ApiException.class, e -> {
            assertThat(e.getStatus()).isEqualTo(status);
            assertThat(e.getCodigo()).isEqualTo(codigo);
        });
    }
}
