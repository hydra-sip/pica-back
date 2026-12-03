package com.hydra.pica.plataforma_pica.rifa.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import com.hydra.pica.plataforma_pica.rifa.repository.RifaRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * Las tareas que cierran la venta y sortean las rifas al llegar su fecha (HU-407, HU-504): cuentan lo que hicieron y
 * una rifa que falla no frena a las demás.
 */
@ExtendWith(MockitoExtension.class)
class TareasProgramadasRifaTest {

    private static final Instant AHORA = Instant.parse("2026-12-01T12:00:00Z");
    private static final Clock RELOJ = Clock.fixed(AHORA, ZoneOffset.UTC);

    @Mock private CierreVentaService cierreVentaService;
    @Mock private SorteoRifaService sorteoRifaService;
    @Mock private RifaRepository rifaRepository;

    @Test
    void elCierreCuentaLasQueCerroYSigueDespuesDeUnaQueFalla() {
        when(rifaRepository.conVentaVencida(AHORA)).thenReturn(List.of(1L, 2L, 3L));
        when(cierreVentaService.cerrarSiVencio(1L, AHORA)).thenThrow(new IllegalStateException("se cayó"));
        when(cierreVentaService.cerrarSiVencio(2L, AHORA)).thenReturn(true);
        when(cierreVentaService.cerrarSiVencio(3L, AHORA)).thenReturn(false);

        int cerradas = new CierreAutomaticoRifa(cierreVentaService, rifaRepository, RELOJ).cerrarVencidas();

        assertThat(cerradas).isEqualTo(1);
    }

    @Test
    void elCierreApagadoNoRevisa() {
        CierreAutomaticoRifa cierre = new CierreAutomaticoRifa(cierreVentaService, rifaRepository, RELOJ);
        ReflectionTestUtils.setField(cierre, "activo", false);

        cierre.programado();

        verifyNoInteractions(rifaRepository, cierreVentaService);
    }

    @Test
    void elSorteoCuentaLasQueSorteoYSigueDespuesDeUnaQueFalla() {
        when(rifaRepository.paraSortear(AHORA)).thenReturn(List.of(1L, 2L));
        when(sorteoRifaService.sortearSiLlegoLaFecha(1L, AHORA)).thenThrow(new IllegalStateException("sin drand"));
        when(sorteoRifaService.sortearSiLlegoLaFecha(2L, AHORA)).thenReturn(true);

        int sorteadas = new SorteoAutomaticoRifa(sorteoRifaService, rifaRepository, RELOJ).sortearLasQueLlegaron();

        assertThat(sorteadas).isEqualTo(1);
    }

    @Test
    void elSorteoApagadoNoRevisa() {
        SorteoAutomaticoRifa sorteo = new SorteoAutomaticoRifa(sorteoRifaService, rifaRepository, RELOJ);
        ReflectionTestUtils.setField(sorteo, "activo", false);

        sorteo.programado();

        verifyNoInteractions(rifaRepository, sorteoRifaService);
    }
}
