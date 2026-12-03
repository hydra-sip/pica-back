package com.hydra.pica.plataforma_pica.partido.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import com.hydra.pica.plataforma_pica.common.config.PartidoConfig.PartidoProperties;
import com.hydra.pica.plataforma_pica.partido.domain.EstadoPartido;
import com.hydra.pica.plataforma_pica.partido.domain.FasePartido;
import com.hydra.pica.plataforma_pica.partido.domain.Juega;
import com.hydra.pica.plataforma_pica.partido.domain.Lado;
import com.hydra.pica.plataforma_pica.partido.domain.Partido;
import com.hydra.pica.plataforma_pica.partido.event.AusenciaDeclarada;
import com.hydra.pica.plataforma_pica.partido.event.PartidoSinPresentes;
import com.hydra.pica.plataforma_pica.partido.repository.JuegaRepository;
import com.hydra.pica.plataforma_pica.torneo.domain.CriterioSinPresentes;
import com.hydra.pica.plataforma_pica.torneo.domain.EstadoTorneo;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;
import com.hydra.pica.plataforma_pica.torneo.repository.TorneoRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

/**
 * La ausencia al vencer la ventana de check-in (HU-309). El partido se juega a las 18:30 y la ventana va de 18:00 a
 * 18:20, con 2 minutos de tolerancia: a las 18:30 ya venció.
 */
@ExtendWith(MockitoExtension.class)
class AusenciaServiceTest {

    private static final Instant VENCIDA = Instant.parse("2031-03-10T18:30:00Z");

    @Mock private Partidos partidos;
    @Mock private JuegaRepository juegaRepository;
    @Mock private AvanceLlave avanceLlave;
    @Mock private FaseDeGrupos faseDeGrupos;
    @Mock private ResultadoService resultadoService;
    @Mock private TorneoRepository torneoRepository;
    @Mock private ApplicationEventPublisher eventos;

    @Captor private ArgumentCaptor<Map<String, Object>> detalle;
    @Captor private ArgumentCaptor<Object> publicados;

    private AusenciaService ausenciaService;
    private Torneo torneo;
    private Partido partido;
    private Juega local;
    private Juega visitante;

    @BeforeEach
    void conLaVentanaVencida() {
        ausenciaService = new AusenciaService(partidos, juegaRepository,
                new VentanasCheckin(new PartidoProperties(Duration.ofMinutes(15), Duration.ofMinutes(2))),
                avanceLlave, faseDeGrupos, resultadoService, torneoRepository, eventos);
        torneo = Entidades.torneo(1L, Entidades.usuario(9L, "org"), EstadoTorneo.EN_CURSO);
        torneo.setCheckinMinAntes(30);
        torneo.setCheckinDuracionMin(20);
        partido = Entidades.partido(10L, torneo, 1, 1);
        partido.setFechaProgramada(Instant.parse("2031-03-10T18:30:00Z"));
        local = Entidades.lado(partido, Entidades.inscripcion(101L, torneo, Entidades.usuario(1L, "local")),
                Lado.LOCAL);
        visitante = Entidades.lado(partido, Entidades.inscripcion(102L, torneo, Entidades.usuario(2L, "visitante")),
                Lado.VISITANTE);
    }

    // --- un solo presente -------------------------------------------------------

    @ParameterizedTest
    @EnumSource(value = FasePartido.class, names = {"ELIMINACION", "GRUPOS"})
    void conUnSoloPresenteElPartidoSeCierraPorWalkoverConElPresenteGanador(FasePartido fase) {
        partido.setFase(fase);
        local.setCheckinEn(Instant.parse("2031-03-10T18:05:00Z"));
        conLados();

        boolean resuelto = ausenciaService.declararSiVencio(10L, VENCIDA);

        assertThat(resuelto).isTrue();
        assertThat(List.of(local.getEsGanador(), visitante.getEsGanador())).containsExactly(true, false);
        verify(avanceLlave).confirmar(partido, List.of(local, visitante), EstadoPartido.WALKOVER);
    }

    @Test
    void elWalkoverQuedaEnLaAuditoriaHechoPorElSistemaConElLadoAusente() {
        local.setCheckinEn(Instant.parse("2031-03-10T18:05:00Z"));
        conLados();

        ausenciaService.declararSiVencio(10L, VENCIDA);

        verify(resultadoService).auditar(eq(partido), isNull(), detalle.capture());
        assertThat(detalle.getValue())
                .isEqualTo(Map.of("resultado", "WALKOVER", "inscripcionId", 102L, "lado", "VISITANTE"));
    }

    @Test
    void elAusenteDeUnWalkoverVaAlFairPlay() {
        visitante.setCheckinEn(Instant.parse("2031-03-10T18:05:00Z"));
        conLados();

        ausenciaService.declararSiVencio(10L, VENCIDA);

        verify(eventos).publishEvent(publicados.capture());
        assertThat(publicados.getAllValues()).containsExactly(new AusenciaDeclarada(1L, 10L, List.of(101L)));
    }

    // --- sin presentes ------------------------------------------------------------

    @Test
    void sinPresentesPorDefectoElPartidoQuedaSinFechaYSubeLaVersion() {
        conLados();

        boolean resuelto = ausenciaService.declararSiVencio(10L, VENCIDA);

        assertThat(resuelto).isTrue();
        assertThat(partido).extracting(Partido::getEstado, Partido::getFechaProgramada)
                .containsExactly(EstadoPartido.PROGRAMADO, null);
        assertThat(criterioAuditado()).isEqualTo("REPROGRAMAR");
        verify(torneoRepository).subirVersionBracket(1L);
        verifyNoInteractions(avanceLlave);
    }

