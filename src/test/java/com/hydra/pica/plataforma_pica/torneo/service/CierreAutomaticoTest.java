package com.hydra.pica.plataforma_pica.torneo.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import com.hydra.pica.plataforma_pica.torneo.repository.TorneoRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;

/** La tarea que cierra las inscripciones vencidas (HU-206, PICA-213): cada torneo por separado. */
@ExtendWith(MockitoExtension.class)
class CierreAutomaticoTest {

    private static final Instant AHORA = Instant.parse("2026-12-01T12:00:00Z");

    @Mock private InscripcionTorneoService inscripcionTorneoService;
    @Mock private TorneoRepository torneoRepository;
    @Spy private Clock clock = Clock.fixed(AHORA, ZoneOffset.UTC);

    @InjectMocks private CierreAutomatico cierreAutomatico;

    @Test
    void siFallaConUnTorneoIgualCierraLosDemas() {
        when(torneoRepository.conInscripcionVencida(AHORA)).thenReturn(List.of(1L, 2L));
        when(inscripcionTorneoService.cerrarSiVencio(1L, AHORA)).thenThrow(new IllegalStateException("falla de prueba"));
        when(inscripcionTorneoService.cerrarSiVencio(2L, AHORA)).thenReturn(true);

        int cerradas = cierreAutomatico.cerrarVencidas();

        assertThat(cerradas).isEqualTo(1);
    }

    @Test
    void cuentaSoloLasQueCerroNoLasCanceladas() {
        when(torneoRepository.conInscripcionVencida(AHORA)).thenReturn(List.of(1L, 2L));
        when(inscripcionTorneoService.cerrarSiVencio(1L, AHORA)).thenReturn(false);
        when(inscripcionTorneoService.cerrarSiVencio(2L, AHORA)).thenReturn(true);

        int cerradas = cierreAutomatico.cerrarVencidas();

        assertThat(cerradas).isEqualTo(1);
    }
}
