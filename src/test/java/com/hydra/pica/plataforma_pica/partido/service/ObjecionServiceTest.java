package com.hydra.pica.plataforma_pica.partido.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Optional;

import com.hydra.pica.plataforma_pica.common.error.ApiException;
import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import com.hydra.pica.plataforma_pica.partido.domain.EstadoPartido;
import com.hydra.pica.plataforma_pica.partido.domain.Partido;
import com.hydra.pica.plataforma_pica.partido.repository.ObjecionRepository;
import com.hydra.pica.plataforma_pica.torneo.domain.EstadoTorneo;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;
import com.hydra.pica.plataforma_pica.torneo.repository.TorneoRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

/**
 * Quién ve las objeciones de un torneo y el comparativo de un partido (HU-303). Los colaboradores que estos casos no
 * tocan, Mockito los pasa en null al constructor.
 */
@ExtendWith(MockitoExtension.class)
class ObjecionServiceTest {

    private static final Long ORGANIZADOR = 9L;

    @Mock private Partidos partidos;
    @Mock private TorneoRepository torneoRepository;
    @Mock private ObjecionRepository objecionRepository;
    @Mock private PartidoService partidoService;

    @InjectMocks private ObjecionService objecionService;

    private Torneo torneo;
    private Partido partido;

    @BeforeEach
    void objetado() {
        torneo = Entidades.torneo(1L, Entidades.usuario(ORGANIZADOR, "org"), EstadoTorneo.EN_CURSO);
        partido = Entidades.partido(10L, torneo, 1, 1);
        partido.setEstado(EstadoPartido.OBJETADO);
    }

    @Test
    void unTorneoInexistenteOEliminadoNoTieneObjecionesAunqueNoSePuedaResolver() {
        when(torneoRepository.findByIdAndEliminadoEnIsNull(1L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> objecionService.delTorneo(99L, 1L))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.TORNEO_NO_ENCONTRADO);
                });
        verifyNoInteractions(partidoService);
    }

    @Test
    void unTorneoEnBorradorNoTieneObjecionesAunqueNoSePuedaResolver() {
        torneo.setEstado(EstadoTorneo.BORRADOR);
        when(torneoRepository.findByIdAndEliminadoEnIsNull(1L)).thenReturn(Optional.of(torneo));

        assertThatThrownBy(() -> objecionService.delTorneo(99L, 1L))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.TORNEO_NO_ENCONTRADO);
                });
        verifyNoInteractions(partidoService);
    }

    @Test
    void elComparativoLoVenLosMismosQueElListado() {
        when(partidos.buscar(10L)).thenReturn(partido);
        when(partidoService.puedeResolver(partido, 1L)).thenReturn(false);

        assertThatThrownBy(() -> objecionService.comparar(1L, 10L))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.SIN_PERMISO);
                });
        verifyNoInteractions(objecionRepository);
    }

    @Test
    void unPartidoSinObjecionNoTieneComparativo() {
        when(partidos.buscar(10L)).thenReturn(partido);
        when(partidoService.puedeResolver(partido, ORGANIZADOR)).thenReturn(true);
        when(objecionRepository.findById(10L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> objecionService.comparar(ORGANIZADOR, 10L))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.OBJECION_NO_ENCONTRADA);
                });
    }
}