    @Test
    void losDosSinPresentesVanAlFairPlay() {
        conLados();

        ausenciaService.declararSiVencio(10L, VENCIDA);

        verify(eventos, times(2)).publishEvent(publicados.capture());
        assertThat(publicados.getAllValues()).containsExactly(new PartidoSinPresentes(1L, 10L),
                new AusenciaDeclarada(1L, 10L, List.of(101L, 102L)));
    }

    @Test
    void enLaFinalNoSeDescalificaALosDosSinoQueSeReprograma() {
        torneo.setCheckinSinPresentes(CriterioSinPresentes.DESCALIFICAR_AMBOS);
        conLados();
        when(avanceLlave.esFinal(partido)).thenReturn(true);

        ausenciaService.declararSiVencio(10L, VENCIDA);

        assertThat(partido).extracting(Partido::getEstado, Partido::getFechaProgramada)
                .containsExactly(EstadoPartido.PROGRAMADO, null);
        assertThat(criterioAuditado()).isEqualTo("REPROGRAMAR");
    }

    @Test
    void siElPartidoHermanoYaTerminoSinGanadorSeReprograma() {
        torneo.setCheckinSinPresentes(CriterioSinPresentes.DESCALIFICAR_AMBOS);
        Partido hermano = Entidades.partido(11L, torneo, 1, 2);
        conLados();
        when(avanceLlave.hermano(partido)).thenReturn(hermano);
        when(avanceLlave.terminoSinGanador(hermano)).thenReturn(true);

        ausenciaService.declararSiVencio(10L, VENCIDA);

        assertThat(partido).extracting(Partido::getEstado, Partido::getFechaProgramada)
                .containsExactly(EstadoPartido.PROGRAMADO, null);
        assertThat(criterioAuditado()).isEqualTo("REPROGRAMAR");
    }

    @Test
    void elGanadorQueYaEsperabaPasaDirectoEnCuantoDescalificanALosDosDelOtroCruce() {
        torneo.setCheckinSinPresentes(CriterioSinPresentes.DESCALIFICAR_AMBOS);
        Partido hermano = Entidades.partido(11L, torneo, 1, 2);
        Partido laFinal = Entidades.partido(20L, torneo, 2, 1);
        Juega espera = Entidades.lado(laFinal,
                Entidades.inscripcion(103L, torneo, Entidades.usuario(3L, "campeon")), Lado.VISITANTE);
        conLados();
        when(avanceLlave.hermano(partido)).thenReturn(hermano);
        when(avanceLlave.siguiente(partido)).thenReturn(laFinal);
        when(juegaRepository.delPartido(20L)).thenReturn(List.of(espera));

        ausenciaService.declararSiVencio(10L, VENCIDA);

        assertThat(partido.getEstado()).isEqualTo(EstadoPartido.WALKOVER);
        assertThat(List.of(local.getEsGanador(), visitante.getEsGanador())).containsExactly(false, false);
        assertThat(criterioAuditado()).isEqualTo("DESCALIFICAR_AMBOS");
        verify(avanceLlave).paseDirecto(laFinal, espera);
    }

    @Test
    void enGruposSinPresentesYDescalificandoANingunoSuma() {
        torneo.setCheckinSinPresentes(CriterioSinPresentes.DESCALIFICAR_AMBOS);
        partido.setFase(FasePartido.GRUPOS);
        conLados();

        ausenciaService.declararSiVencio(10L, VENCIDA);

        assertThat(partido.getEstado()).isEqualTo(EstadoPartido.WALKOVER);
        assertThat(List.of(local.getEsGanador(), visitante.getEsGanador())).containsExactly(false, false);
        verify(faseDeGrupos).terminado(partido);
        verifyNoInteractions(avanceLlave);
    }

    // --- lo que no se resuelve ------------------------------------------------------

    @Test
    void conLaVentanaCerradaHaceMenosQueLaToleranciaNoHayAusencia() {
        conLados();

        boolean resuelto = ausenciaService.declararSiVencio(10L, Instant.parse("2031-03-10T18:21:00Z"));

        assertThat(resuelto).isFalse();
        assertThat(partido.getFechaProgramada()).isNotNull();
        verifyNoInteractions(eventos, avanceLlave);
    }

    @Test
    void sinFechaNoHayAusencia() {
        partido.setFechaProgramada(null);
        conLados();

        boolean resuelto = ausenciaService.declararSiVencio(10L, VENCIDA);

        assertThat(resuelto).isFalse();
        verifyNoInteractions(eventos, avanceLlave);
    }

    @Test
    void enUnTorneoSinCheckinConfiguradoNoHayAusencias() {
        torneo.setCheckinMinAntes(null);
        torneo.setCheckinDuracionMin(null);
        conLados();

        boolean resuelto = ausenciaService.declararSiVencio(10L, VENCIDA);

        assertThat(resuelto).isFalse();
        verifyNoInteractions(eventos, avanceLlave);
    }

    private void conLados() {
        when(partidos.buscarBloqueado(10L)).thenReturn(partido);
        when(juegaRepository.delPartido(10L)).thenReturn(List.of(local, visitante));
    }

    /** El criterio que quedó en la auditoría del partido sin presentes. */
    private Object criterioAuditado() {
        verify(resultadoService).auditar(eq(partido), isNull(), detalle.capture());
        return detalle.getValue().get("criterio");
    }
}
