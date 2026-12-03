package com.hydra.pica.plataforma_pica.notificacion.aviso;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.hydra.pica.plataforma_pica.equipo.repository.NominaRepository;
import com.hydra.pica.plataforma_pica.inscripcion.domain.Inscripcion;
import com.hydra.pica.plataforma_pica.notificacion.domain.TipoNotificacion;
import com.hydra.pica.plataforma_pica.notificacion.service.NotificacionService;
import com.hydra.pica.plataforma_pica.partido.domain.EstadoPartido;
import com.hydra.pica.plataforma_pica.partido.domain.Juega;
import com.hydra.pica.plataforma_pica.partido.domain.Lado;
import com.hydra.pica.plataforma_pica.partido.domain.Partido;
import com.hydra.pica.plataforma_pica.partido.event.CheckinHecho;
import com.hydra.pica.plataforma_pica.partido.event.ResultadoConfirmado;
import com.hydra.pica.plataforma_pica.partido.repository.JuegaRepository;
import com.hydra.pica.plataforma_pica.partido.repository.PartidoRepository;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.PlatformTransactionManager;

/** Rival asignado e inicio del cruce (HU-808): un torneo de 4, ana y beto juegan la primera semifinal. */
@ExtendWith(MockitoExtension.class)
class AvisosDelCruceTest {

    @Mock private PartidoRepository partidoRepository;
    @Mock private JuegaRepository juegaRepository;
    @Mock private NominaRepository nominaRepository;
    @Mock private NotificacionService notificacionService;
    @Mock private PlatformTransactionManager transacciones;

    private AvisosDelCruce avisos;
    private Torneo torneo;
    private Partido semi;
    private Partido laFinal;
    private Inscripcion ana;
    private Inscripcion beto;

    @BeforeEach
    void cuatroJugadores() {
        avisos = new AvisosDelCruce(partidoRepository, juegaRepository,
                new AvisosDePartido(nominaRepository, notificacionService), transacciones);
        torneo = Entidades.torneo(Entidades.usuario(9L, "org"));
        semi = Entidades.partido(10L, torneo, 1, 1);
        laFinal = Entidades.partido(20L, torneo, 2, 1);
        ana = Entidades.inscripcion(101L, torneo, Entidades.usuario(1L, "ana"), Instant.EPOCH);
        beto = Entidades.inscripcion(102L, torneo, Entidades.usuario(2L, "beto"), Instant.EPOCH);
    }

    @Test
    void alAvanzarSeAvisaElRivalDeLaFinal() {
        Inscripcion carla = Entidades.inscripcion(103L, torneo, Entidades.usuario(3L, "carla"), Instant.EPOCH);
        alAvanzar(List.of(Entidades.lado(laFinal, ana, Lado.LOCAL), Entidades.lado(laFinal, carla, Lado.VISITANTE)));

        avisos.alConfirmarResultado(new ResultadoConfirmado(1L, 10L, 101L, false));

        Map<String, Object> datos = Map.of("ronda", "Final", "torneoId", 1L, "partidoId", 20L);
        verify(notificacionService).notificar(1L, TipoNotificacion.RIVAL_ASIGNADO, "Tu rival en Final: carla Test",
                "En Final de Copa Test jugás contra carla Test. La fecha y la hora las define el organizador.",
                "/partidos/20", datos);
        verify(notificacionService).notificar(3L, TipoNotificacion.RIVAL_ASIGNADO, "Tu rival en Final: ana Test",
                "En Final de Copa Test jugás contra ana Test. La fecha y la hora las define el organizador.",
                "/partidos/20", datos);
        verifyNoMoreInteractions(notificacionService);
    }

    @Test
    void conLaFinalSinElOtroLadoTodaviaNoSeAvisa() {
        alAvanzar(List.of(Entidades.lado(laFinal, ana, Lado.LOCAL)));

        avisos.alConfirmarResultado(new ResultadoConfirmado(1L, 10L, 101L, false));

        verifyNoInteractions(notificacionService);
    }

    @Test
    void inicioDelCruceAvisaAAmbos() {
        semi.setEstado(EstadoPartido.EN_JUEGO);
        when(partidoRepository.findById(10L)).thenReturn(Optional.of(semi));
        when(juegaRepository.delPartido(10L))
                .thenReturn(List.of(Entidades.lado(semi, ana, Lado.LOCAL), Entidades.lado(semi, beto, Lado.VISITANTE)));
        when(partidoRepository.rondasDelTorneo(1L)).thenReturn(2);

        avisos.alHacerCheckin(new CheckinHecho(1L, 10L, 102L));

        Map<String, Object> datos = Map.of("ronda", "Semifinal", "torneoId", 1L, "partidoId", 10L);
        verify(notificacionService).notificar(1L, TipoNotificacion.CRUCE_INICIADO, "Empezó tu partido contra beto Test",
                "Los dos lados hicieron check-in: empezó Semifinal de Copa Test contra beto Test. Al terminar, el capitán"
                        + " carga el resultado.", "/partidos/10", datos);
        verify(notificacionService).notificar(2L, TipoNotificacion.CRUCE_INICIADO, "Empezó tu partido contra ana Test",
                "Los dos lados hicieron check-in: empezó Semifinal de Copa Test contra ana Test. Al terminar, el capitán"
                        + " carga el resultado.", "/partidos/10", datos);
        verifyNoMoreInteractions(notificacionService);
    }

    @ParameterizedTest
    @EnumSource(value = EstadoPartido.class, names = "EN_JUEGO", mode = EnumSource.Mode.EXCLUDE)
    void conElPrimerCheckinTodaviaNoEmpiezaElCruce(EstadoPartido estado) {
        semi.setEstado(estado);
        when(partidoRepository.findById(10L)).thenReturn(Optional.of(semi));

        avisos.alHacerCheckin(new CheckinHecho(1L, 10L, 101L));

        verifyNoInteractions(notificacionService);
    }

    private void alAvanzar(List<Juega> ladosDeLaFinal) {
        when(partidoRepository.findById(10L)).thenReturn(Optional.of(semi));
        when(partidoRepository.findByTorneoIdAndRondaAndPosicion(1L, 2, 1)).thenReturn(Optional.of(laFinal));
        when(juegaRepository.delPartido(20L)).thenReturn(ladosDeLaFinal);
        when(partidoRepository.rondasDelTorneo(1L)).thenReturn(2);
    }
}
