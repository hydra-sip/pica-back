package com.hydra.pica.plataforma_pica.torneo.service;

import static com.hydra.pica.plataforma_pica.torneo.service.DatosDePrueba.error;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import com.hydra.pica.plataforma_pica.billetera.domain.Custodia;
import com.hydra.pica.plataforma_pica.billetera.domain.EstadoCustodia;
import com.hydra.pica.plataforma_pica.billetera.domain.Movimiento;
import com.hydra.pica.plataforma_pica.billetera.repository.BilleteraRepository;
import com.hydra.pica.plataforma_pica.billetera.repository.CustodiaRepository;
import com.hydra.pica.plataforma_pica.billetera.repository.MovimientoRepository;
import com.hydra.pica.plataforma_pica.billetera.service.CobroService;
import com.hydra.pica.plataforma_pica.common.error.ApiException;
import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import com.hydra.pica.plataforma_pica.control.service.AuditoriaService;
import com.hydra.pica.plataforma_pica.torneo.domain.ArbitroDesignado;
import com.hydra.pica.plataforma_pica.torneo.domain.ArbitroDesignadoId;
import com.hydra.pica.plataforma_pica.torneo.domain.EstadoDesignacion;
import com.hydra.pica.plataforma_pica.torneo.domain.EstadoPagoGasto;
import com.hydra.pica.plataforma_pica.torneo.domain.EstadoTorneo;
import com.hydra.pica.plataforma_pica.torneo.domain.Gasto;
import com.hydra.pica.plataforma_pica.torneo.domain.GastoId;
import com.hydra.pica.plataforma_pica.torneo.domain.PermisoArbitro;
import com.hydra.pica.plataforma_pica.torneo.domain.TipoGasto;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;
import com.hydra.pica.plataforma_pica.torneo.dto.HonorarioDesignacion;
import com.hydra.pica.plataforma_pica.torneo.dto.PagoGastoRequest;
import com.hydra.pica.plataforma_pica.torneo.repository.ArbitroDesignadoRepository;
import com.hydra.pica.plataforma_pica.torneo.repository.GastoRepository;
import com.hydra.pica.plataforma_pica.user.domain.Usuario;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

/** El pago de los gastos previstos y el honorario arbitral en la custodia (HU-604). */
@ExtendWith(MockitoExtension.class)
class HonorariosServiceTest {

    private static final Long ORGANIZADOR_ID = 1L;
    private static final Long TORNEO_ID = 17L;
    private static final Long JUEZ_ID = 7L;
    private static final int CANCHA = 1;
    private static final int HONORARIO = 2;

    @Mock private TorneosPropios torneosPropios;
    @Mock private GastoRepository gastoRepository;
    @Mock private ArbitroDesignadoRepository arbitroRepository;
    @Mock private CobroService cobroService;
    @Mock private BilleteraRepository billeteraRepository;
    @Mock private MovimientoRepository movimientoRepository;
    @Mock private CustodiaRepository custodiaRepository;
    @Mock private AuditoriaService auditoriaService;
    @Spy private Clock clock = Clock.fixed(Instant.parse("2026-12-01T12:00:00Z"), ZoneOffset.UTC);

    @InjectMocks private HonorariosService honorariosService;

    private final Torneo torneo =
            DatosDePrueba.torneo(TORNEO_ID, DatosDePrueba.usuario(ORGANIZADOR_ID, "org_hon"), EstadoTorneo.EN_CURSO);
    private final Usuario juez = DatosDePrueba.verificado(JUEZ_ID, "juez_ok");

    // --- la identidad -------------------------------------------------------------

