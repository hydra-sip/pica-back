package com.hydra.pica.plataforma_pica.partido.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.hydra.pica.plataforma_pica.partido.domain.Partido;
import com.hydra.pica.plataforma_pica.partido.repository.JuegaRepository;
import com.hydra.pica.plataforma_pica.partido.repository.ObjecionRepository;
import com.hydra.pica.plataforma_pica.partido.repository.PartidoRepository;
import com.hydra.pica.plataforma_pica.torneo.domain.EstadoTorneo;
import com.hydra.pica.plataforma_pica.torneo.domain.PermisoArbitro;
import com.hydra.pica.plataforma_pica.torneo.repository.TorneoRepository;
import com.hydra.pica.plataforma_pica.torneo.service.Arbitraje;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/** Quién puede laudar una objeción (HU-304): el organizador o un árbitro aceptado con permiso para resolverlas. */
@ExtendWith(MockitoExtension.class)
class PartidoServiceTest {

    private static final Long ORGANIZADOR = 9L;
    private static final Long ARBITRO = 7L;

    @Mock private Partidos partidos;
    @Mock private PartidoRepository partidoRepository;
    @Mock private JuegaRepository juegaRepository;
    @Mock private TorneoRepository torneoRepository;
    @Mock private ObjecionRepository objecionRepository;
    @Mock private Arbitraje arbitraje;

    @InjectMocks private PartidoService partidoService;

    private Partido partido;

    @BeforeEach
    void enCurso() {
        partido = Entidades.partido(10L, Entidades.torneo(1L, Entidades.usuario(ORGANIZADOR, "org"),
                EstadoTorneo.EN_CURSO), 1, 1);
    }

    @Test
    void elOrganizadorPuedeResolver() {
        boolean puede = partidoService.puedeResolver(partido, ORGANIZADOR);

        assertThat(puede).isTrue();
        verifyNoInteractions(arbitraje);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void unArbitroPuedeResolverSoloConElPermiso(boolean conPermiso) {
        when(arbitraje.puedeArbitrar(1L, ARBITRO, PermisoArbitro.RESOLVER_OBJECIONES)).thenReturn(conPermiso);

        boolean puede = partidoService.puedeResolver(partido, ARBITRO);

        assertThat(puede).isEqualTo(conPermiso);
    }

    @Test
    void sinSesionNadiePuedeResolver() {
        boolean puede = partidoService.puedeResolver(partido, null);

        assertThat(puede).isFalse();
        verifyNoInteractions(arbitraje);
    }
}
