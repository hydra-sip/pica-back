package com.hydra.pica.plataforma_pica.partido.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.hydra.pica.plataforma_pica.control.domain.Auditoria;
import com.hydra.pica.plataforma_pica.control.repository.AuditoriaRepository;
import com.hydra.pica.plataforma_pica.inscripcion.domain.Inscripcion;
import com.hydra.pica.plataforma_pica.partido.domain.EstadoPartido;
import com.hydra.pica.plataforma_pica.partido.domain.FasePartido;
import com.hydra.pica.plataforma_pica.partido.domain.Juega;
import com.hydra.pica.plataforma_pica.partido.domain.Lado;
import com.hydra.pica.plataforma_pica.partido.domain.Partido;
import com.hydra.pica.plataforma_pica.partido.event.PaseDirecto;
import com.hydra.pica.plataforma_pica.partido.event.ResultadoConfirmado;
import com.hydra.pica.plataforma_pica.partido.repository.JuegaRepository;
import com.hydra.pica.plataforma_pica.partido.repository.PartidoRepository;
import com.hydra.pica.plataforma_pica.torneo.domain.EstadoTorneo;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;
import com.hydra.pica.plataforma_pica.torneo.event.TorneoEstadoCambiado;
import com.hydra.pica.plataforma_pica.torneo.repository.TorneoRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

/** El avance de la llave al cerrarse un partido (HU-301, HU-309): un torneo de 4, con semifinales y final. */
@ExtendWith(MockitoExtension.class)
class AvanceLlaveTest {

    @Mock private PartidoRepository partidoRepository;
    @Mock private JuegaRepository juegaRepository;
    @Mock private TorneoRepository torneoRepository;
    @Mock private AuditoriaRepository auditoriaRepository;
    @Mock private ApplicationEventPublisher eventos;
    @Mock private FaseDeGrupos faseDeGrupos;

    @InjectMocks private AvanceLlave avanceLlave;

    @Captor private ArgumentCaptor<Object> publicados;

    private Torneo torneo;
    private Partido semifinal;
    private Partido laFinal;
    private Inscripcion ana;
    private Inscripcion beto;

    @BeforeEach
    void cuatroJugadores() {
        torneo = Entidades.torneo(1L, Entidades.usuario(9L, "org"), EstadoTorneo.EN_CURSO);
        semifinal = Entidades.partido(10L, torneo, 1, 1);
        laFinal = Entidades.partido(20L, torneo, 2, 1);
        ana = Entidades.inscripcion(101L, torneo, Entidades.usuario(1L, "ana"));
        beto = Entidades.inscripcion(102L, torneo, Entidades.usuario(2L, "beto"));
    }

    @ParameterizedTest
    @EnumSource(value = EstadoPartido.class, names = {"CONFIRMADO", "CORREGIDO", "WALKOVER"})
    void elGanadorPasaAlPartidoSiguienteEnSuLadoYSubeLaVersion(EstadoPartido estado) {
        List<Juega> lados = List.of(ganador(semifinal, ana, Lado.LOCAL), perdedor(semifinal, beto, Lado.VISITANTE));
        when(partidoRepository.rondasDelTorneo(1L)).thenReturn(2);
        when(partidoRepository.findByTorneoIdAndRondaAndPosicion(1L, 2, 1)).thenReturn(Optional.of(laFinal));
        when(partidoRepository.findByTorneoIdAndRondaAndPosicion(1L, 1, 2))
                .thenReturn(Optional.of(Entidades.partido(11L, torneo, 1, 2)));
        when(juegaRepository.save(any(Juega.class))).thenAnswer(invocacion -> invocacion.getArgument(0));

        avanceLlave.confirmar(semifinal, lados, estado);

        ArgumentCaptor<Juega> llega = ArgumentCaptor.forClass(Juega.class);
        verify(juegaRepository).save(llega.capture());
        assertThat(llega.getValue()).extracting(j -> j.getId().getPartidoId(), j -> j.getId().getInscripcionId(),
                Juega::getLado).containsExactly(20L, 101L, Lado.LOCAL);
        assertThat(semifinal.getEstado()).isEqualTo(estado);
        verify(eventos).publishEvent(publicados.capture());
        assertThat(publicados.getAllValues()).containsExactly(new ResultadoConfirmado(1L, 10L, 101L, false));
        verify(torneoRepository).subirVersionBracket(1L);
    }

