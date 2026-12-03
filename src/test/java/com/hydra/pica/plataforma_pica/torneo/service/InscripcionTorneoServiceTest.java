package com.hydra.pica.plataforma_pica.torneo.service;

import static com.hydra.pica.plataforma_pica.torneo.service.DatosDePrueba.error;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.Optional;
import com.hydra.pica.plataforma_pica.common.error.ApiException;
import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import com.hydra.pica.plataforma_pica.equipo.repository.NominaRepository;
import com.hydra.pica.plataforma_pica.inscripcion.domain.EstadoInscripcion;
import com.hydra.pica.plataforma_pica.inscripcion.domain.MotivoCierre;
import com.hydra.pica.plataforma_pica.inscripcion.repository.InscripcionRepository;
import com.hydra.pica.plataforma_pica.inscripcion.service.CierreInscripcion;
import com.hydra.pica.plataforma_pica.reputacion.service.CalificacionService;
import com.hydra.pica.plataforma_pica.reputacion.service.FairPlayService;
import com.hydra.pica.plataforma_pica.torneo.domain.EstadoTorneo;
import com.hydra.pica.plataforma_pica.torneo.domain.Formato;
import com.hydra.pica.plataforma_pica.torneo.domain.ReglasGrupos;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;
import com.hydra.pica.plataforma_pica.torneo.repository.ReprogramacionRepository;
import com.hydra.pica.plataforma_pica.torneo.repository.TorneoRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

/** El cierre de la inscripción (HU-206): a mano por el organizador o por la fecha, con el mínimo para jugar (PICA-447). */
@ExtendWith(MockitoExtension.class)
class InscripcionTorneoServiceTest {

    private static final Instant AHORA = Instant.parse("2026-12-01T12:00:00Z");
    private static final Long ORGANIZADOR_ID = 1L;
    private static final Long TORNEO_ID = 17L;

    @Mock private TorneosPropios torneosPropios;
    @Mock private CierreInscripcion cierreInscripcion;
    @Mock private InscripcionRepository inscripcionRepository;
    @Mock private NominaRepository nominaRepository;
    @Mock private TorneoRepository torneoRepository;
    @Mock private FairPlayService fairPlayService;
    @Mock private CalificacionService calificacionService;
    @Mock private CancelacionTorneoService cancelacionTorneoService;
    @Mock private ReprogramacionRepository reprogramacionRepository;

    @InjectMocks private InscripcionTorneoService inscripcionTorneoService;

    private final Torneo torneo = DatosDePrueba.torneo(TORNEO_ID, DatosDePrueba.usuario(ORGANIZADOR_ID, "org_cierre"),
            EstadoTorneo.INSCRIPCION_ABIERTA);

    // --- a mano -------------------------------------------------------------------------------------

    @ParameterizedTest
    @EnumSource(value = EstadoTorneo.class, names = "INSCRIPCION_ABIERTA", mode = EnumSource.Mode.EXCLUDE)
    void soloSeCierraLaInscripcionAbierta(EstadoTorneo estado) {
        torneo.setEstado(estado);
        when(torneosPropios.buscarBloqueado(ORGANIZADOR_ID, TORNEO_ID)).thenReturn(torneo);

        assertThatThrownBy(() -> inscripcionTorneoService.cerrar(ORGANIZADOR_ID, TORNEO_ID))
                .isInstanceOfSatisfying(ApiException.class,
                        error(HttpStatus.CONFLICT, CodigoError.INSCRIPCION_NO_ABIERTA));
        verify(cierreInscripcion, never()).cerrar(any(), any(), any());
    }

    @Test
    void conElPlazoDeUnaReprogramacionAbiertoNoSeCierraAMano() {
        when(torneosPropios.buscarBloqueado(ORGANIZADOR_ID, TORNEO_ID)).thenReturn(torneo);
        when(reprogramacionRepository.existsByTorneoIdAndPlazoProcesadoEnIsNull(TORNEO_ID)).thenReturn(true);

        assertThatThrownBy(() -> inscripcionTorneoService.cerrar(ORGANIZADOR_ID, TORNEO_ID))
                .isInstanceOfSatisfying(ApiException.class,
                        error(HttpStatus.CONFLICT, CodigoError.REPROGRAMACION_EN_CURSO));
    }

