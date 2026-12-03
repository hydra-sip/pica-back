package com.hydra.pica.plataforma_pica.partido.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;

import com.hydra.pica.plataforma_pica.common.error.ApiException;
import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import com.hydra.pica.plataforma_pica.partido.domain.EstadoPartido;
import com.hydra.pica.plataforma_pica.partido.domain.Partido;
import com.hydra.pica.plataforma_pica.partido.dto.LaudoRequest;
import com.hydra.pica.plataforma_pica.partido.repository.EvidenciaRepository;
import com.hydra.pica.plataforma_pica.partido.repository.JuegaRepository;
import com.hydra.pica.plataforma_pica.partido.repository.ObjecionRepository;
import com.hydra.pica.plataforma_pica.torneo.domain.EstadoTorneo;
import com.hydra.pica.plataforma_pica.user.repository.UsuarioRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

/**
 * Quién lauda y cuándo (HU-304), y el sello del laudo. Las reglas del marcador del laudo quedan en
 * ResultadoServiceIntegracionTest.
 */
@ExtendWith(MockitoExtension.class)
class LaudoServiceTest {

    private static final LaudoRequest LAUDO = new LaudoRequest(0, 1, null, null, "La planilla dice 0-1", 50L);

    @Mock private Partidos partidos;
    @Mock private PartidoService partidoService;
    @Mock private ResultadoService resultadoService;
    @Mock private JuegaRepository juegaRepository;
    @Mock private ObjecionRepository objecionRepository;
    @Mock private EvidenciaRepository evidenciaRepository;
    @Mock private UsuarioRepository usuarioRepository;
    @Mock private AvanceLlave avanceLlave;
    @Mock private Clock clock;

    @InjectMocks private LaudoService laudoService;

    private Partido partido;

    @BeforeEach
    void objetado() {
        partido = Entidades.partido(10L, Entidades.torneo(1L, Entidades.usuario(9L, "org"), EstadoTorneo.EN_CURSO),
                1, 1);
        partido.setEstado(EstadoPartido.OBJETADO);
    }

    @Test
    void sinSerOrganizadorNiArbitroConPermisoNoSeLauda() {
        when(partidos.buscarBloqueado(10L)).thenReturn(partido);
        when(partidoService.puedeResolver(partido, 1L)).thenReturn(false);

        assertThatThrownBy(() -> laudoService.laudar(1L, 10L, LAUDO))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.SIN_PERMISO);
                });
        verifyNoInteractions(avanceLlave, objecionRepository);
    }

    @ParameterizedTest
    @EnumSource(value = EstadoPartido.class, names = "OBJETADO", mode = EnumSource.Mode.EXCLUDE)
    void unPartidoQueNoEstaObjetadoNoSeLauda(EstadoPartido estado) {
        partido.setEstado(estado);
        when(partidos.buscarBloqueado(10L)).thenReturn(partido);
        when(partidoService.puedeResolver(partido, 9L)).thenReturn(true);

        assertThatThrownBy(() -> laudoService.laudar(9L, 10L, LAUDO))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.PARTIDO_NO_OBJETADO);
                });
        verifyNoInteractions(avanceLlave, objecionRepository);
    }

    /** El front lo recalcula igual para mostrarlo antes de confirmar: los penales que no hay van vacíos. */
    @Test
    void elSelloEsElSha256DelPartidoElMarcadorLaEvidenciaYLaJustificacion() {
        String sinPenales = LaudoService.sello(10L, 0, 1, null, null, "abc123", "La planilla dice 0-1");
        String conPenales = LaudoService.sello(10L, 1, 1, 4, 3, "abc123", "La planilla dice 0-1");

        assertThat(sinPenales).isEqualTo("b4534cdc3555f3daf1d78f12b06905d5e437f503760c4acadc540a27535757cb");
        assertThat(conPenales).isEqualTo("941f291d54adfe0a02e2377de56abbaffabc49bddb77de308cfa844130a9ce27");
    }
}
