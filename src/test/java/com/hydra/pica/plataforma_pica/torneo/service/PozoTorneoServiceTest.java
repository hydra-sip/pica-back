package com.hydra.pica.plataforma_pica.torneo.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.List;

import com.hydra.pica.plataforma_pica.inscripcion.domain.EstadoInscripcion;
import com.hydra.pica.plataforma_pica.inscripcion.repository.InscripcionRepository;
import com.hydra.pica.plataforma_pica.rifa.repository.NumeroRepository;
import com.hydra.pica.plataforma_pica.rifa.repository.RifaRepository;
import com.hydra.pica.plataforma_pica.torneo.domain.EstadoTorneo;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;
import com.hydra.pica.plataforma_pica.torneo.repository.GastoRepository;
import com.hydra.pica.plataforma_pica.torneo.repository.TorneoRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * El pozo de ahora (PICA-543): cupo 16, inscripción de $1000 y $500 de gastos, sin rifa. Publicado, se calcula con las
 * inscripciones confirmadas; en borrador, con el cupo completo.
 */
@ExtendWith(MockitoExtension.class)
class PozoTorneoServiceTest {

    @Mock private TorneoRepository torneoRepository;
    @Mock private GastoRepository gastoRepository;
    @Mock private RifaRepository rifaRepository;
    @Mock private NumeroRepository numeroRepository;
    @Mock private InscripcionRepository inscripcionRepository;

    @InjectMocks private PozoTorneoService pozoTorneoService;

    private Torneo torneo;

    @BeforeEach
    void conCupoDe16() {
        torneo = new Torneo();
        ReflectionTestUtils.setField(torneo, "id", 1L);
        torneo.setEstado(EstadoTorneo.INSCRIPCION_ABIERTA);
        torneo.setCupoMaximo(16);
        torneo.setValorInscripcion(new BigDecimal("1000"));
        when(gastoRepository.totalDelTorneo(1L)).thenReturn(new BigDecimal("500"));
        when(rifaRepository.findByTorneoIdAndEliminadoEnIsNull(1L)).thenReturn(List.of());
    }

    @Test
    void conCincoConfirmadasEsLoCobradoMenosLosGastos() {
        when(inscripcionRepository.countByTorneoIdAndEstado(1L, EstadoInscripcion.CONFIRMADA)).thenReturn(5L);

        assertThat(pozoTorneoService.calcularPozo(torneo)).isEqualByComparingTo("4500");
    }

    @Test
    void siLosGastosSuperanLoCobradoQuedaEnCero() {
        when(inscripcionRepository.countByTorneoIdAndEstado(1L, EstadoInscripcion.CONFIRMADA)).thenReturn(0L);

        assertThat(pozoTorneoService.calcularPozo(torneo)).isEqualByComparingTo("0");
    }

    @Test
    void enBorradorSeEstimaConElCupoCompleto() {
        torneo.setEstado(EstadoTorneo.BORRADOR);

        assertThat(pozoTorneoService.calcularPozo(torneo)).isEqualByComparingTo("15500");
        verifyNoInteractions(inscripcionRepository);
    }
}
