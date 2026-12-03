package com.hydra.pica.plataforma_pica.billetera.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import com.hydra.pica.plataforma_pica.billetera.repository.CustodiaRepository;
import com.hydra.pica.plataforma_pica.partido.event.ResultadoConfirmado;
import com.hydra.pica.plataforma_pica.rifa.repository.RifaRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.PlatformTransactionManager;

/** Qué liquida la tarea automática (HU-606) y que un evento que falla no frena a los demás. */
@ExtendWith(MockitoExtension.class)
class LiquidacionAutomaticaTest {

    private static final Instant AHORA = Instant.parse("2026-12-01T12:00:00Z");
    /** Ahora menos las 48 h del plazo de reclamo. */
    private static final Instant LIMITE_RIFAS = Instant.parse("2026-11-29T12:00:00Z");

    @Mock private LiquidacionService liquidacionService;
    @Mock private LiquidacionRifaService liquidacionRifaService;
    @Mock private CustodiaRepository custodiaRepository;
    @Mock private RifaRepository rifaRepository;

    @Test
    void alConfirmarseLaFinalSeLiquidaElTorneo() {
        liquidacion(true).alConfirmarResultado(new ResultadoConfirmado(3L, 20L, 9L, true));

        verify(liquidacionService).liquidarTorneo(3L);
    }

    @Test
    void unResultadoQueNoEsLaFinalNoLiquida() {
        liquidacion(true).alConfirmarResultado(new ResultadoConfirmado(3L, 20L, 9L, false));

        verifyNoInteractions(liquidacionService);
    }

    @Test
    void apagadaNoLiquidaNiAlConfirmarseLaFinalNiEnLaRevision() {
        LiquidacionAutomatica apagada = liquidacion(false);

        apagada.alConfirmarResultado(new ResultadoConfirmado(3L, 20L, 9L, true));
        apagada.programado();

        verifyNoInteractions(liquidacionService, liquidacionRifaService, custodiaRepository, rifaRepository);
    }

    @Test
    void laRevisionCuentaLosQueLiquidoYUnoQueFallaNoFrenaALosDemas() {
        when(custodiaRepository.torneosFinalizadosSinLiquidar()).thenReturn(List.of(3L, 4L));
        when(liquidacionService.liquidarTorneo(3L)).thenThrow(new IllegalStateException("no cuadra"));
        when(rifaRepository.paraLiquidar(LIMITE_RIFAS)).thenReturn(List.of(5L));

        int liquidados = liquidacion(true).liquidarPendientes();

        assertThat(liquidados).isEqualTo(2);
        verify(liquidacionService).liquidarTorneo(4L);
        verify(liquidacionRifaService).liquidarRifa(5L, AHORA);
    }

    private LiquidacionAutomatica liquidacion(boolean activa) {
        return new LiquidacionAutomatica(liquidacionService, liquidacionRifaService, custodiaRepository,
                rifaRepository, mock(PlatformTransactionManager.class), activa, Clock.fixed(AHORA, ZoneOffset.UTC));
    }
}
