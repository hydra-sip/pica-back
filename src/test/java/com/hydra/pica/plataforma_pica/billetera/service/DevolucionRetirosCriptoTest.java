package com.hydra.pica.plataforma_pica.billetera.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import com.hydra.pica.plataforma_pica.billetera.domain.EstadoRetiroCripto;
import com.hydra.pica.plataforma_pica.billetera.repository.RetiroCriptoRepository;
import com.hydra.pica.plataforma_pica.common.config.CriptoConfig.RetirosCriptoProperties;
import com.hydra.pica.plataforma_pica.common.error.ApiException;
import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

/** La devolución de los retiros a la wallet vencidos sin cobrar (HU-610): uno por uno, 5 minutos después de vencer. */
@ExtendWith(MockitoExtension.class)
class DevolucionRetirosCriptoTest {

    private static final Instant AHORA = Instant.parse("2026-12-01T12:00:00Z");
    private static final Instant LIMITE = Instant.parse("2026-12-01T11:55:00Z");

    @Mock private RetiroCriptoService retiroCriptoService;
    @Mock private RetiroCriptoRepository retiroCriptoRepository;

    @Test
    void siLaRedNoContestaElVencidoQuedaPendienteParaLaVueltaSiguiente() {
        when(retiroCriptoRepository.pendientesVencidosAntesDe(LIMITE)).thenReturn(List.of(6L, 8L));
        when(retiroCriptoService.devolverSiVencio(6L)).thenThrow(new ApiException(HttpStatus.SERVICE_UNAVAILABLE,
                CodigoError.RED_NO_DISPONIBLE, "sin red"));
        when(retiroCriptoService.devolverSiVencio(8L)).thenReturn(EstadoRetiroCripto.DEVUELTO);

        int devueltos = devolucion(true).resolverVencidos();

        assertThat(devueltos).isEqualTo(1);
    }

    @Test
    void unVencidoQueElContratoPagoNoCuentaComoDevuelto() {
        when(retiroCriptoRepository.pendientesVencidosAntesDe(LIMITE)).thenReturn(List.of(6L));
        when(retiroCriptoService.devolverSiVencio(6L)).thenReturn(EstadoRetiroCripto.COBRADO);

        assertThat(devolucion(true).resolverVencidos()).isZero();
    }

    @Test
    void sinRetirosHabilitadosLaRevisionNoHaceNada() {
        devolucion(false).programada();

        verifyNoInteractions(retiroCriptoRepository, retiroCriptoService);
    }

    private DevolucionRetirosCripto devolucion(boolean habilitados) {
        RetirosCriptoProperties retiros = new RetirosCriptoProperties(habilitados ? "0xca5a5" : "",
                habilitados ? "0xclave" : "", Duration.ofHours(1), Duration.ofMinutes(5));
        return new DevolucionRetirosCripto(retiroCriptoService, retiroCriptoRepository, retiros,
                Clock.fixed(AHORA, ZoneOffset.UTC));
    }
}