    @Test
    void enGruposUnaVictoriaNoAvanzaANingunLado() {
        semifinal.setFase(FasePartido.GRUPOS);
        List<Juega> lados = List.of(ganador(semifinal, ana, Lado.LOCAL), perdedor(semifinal, beto, Lado.VISITANTE));

        avanceLlave.confirmar(semifinal, lados, EstadoPartido.CONFIRMADO);

        verify(faseDeGrupos).confirmar(semifinal, lados, EstadoPartido.CONFIRMADO);
        verify(juegaRepository, never()).save(any(Juega.class));
    }

    @Test
    void alConfirmarseLaFinalCadaUnoQuedaConSuPuestoYLosEliminadosEnGruposSinPuesto() {
        Inscripcion carla = Entidades.inscripcion(103L, torneo, Entidades.usuario(3L, "carla"));
        Inscripcion dani = Entidades.inscripcion(104L, torneo, Entidades.usuario(4L, "dani"));
        Inscripcion eli = Entidades.inscripcion(105L, torneo, Entidades.usuario(5L, "eli"));
        Partido otraSemi = Entidades.partido(11L, torneo, 1, 2);
        Partido deGrupos = Entidades.partido(30L, torneo, 1, 1);
        deGrupos.setFase(FasePartido.GRUPOS);
        List<Juega> final_ = List.of(ganador(laFinal, ana, Lado.LOCAL), perdedor(laFinal, beto, Lado.VISITANTE));
        when(partidoRepository.rondasDelTorneo(1L)).thenReturn(2);
        when(torneoRepository.buscarBloqueado(1L)).thenReturn(Optional.of(torneo));
        when(juegaRepository.delTorneo(1L)).thenReturn(List.of(final_.get(0), final_.get(1),
                ganador(semifinal, ana, Lado.LOCAL), perdedor(semifinal, carla, Lado.VISITANTE),
                ganador(otraSemi, beto, Lado.LOCAL), perdedor(otraSemi, dani, Lado.VISITANTE),
                perdedor(deGrupos, eli, Lado.VISITANTE)));

        avanceLlave.confirmar(laFinal, final_, EstadoPartido.CONFIRMADO);

        assertThat(torneo.getEstado()).isEqualTo(EstadoTorneo.FINALIZADO);
        assertThat(List.of(ana, beto, carla, dani, eli)).extracting(Inscripcion::getPosicion)
                .containsExactly(1, 2, 3, 3, null);
        verify(eventos, times(2)).publishEvent(publicados.capture());
        assertThat(publicados.getAllValues()).containsExactly(
                new TorneoEstadoCambiado(1L, EstadoTorneo.EN_CURSO, EstadoTorneo.FINALIZADO),
                new ResultadoConfirmado(1L, 20L, 101L, true));
    }

    @Test
    void elPaseDirectoALaFinalDejaCampeonAlQueEsperabaYQuedaEnLaAuditoria() {
        Juega espera = Entidades.lado(laFinal, beto, Lado.VISITANTE);
        when(partidoRepository.buscarBloqueado(20L)).thenReturn(Optional.of(laFinal));
        when(partidoRepository.rondasDelTorneo(1L)).thenReturn(2);
        when(torneoRepository.buscarBloqueado(1L)).thenReturn(Optional.of(torneo));
        when(juegaRepository.delTorneo(1L)).thenReturn(List.of(espera));

        avanceLlave.paseDirecto(laFinal, espera);

        assertThat(espera.getEsGanador()).isTrue();
        assertThat(laFinal.getEstado()).isEqualTo(EstadoPartido.CONFIRMADO);
        assertThat(beto.getPosicion()).isEqualTo(1);
        ArgumentCaptor<Auditoria> auditoria = ArgumentCaptor.forClass(Auditoria.class);
        verify(auditoriaRepository).save(auditoria.capture());
        assertThat(auditoria.getValue().getDetalle())
                .isEqualTo(Map.of("resultado", "PASE_DIRECTO", "inscripcionId", 102L, "lado", "VISITANTE"));
        verify(eventos, times(3)).publishEvent(publicados.capture());
        assertThat(publicados.getAllValues()).containsExactly(new PaseDirecto(1L, 20L, 102L),
                new TorneoEstadoCambiado(1L, EstadoTorneo.EN_CURSO, EstadoTorneo.FINALIZADO),
                new ResultadoConfirmado(1L, 20L, 102L, true));
        verify(torneoRepository).subirVersionBracket(1L);
    }

    private static Juega ganador(Partido partido, Inscripcion inscripcion, Lado lado) {
        Juega juega = Entidades.lado(partido, inscripcion, lado);
        juega.setEsGanador(true);
        return juega;
    }

    private static Juega perdedor(Partido partido, Inscripcion inscripcion, Lado lado) {
        Juega juega = Entidades.lado(partido, inscripcion, lado);
        juega.setEsGanador(false);
        return juega;
    }
}