    @Test
    void conGruposPorDebajoDeGruposPorUnoMasQueLosQuePasanNoSeCierra() {
        // cupo 8 en grupos de 4: 2 grupos; pasan 2, así que hacen falta 2 × 3 = 6
        conGrupos();
        when(torneosPropios.buscarBloqueado(ORGANIZADOR_ID, TORNEO_ID)).thenReturn(torneo);
        when(inscripcionRepository.countByTorneoIdAndEstado(TORNEO_ID, EstadoInscripcion.CONFIRMADA)).thenReturn(5L);

        assertThatThrownBy(() -> inscripcionTorneoService.cerrar(ORGANIZADOR_ID, TORNEO_ID))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.PARTICIPANTES_INSUFICIENTES);
                    assertThat(e.getMessage()).contains("tiene 5 inscripciones confirmadas", "al menos 6", "faltan 1");
                });
    }

    @Test
    void conGruposEnElMinimoSeCierraAMano() {
        conGrupos();
        when(torneosPropios.buscarBloqueado(ORGANIZADOR_ID, TORNEO_ID)).thenReturn(torneo);
        when(inscripcionRepository.countByTorneoIdAndEstado(TORNEO_ID, EstadoInscripcion.CONFIRMADA)).thenReturn(6L);

        inscripcionTorneoService.cerrar(ORGANIZADOR_ID, TORNEO_ID);

        verify(cierreInscripcion).cerrar(torneo, MotivoCierre.MANUAL, ORGANIZADOR_ID);
    }

    // --- por la fecha ---------------------------------------------------------------------------------

    @Test
    void vencidaEnElMinimoSeCierraPorFechaAunqueQuedenLugares() {
        vencido(EstadoTorneo.INSCRIPCION_ABIERTA);
        when(inscripcionRepository.countByTorneoIdAndEstado(TORNEO_ID, EstadoInscripcion.CONFIRMADA)).thenReturn(2L);

        boolean cerrada = inscripcionTorneoService.cerrarSiVencio(TORNEO_ID, AHORA);

        assertThat(cerrada).isTrue();
        verify(cierreInscripcion).cerrar(torneo, MotivoCierre.FECHA, null);
    }

    @Test
    void vencidaPorDebajoDelMinimoSeCancelaEnVezDeCerrarse() {
        vencido(EstadoTorneo.INSCRIPCION_ABIERTA);
        when(inscripcionRepository.countByTorneoIdAndEstado(TORNEO_ID, EstadoInscripcion.CONFIRMADA)).thenReturn(1L);

        boolean cerrada = inscripcionTorneoService.cerrarSiVencio(TORNEO_ID, AHORA);

        assertThat(cerrada).isFalse();
        verify(cancelacionTorneoService).cancelarPorInscriptosInsuficientes(torneo, 1L, 2);
        verify(cierreInscripcion, never()).cerrar(any(), any(), any());
    }

    @Test
    void correrlaOtraVezNoVuelveACerrar() {
        vencido(EstadoTorneo.INSCRIPCION_CERRADA);

        boolean cerrada = inscripcionTorneoService.cerrarSiVencio(TORNEO_ID, AHORA);

        assertThat(cerrada).isFalse();
        verify(cierreInscripcion, never()).cerrar(any(), any(), any());
    }

    @Test
    void conElCierreTodaviaSinVencerNoSeCierra() {
        torneo.setCierreInscripcionEn(AHORA.plusSeconds(60));
        when(torneoRepository.buscarBloqueado(TORNEO_ID)).thenReturn(Optional.of(torneo));

        boolean cerrada = inscripcionTorneoService.cerrarSiVencio(TORNEO_ID, AHORA);

        assertThat(cerrada).isFalse();
        verify(cierreInscripcion, never()).cerrar(any(), any(), any());
    }

    private void conGrupos() {
        torneo.setFormato(Formato.GRUPOS_Y_ELIMINACION);
        torneo.setReglasGrupos(new ReglasGrupos(4, 2, 3, 1));
        torneo.setCupoMaximo(8);
    }

    /** Bloqueado, en ese estado y con el cierre un minuto antes de ahora. */
    private void vencido(EstadoTorneo estado) {
        torneo.setEstado(estado);
        torneo.setCierreInscripcionEn(AHORA.minusSeconds(60));
        when(torneoRepository.buscarBloqueado(TORNEO_ID)).thenReturn(Optional.of(torneo));
    }
}