    @Test
    void enUnTorneoConDineroNoArbitraQuienNoVerificoSuIdentidad() {
        torneo.setValorInscripcion(new BigDecimal("1000"));
        Usuario sinVerificar = DatosDePrueba.usuario(8L, "juez_sin_dni");

        assertThatThrownBy(() -> HonorariosService.exigirIdentidad(torneo, sinVerificar))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.IDENTIDAD_NO_VERIFICADA);
                    assertThat(e.getMessage()).isEqualTo(
                            "El usuario propuesto debe verificar su identidad antes de arbitrar torneos con dinero");
                    assertThat(e.getPropiedades()).containsEntry("usuarioId", 8L);
                });
    }

    @Test
    void enUnTorneoConDineroArbitraQuienVerificoSuIdentidad() {
        torneo.setValorInscripcion(new BigDecimal("1000"));

        assertThatCode(() -> HonorariosService.exigirIdentidad(torneo, juez)).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = "0")
    void enUnTorneoGratisNoHaceFaltaLaIdentidad(BigDecimal valor) {
        torneo.setValorInscripcion(valor);
        Usuario sinVerificar = DatosDePrueba.usuario(8L, "juez_sin_dni");

        assertThat(HonorariosService.conDinero(torneo)).isFalse();
        assertThatCode(() -> HonorariosService.exigirIdentidad(torneo, sinVerificar)).doesNotThrowAnyException();
    }

    // --- el pago -------------------------------------------------------------------

    @ParameterizedTest
    @CsvSource({", ' '", "7, Factura B 0001"})
    void vaElArbitroOElComprobanteUnoDeLosDos(Long arbitroId, String comprobante) {
        assertThatThrownBy(() -> honorariosService.pagar(ORGANIZADOR_ID, TORNEO_ID, HONORARIO,
                new PagoGastoRequest(arbitroId, comprobante)))
                .isInstanceOfSatisfying(ApiException.class, error(HttpStatus.BAD_REQUEST, CodigoError.VALIDACION));
    }

    @ParameterizedTest
    @EnumSource(value = EstadoTorneo.class, names = {"FINALIZADO", "CANCELADO", "CANCELACION_EN_REVISION"})
    void conElTorneoTerminadoOEnRevisionYaNoSePaga(EstadoTorneo estado) {
        torneo.setEstado(estado);
        when(torneosPropios.buscarBloqueado(ORGANIZADOR_ID, TORNEO_ID)).thenReturn(torneo);

        assertThatThrownBy(this::depositar)
                .isInstanceOfSatisfying(ApiException.class, error(HttpStatus.CONFLICT, CodigoError.TORNEO_NO_EDITABLE));
    }

    @Test
    void unHonorarioNoSeDepositaDosVeces() {
        Gasto honorario = honorario();
        honorario.setMovimiento(new Movimiento());
        honorario.setBeneficiario(juez);
        when(torneosPropios.buscarBloqueado(ORGANIZADOR_ID, TORNEO_ID)).thenReturn(torneo);
        when(gastoRepository.findById(new GastoId(TORNEO_ID, HONORARIO))).thenReturn(Optional.of(honorario));

        assertThatThrownBy(this::depositar)
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.HONORARIO_YA_DEPOSITADO);
                    assertThat(e.getPropiedades()).containsEntry("arbitroId", JUEZ_ID);
                });
    }

    @Test
    void unArbitroQueNoEstaDesignadoNoRecibeHonorario() {
        when(torneosPropios.buscarBloqueado(ORGANIZADOR_ID, TORNEO_ID)).thenReturn(torneo);
        when(gastoRepository.findById(new GastoId(TORNEO_ID, HONORARIO))).thenReturn(Optional.of(honorario()));
        when(arbitroRepository.findById(new ArbitroDesignadoId(TORNEO_ID, JUEZ_ID))).thenReturn(Optional.empty());

        assertThatThrownBy(this::depositar)
                .isInstanceOfSatisfying(ApiException.class, error(HttpStatus.NOT_FOUND, CodigoError.ARBITRO_NO_ENCONTRADO));
    }

    @Test
    void unArbitroQueRechazoLaDesignacionNoRecibeHonorario() {
        ArbitroDesignado rechazado = new ArbitroDesignado(torneo, juez, Set.of(PermisoArbitro.CARGAR_RESULTADOS));
        rechazado.rechazar("No puedo ese día");
        when(torneosPropios.buscarBloqueado(ORGANIZADOR_ID, TORNEO_ID)).thenReturn(torneo);
        when(gastoRepository.findById(new GastoId(TORNEO_ID, HONORARIO))).thenReturn(Optional.of(honorario()));
        when(arbitroRepository.findById(new ArbitroDesignadoId(TORNEO_ID, JUEZ_ID))).thenReturn(Optional.of(rechazado));

        assertThatThrownBy(this::depositar)
                .isInstanceOfSatisfying(ApiException.class, error(HttpStatus.NOT_FOUND, CodigoError.ARBITRO_NO_ENCONTRADO));
    }

    @Test
    void unHonorarioConUnComprobanteExternoNoEsDeducible() {
        when(torneosPropios.buscarBloqueado(ORGANIZADOR_ID, TORNEO_ID)).thenReturn(torneo);
        when(gastoRepository.findById(new GastoId(TORNEO_ID, HONORARIO))).thenReturn(Optional.of(honorario()));

        assertThatThrownBy(() -> honorariosService.pagar(ORGANIZADOR_ID, TORNEO_ID, HONORARIO,
                new PagoGastoRequest(null, "Transferencia bancaria 123")))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.HONORARIO_NO_DEDUCIBLE);
                    assertThat(e.getMessage()).isEqualTo("Los honorarios arbitrales solo son deducibles si se abonan "
                            + "mediante transferencia interna de la plataforma");
                });
    }

    @Test
    void unGastoComunNoSeDeposita() {
        Gasto cancha = new Gasto(torneo, CANCHA);
        cancha.setMonto(new BigDecimal("500"));
        when(torneosPropios.buscarBloqueado(ORGANIZADOR_ID, TORNEO_ID)).thenReturn(torneo);
        when(gastoRepository.findById(new GastoId(TORNEO_ID, CANCHA))).thenReturn(Optional.of(cancha));

        assertThatThrownBy(() -> honorariosService.pagar(ORGANIZADOR_ID, TORNEO_ID, CANCHA,
                new PagoGastoRequest(JUEZ_ID, null)))
                .isInstanceOfSatisfying(ApiException.class, error(HttpStatus.CONFLICT, CodigoError.GASTO_NO_ES_HONORARIO));
    }

    // --- lo que ve el árbitro ------------------------------------------------------

    @Test
    void elArbitroVeElHonorarioRetenidoEnSuDesignacion() {
        when(gastoRepository.honorariosDelArbitro(JUEZ_ID)).thenReturn(List.of(depositado(HONORARIO, "3000.00")));

        Map<Long, HonorarioDesignacion> honorarios = honorariosService.delArbitro(JUEZ_ID);

        assertThat(honorarios).containsExactly(Map.entry(TORNEO_ID,
                new HonorarioDesignacion(new BigDecimal("3000.00"), "ARS", EstadoPagoGasto.EN_CUSTODIA)));
    }

    @Test
    void dosHonorariosDelMismoTorneoSeSuman() {
        when(gastoRepository.honorariosDelArbitro(JUEZ_ID))
                .thenReturn(List.of(depositado(HONORARIO, "3000.00"), depositado(3, "1500.00")));

        Map<Long, HonorarioDesignacion> honorarios = honorariosService.delArbitro(JUEZ_ID);

        assertThat(honorarios.get(TORNEO_ID).monto()).isEqualByComparingTo("4500.00");
    }

    private void depositar() {
        honorariosService.pagar(ORGANIZADOR_ID, TORNEO_ID, HONORARIO, new PagoGastoRequest(JUEZ_ID, null));
    }

    private Gasto honorario() {
        Gasto honorario = new Gasto(torneo, HONORARIO);
        honorario.setDescripcion("Árbitro");
        honorario.setMonto(new BigDecimal("3000"));
        honorario.setTipo(TipoGasto.HONORARIO_ARBITRAL);
        return honorario;
    }

    /** Un honorario depositado en la custodia retenida del torneo. */
    private Gasto depositado(int gastoId, String monto) {
        Custodia custodia = new Custodia();
        custodia.setEstado(EstadoCustodia.RETENIDA);
        Movimiento deposito = new Movimiento();
        deposito.setMonto(new BigDecimal(monto));
        deposito.setCustodia(custodia);
        Gasto gasto = new Gasto(torneo, gastoId);
        gasto.setTipo(TipoGasto.HONORARIO_ARBITRAL);
        gasto.setMovimiento(deposito);
        return gasto;
    }
}
