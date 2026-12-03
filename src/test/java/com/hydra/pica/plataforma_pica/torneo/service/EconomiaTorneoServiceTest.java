package com.hydra.pica.plataforma_pica.torneo.service;

import static com.hydra.pica.plataforma_pica.torneo.service.DatosDePrueba.error;
import static com.hydra.pica.plataforma_pica.torneo.service.DatosDePrueba.errores;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import com.hydra.pica.plataforma_pica.billetera.domain.Movimiento;
import com.hydra.pica.plataforma_pica.common.error.ApiException;
import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import com.hydra.pica.plataforma_pica.common.error.ErrorCampo;
import com.hydra.pica.plataforma_pica.control.service.ParametrosPlataforma;
import com.hydra.pica.plataforma_pica.torneo.domain.EstadoPagoGasto;
import com.hydra.pica.plataforma_pica.torneo.domain.EstadoTorneo;
import com.hydra.pica.plataforma_pica.torneo.domain.Gasto;
import com.hydra.pica.plataforma_pica.torneo.domain.GastoId;
import com.hydra.pica.plataforma_pica.torneo.domain.TipoGasto;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;
import com.hydra.pica.plataforma_pica.torneo.dto.EconomiaTorneoRequest;
import com.hydra.pica.plataforma_pica.torneo.dto.GastoDetalle;
import com.hydra.pica.plataforma_pica.torneo.dto.GastoRequest;
import com.hydra.pica.plataforma_pica.torneo.dto.ResumenEconomico;
import com.hydra.pica.plataforma_pica.torneo.repository.GastoRepository;
import com.hydra.pica.plataforma_pica.torneo.repository.PremioRepository;
import com.hydra.pica.plataforma_pica.torneo.repository.TorneoRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.auditing.AuditingHandler;
import org.springframework.http.HttpStatus;

/** El paso 3 del asistente, el esquema económico (HU-601, PICA-203). */
@ExtendWith(MockitoExtension.class)
class EconomiaTorneoServiceTest {

    private static final Long ORGANIZADOR_ID = 1L;
    private static final Long TORNEO_ID = 17L;

    @Mock private TorneosPropios torneosPropios;
    @Mock private TorneoRepository torneoRepository;
    @Mock private PremioRepository premioRepository;
    @Mock private GastoRepository gastoRepository;
    @Mock private ParametrosPlataforma parametrosPlataforma;
    @Mock private AuditingHandler auditingHandler;

    @InjectMocks private EconomiaTorneoService economiaService;

    private final Torneo torneo = DatosDePrueba.torneo(TORNEO_ID, null, EstadoTorneo.BORRADOR);

    @Test
    void losPremiosNoPasanDeCien() {
        torneo.setCupoMaximo(16);
        when(torneosPropios.buscarEditable(ORGANIZADOR_ID, TORNEO_ID)).thenReturn(torneo);

        Throwable error = catchThrowable(() -> economiaService.actualizarEconomia(ORGANIZADOR_ID, TORNEO_ID,
                economia("20000", "60", "50")));

        assertThat(errores(error)).containsEntry("premios", ErrorCampo.Codigo.PREMIOS_INVALIDOS);
    }

    @Test
    void hayAlMenosUnInscriptoPorPuestoConPremio() {
        torneo.setCupoMaximo(2);
        when(torneosPropios.buscarEditable(ORGANIZADOR_ID, TORNEO_ID)).thenReturn(torneo);

        Throwable error = catchThrowable(() -> economiaService.actualizarEconomia(ORGANIZADOR_ID, TORNEO_ID,
                economia("20000", "50", "30", "20")));

        assertThat(errores(error)).containsEntry("premios", ErrorCampo.Codigo.PREMIOS_INVALIDOS);
    }

    @Test
    void unGastoQueNoEsDelTorneoNoExiste() {
        when(torneosPropios.buscarEditable(ORGANIZADOR_ID, TORNEO_ID)).thenReturn(torneo);
        when(gastoRepository.findById(new GastoId(TORNEO_ID, 9))).thenReturn(Optional.empty());

        assertThatThrownBy(() -> economiaService.modificarGasto(ORGANIZADOR_ID, TORNEO_ID, 9, gasto("Alquiler", null)))
                .isInstanceOfSatisfying(ApiException.class, error(HttpStatus.NOT_FOUND, CodigoError.GASTO_NO_ENCONTRADO));
    }

