package com.hydra.pica.plataforma_pica.partido.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import com.hydra.pica.plataforma_pica.common.config.PartidoConfig.PartidoProperties;
import com.hydra.pica.plataforma_pica.common.error.ApiException;
import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import com.hydra.pica.plataforma_pica.control.repository.AuditoriaRepository;
import com.hydra.pica.plataforma_pica.inscripcion.domain.Inscripcion;
import com.hydra.pica.plataforma_pica.partido.domain.EstadoPartido;
import com.hydra.pica.plataforma_pica.partido.domain.Juega;
import com.hydra.pica.plataforma_pica.partido.domain.Lado;
import com.hydra.pica.plataforma_pica.partido.domain.Partido;
import com.hydra.pica.plataforma_pica.partido.dto.ObjecionRequest;
import com.hydra.pica.plataforma_pica.partido.repository.EvidenciaRepository;
import com.hydra.pica.plataforma_pica.partido.repository.JuegaRepository;
import com.hydra.pica.plataforma_pica.partido.repository.ObjecionRepository;
import com.hydra.pica.plataforma_pica.torneo.domain.EstadoTorneo;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;
import com.hydra.pica.plataforma_pica.torneo.repository.TorneoRepository;
import com.hydra.pica.plataforma_pica.user.repository.UsuarioRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;

/**
 * Aceptar u objetar un resultado cargado y confirmarlo al vencer el plazo (HU-301, HU-302): quién puede y cuándo. Lo
 * que pasa por el marcador queda en ResultadoServiceIntegracionTest.
 */
@ExtendWith(MockitoExtension.class)
class ResultadoServiceTest {

    private static final Instant AHORA = Instant.parse("2031-03-10T18:00:00Z");
    private static final Long LOCAL = 1L;
    private static final Long VISITANTE = 2L;

    @Mock private Partidos partidos;
    @Mock private PartidoService partidoService;
    @Mock private JuegaRepository juegaRepository;
    @Mock private TorneoRepository torneoRepository;
    @Mock private AuditoriaRepository auditoriaRepository;
    @Mock private UsuarioRepository usuarioRepository;
    @Mock private AvanceLlave avanceLlave;
    @Mock private ObjecionRepository objecionRepository;
    @Mock private EvidenciaRepository evidenciaRepository;
    @Mock private ApplicationEventPublisher eventos;

    private ResultadoService resultadoService;
    private Partido partido;
    private List<Juega> lados;

    /** El local cargó el resultado: el visitante tiene 15 minutos para aceptarlo u objetarlo. */
    @BeforeEach
    void cargadoPorElLocal() {
        resultadoService = new ResultadoService(partidos, partidoService, juegaRepository, torneoRepository,
                auditoriaRepository, usuarioRepository, new PartidoProperties(Duration.ofMinutes(15),
                Duration.ofMinutes(2)), avanceLlave, objecionRepository, evidenciaRepository, eventos,
                Clock.fixed(AHORA, ZoneOffset.UTC));
        Torneo torneo = Entidades.torneo(1L, Entidades.usuario(9L, "org"), EstadoTorneo.EN_CURSO);
        partido = Entidades.partido(10L, torneo, 1, 1);
        Inscripcion delLocal = Entidades.inscripcion(101L, torneo, Entidades.usuario(LOCAL, "local"));
        lados = List.of(Entidades.lado(partido, delLocal, Lado.LOCAL),
                Entidades.lado(partido, Entidades.inscripcion(102L, torneo, Entidades.usuario(VISITANTE, "visitante")),
                        Lado.VISITANTE));
        partido.setEstado(EstadoPartido.RESULTADO_CARGADO);
        partido.setResultadoCargadoPor(delLocal);
        partido.setObjecionVenceEn(AHORA.plus(Duration.ofMinutes(15)));
    }

    // --- aceptar ----------------------------------------------------------------

    @ParameterizedTest
    @EnumSource(value = EstadoPartido.class, names = {"PROGRAMADO", "OBJETADO", "CONFIRMADO", "WALKOVER"})
    void soloSeAceptaUnResultadoPendiente(EstadoPartido estado) {
        partido.setEstado(estado);
        conLados();

        assertThatThrownBy(() -> resultadoService.aceptar(VISITANTE, 10L))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.RESULTADO_NO_PENDIENTE);
                });
        verifyNoInteractions(avanceLlave);
    }

    @Test
    void loAceptaSoloElRival() {
        conLados();

        assertThatThrownBy(() -> resultadoService.aceptar(LOCAL, 10L))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.RESULTADO_PROPIO);
                });
    }

    // --- objetar ----------------------------------------------------------------

    @ParameterizedTest
    @EnumSource(value = EstadoPartido.class, names = {"PROGRAMADO", "OBJETADO", "WALKOVER"})
    void soloSeObjetaUnResultadoPendiente(EstadoPartido estado) {
        partido.setEstado(estado);
        conLados();

        assertThatThrownBy(() -> resultadoService.objetar(VISITANTE, 10L, objecion()))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.RESULTADO_NO_PENDIENTE);
                });
    }

    @Test
    void loObjetaSoloElRival() {
        conLados();

        assertThatThrownBy(() -> resultadoService.objetar(LOCAL, 10L, objecion()))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.RESULTADO_PROPIO);
                });
    }

    @Test
    void vencidoElPlazoYaNoSeObjeta() {
        partido.setObjecionVenceEn(AHORA);
        conLados();

        assertThatThrownBy(() -> resultadoService.objetar(VISITANTE, 10L, objecion()))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.PLAZO_OBJECION_VENCIDO);
                });
        verifyNoInteractions(objecionRepository);
    }

    // --- confirmar al vencer el plazo -------------------------------------------

    @Test
    void antesDeQueVenzaElPlazoNoSeConfirmaSolo() {
        when(partidos.buscarBloqueado(10L)).thenReturn(partido);

        boolean confirmado = resultadoService.confirmarSiVencio(10L, AHORA);

        assertThat(confirmado).isFalse();
        verifyNoInteractions(avanceLlave);
    }

    @Test
    void unaVezObjetadoNoSeConfirmaSoloAunqueVenzaElPlazo() {
        partido.setEstado(EstadoPartido.OBJETADO);
        partido.setObjecionVenceEn(AHORA.minusSeconds(1));
        when(partidos.buscarBloqueado(10L)).thenReturn(partido);

        boolean confirmado = resultadoService.confirmarSiVencio(10L, AHORA);

        assertThat(confirmado).isFalse();
        verifyNoInteractions(avanceLlave);
    }

    private void conLados() {
        when(partidos.buscarBloqueado(10L)).thenReturn(partido);
        when(juegaRepository.delPartido(10L)).thenReturn(lados);
    }

    private static ObjecionRequest objecion() {
        return new ObjecionRequest("Terminó 0-1", 0, 1, null, null);
    }
}
