package com.hydra.pica.plataforma_pica.partido.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import com.hydra.pica.plataforma_pica.common.error.ApiException;
import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import com.hydra.pica.plataforma_pica.inscripcion.domain.EstadoInscripcion;
import com.hydra.pica.plataforma_pica.inscripcion.repository.InscripcionRepository;
import com.hydra.pica.plataforma_pica.partido.repository.JuegaRepository;
import com.hydra.pica.plataforma_pica.partido.repository.PartidoRepository;
import com.hydra.pica.plataforma_pica.torneo.domain.ArbitroDesignado;
import com.hydra.pica.plataforma_pica.torneo.domain.EstadoTorneo;
import com.hydra.pica.plataforma_pica.torneo.domain.Formato;
import com.hydra.pica.plataforma_pica.torneo.domain.PermisoArbitro;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;
import com.hydra.pica.plataforma_pica.torneo.repository.ArbitroDesignadoRepository;
import com.hydra.pica.plataforma_pica.torneo.repository.TorneoRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

/**
 * Cuándo se genera, se regenera y se ve el bracket (HU-207). Los colaboradores que estos casos no tocan, Mockito los
 * pasa en null al constructor.
 */
@ExtendWith(MockitoExtension.class)
class BracketServiceTest {

    private static final Long ORGANIZADOR = 9L;

    @Mock private TorneoRepository torneoRepository;
    @Mock private InscripcionRepository inscripcionRepository;
    @Mock private ArbitroDesignadoRepository arbitroDesignadoRepository;
    @Mock private JuegaRepository juegaRepository;
    @Mock private PartidoRepository partidoRepository;

    @InjectMocks private BracketService bracketService;

    private Torneo torneo;

    @BeforeEach
    void conLaInscripcionCerrada() {
        torneo = Entidades.torneo(1L, Entidades.usuario(ORGANIZADOR, "org"), EstadoTorneo.INSCRIPCION_CERRADA);
    }

    // --- generar ----------------------------------------------------------------

    @ParameterizedTest
    @EnumSource(value = EstadoTorneo.class, names = "INSCRIPCION_CERRADA", mode = EnumSource.Mode.EXCLUDE)
    void conLaInscripcionAbiertaNoSeGenera(EstadoTorneo estado) {
        torneo.setEstado(estado);
        when(torneoRepository.buscarBloqueado(1L)).thenReturn(Optional.of(torneo));

        assertThatThrownBy(() -> bracketService.generar(ORGANIZADOR, 1L))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.INSCRIPCION_NO_CERRADA);
                });
    }

    @Test
    void unaSegundaVezNoSeGenera() {
        torneo.setSemillaBracket("ab12");
        when(torneoRepository.buscarBloqueado(1L)).thenReturn(Optional.of(torneo));

        assertThatThrownBy(() -> bracketService.generar(ORGANIZADOR, 1L))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.BRACKET_YA_GENERADO);
                });
    }

    @Test
    void elDeOtroOrganizadorNoExiste() {
        when(torneoRepository.buscarBloqueado(1L)).thenReturn(Optional.of(torneo));

        assertThatThrownBy(() -> bracketService.generar(8L, 1L))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.TORNEO_NO_ENCONTRADO);
                });
    }

    @Test
    void unTorneoDadoDeBajaNoExiste() {
        torneo.setEliminadoEn(Instant.parse("2031-03-01T00:00:00Z"));
        when(torneoRepository.buscarBloqueado(1L)).thenReturn(Optional.of(torneo));

        assertThatThrownBy(() -> bracketService.generar(ORGANIZADOR, 1L))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.TORNEO_NO_ENCONTRADO);
                });
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void sinUnArbitroQueHayaAceptadoNoSeGenera(boolean rechazo) {
        ArbitroDesignado designado = new ArbitroDesignado(torneo, Entidades.usuario(7L, "juez"),
                Set.of(PermisoArbitro.CARGAR_RESULTADOS));
        if (rechazo) {
            designado.rechazar("No puedo esa fecha");
        }
        when(torneoRepository.buscarBloqueado(1L)).thenReturn(Optional.of(torneo));
        when(inscripcionRepository.idsPorTorneoYEstado(1L, EstadoInscripcion.CONFIRMADA))
                .thenReturn(List.of(101L, 102L, 103L, 104L));
        when(arbitroDesignadoRepository.delTorneo(1L)).thenReturn(List.of(designado));

        assertThatThrownBy(() -> bracketService.generar(ORGANIZADOR, 1L))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.SIN_ARBITROS);
                });
        assertThat(torneo.getEstado()).isEqualTo(EstadoTorneo.INSCRIPCION_CERRADA);
    }

    @Test
    void conGruposSinArbitrosQueHayanAceptadoNoEmpieza() {
        torneo.setFormato(Formato.GRUPOS_Y_ELIMINACION);
        when(torneoRepository.buscarBloqueado(1L)).thenReturn(Optional.of(torneo));
        when(arbitroDesignadoRepository.delTorneo(1L)).thenReturn(List.of());

        assertThatThrownBy(() -> bracketService.generar(ORGANIZADOR, 1L))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.SIN_ARBITROS);
                });
        assertThat(torneo.getEstado()).isEqualTo(EstadoTorneo.INSCRIPCION_CERRADA);
    }

    // --- regenerar --------------------------------------------------------------

    @Test
    void conActividadEnAlgunPartidoNoSeRegenera() {
        torneo.setEstado(EstadoTorneo.EN_CURSO);
        torneo.setSemillaBracket("ab12");
        when(torneoRepository.buscarBloqueado(1L)).thenReturn(Optional.of(torneo));
        when(partidoRepository.conActividad(1L)).thenReturn(true);

        assertThatThrownBy(() -> bracketService.regenerar(ORGANIZADOR, 1L))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.BRACKET_CON_RESULTADOS);
                });
        verify(juegaRepository, never()).borrarDelTorneo(1L);
    }

    @Test
    void elOrganizadorNoPuedeVolverASortearLosGrupos() {
        torneo.setEstado(EstadoTorneo.EN_CURSO);
        torneo.setFormato(Formato.GRUPOS_Y_ELIMINACION);
        torneo.setSemillaBracket("ab12");
        when(torneoRepository.buscarBloqueado(1L)).thenReturn(Optional.of(torneo));

        assertThatThrownBy(() -> bracketService.regenerar(ORGANIZADOR, 1L))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.GRUPOS_YA_SORTEADOS);
                });
        verifyNoInteractions(juegaRepository);
    }

    // --- ver --------------------------------------------------------------------

    @Test
    void elDeUnBorradorNoSeVe() {
        torneo.setEstado(EstadoTorneo.BORRADOR);
        when(torneoRepository.findByIdAndEliminadoEnIsNull(1L)).thenReturn(Optional.of(torneo));

        assertThatThrownBy(() -> bracketService.ver(1L))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.TORNEO_NO_ENCONTRADO);
                });
    }
}