    @ParameterizedTest
    @CsvSource({"HONORARIO_ARBITRAL, HONORARIO_ARBITRAL", ", OTRO"})
    void elGastoNuevoTomaElNumeroSiguienteYGuardaSiEsUnHonorario(TipoGasto tipo, TipoGasto esperado) {
        when(torneosPropios.buscarEditable(ORGANIZADOR_ID, TORNEO_ID)).thenReturn(torneo);
        when(gastoRepository.ultimoNumero(TORNEO_ID)).thenReturn(2);
        when(gastoRepository.save(any(Gasto.class))).thenAnswer(i -> i.getArgument(0));

        GastoDetalle nuevo = economiaService.agregarGasto(ORGANIZADOR_ID, TORNEO_ID, gasto(" Segundo árbitro ", tipo));

        assertThat(nuevo.gastoId()).isEqualTo(3);
        assertThat(nuevo.descripcion()).isEqualTo("Segundo árbitro");
        assertThat(nuevo.tipo()).isEqualTo(esperado);
        assertThat(nuevo.estadoPago()).isEqualTo(EstadoPagoGasto.PENDIENTE);
    }

    @Test
    void unHonorarioDepositadoNoSeModifica() {
        when(torneosPropios.buscarEditable(ORGANIZADOR_ID, TORNEO_ID)).thenReturn(torneo);
        when(gastoRepository.findById(new GastoId(TORNEO_ID, 2))).thenReturn(Optional.of(depositado()));

        assertThatThrownBy(() -> economiaService.modificarGasto(ORGANIZADOR_ID, TORNEO_ID, 2,
                gasto("Árbitro", TipoGasto.HONORARIO_ARBITRAL)))
                .isInstanceOfSatisfying(ApiException.class,
                        error(HttpStatus.CONFLICT, CodigoError.HONORARIO_YA_DEPOSITADO));
    }

    @Test
    void unHonorarioDepositadoNoSeBorra() {
        when(torneosPropios.buscarEditable(ORGANIZADOR_ID, TORNEO_ID)).thenReturn(torneo);
        when(gastoRepository.findById(new GastoId(TORNEO_ID, 2))).thenReturn(Optional.of(depositado()));

        assertThatThrownBy(() -> economiaService.eliminarGasto(ORGANIZADOR_ID, TORNEO_ID, 2))
                .isInstanceOfSatisfying(ApiException.class,
                        error(HttpStatus.CONFLICT, CodigoError.HONORARIO_YA_DEPOSITADO));
    }

    @Test
    void sinParteEconomicaElResumenVieneVacio() {
        torneo.setCupoMaximo(16);
        when(torneosPropios.buscarPropio(ORGANIZADOR_ID, TORNEO_ID)).thenReturn(torneo);
        when(gastoRepository.totalDelTorneo(TORNEO_ID)).thenReturn(BigDecimal.ZERO);
        when(premioRepository.findByTorneoIdOrderByIdPuestoAsc(TORNEO_ID)).thenReturn(List.of());
        when(parametrosPlataforma.gastosAdministrativos()).thenReturn(BigDecimal.TEN);

        ResumenEconomico resumen = economiaService.resumen(ORGANIZADOR_ID, TORNEO_ID);

        assertThat(resumen.participantes()).isEqualTo(16);
        assertThat(resumen.recaudacion()).isNull();
        assertThat(resumen.pozoNeto()).isNull();
        assertThat(resumen.gastos()).isEqualByComparingTo("0");
        assertThat(resumen.totalAPagar()).isNull();
        assertThat(resumen.premios()).isEmpty();
    }

    private Gasto depositado() {
        Gasto honorario = new Gasto(torneo, 2);
        honorario.setTipo(TipoGasto.HONORARIO_ARBITRAL);
        honorario.setMovimiento(new Movimiento());
        return honorario;
    }

    private static EconomiaTorneoRequest economia(String valor, String... premios) {
        return new EconomiaTorneoRequest(new BigDecimal(valor), Arrays.stream(premios).map(BigDecimal::new).toList());
    }

    private static GastoRequest gasto(String descripcion, TipoGasto tipo) {
        return new GastoRequest(descripcion, new BigDecimal("2000"), tipo);
    }
}
