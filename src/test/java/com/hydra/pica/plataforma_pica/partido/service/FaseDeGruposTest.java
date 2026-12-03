package com.hydra.pica.plataforma_pica.partido.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;

import com.hydra.pica.plataforma_pica.control.repository.AuditoriaRepository;
import com.hydra.pica.plataforma_pica.inscripcion.repository.InscripcionRepository;
import com.hydra.pica.plataforma_pica.partido.domain.EstadoPartido;
import com.hydra.pica.plataforma_pica.partido.domain.FasePartido;
import com.hydra.pica.plataforma_pica.partido.domain.Grupo;
import com.hydra.pica.plataforma_pica.partido.domain.Juega;
import com.hydra.pica.plataforma_pica.partido.domain.Lado;
import com.hydra.pica.plataforma_pica.partido.domain.Partido;
import com.hydra.pica.plataforma_pica.partido.event.ResultadoConfirmado;
import com.hydra.pica.plataforma_pica.partido.repository.JuegaRepository;
import com.hydra.pica.plataforma_pica.partido.repository.PartidoRepository;
import com.hydra.pica.plataforma_pica.torneo.domain.EstadoTorneo;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;
import com.hydra.pica.plataforma_pica.torneo.repository.ArbitroDesignadoRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

/** La fase de grupos en marcha (CR-02): un partido de grupos suma a la tabla y no pasa a nadie a la llave. */
@ExtendWith(MockitoExtension.class)
class FaseDeGruposTest {

    @Mock private ApplicationEventPublisher eventos;
    @Mock private TablaGruposService tablaGruposService;
    @Mock private PartidoRepository partidoRepository;
    @Mock private JuegaRepository juegaRepository;
    @Mock private InscripcionRepository inscripcionRepository;
    @Mock private ArbitroDesignadoRepository arbitroDesignadoRepository;
    @Mock private AuditoriaRepository auditoriaRepository;

    @InjectMocks private FaseDeGrupos faseDeGrupos;

    private Torneo torneo;
    private Grupo grupoA;
    private Partido partido;

    @BeforeEach
    void conGrupos() {
        torneo = Entidades.torneo(1L, Entidades.usuario(9L, "org"), EstadoTorneo.EN_CURSO);
        grupoA = Entidades.grupo(3L, torneo, "A");
        partido = Entidades.partido(30L, torneo, 1, 1);
        partido.setFase(FasePartido.GRUPOS);
        partido.setGrupo(grupoA);
    }

    @Test
    void unEmpateDeGruposConfirmaElPartidoSinGanadorYSinTerminarElTorneo() {
        List<Juega> lados = List.of(
                Entidades.lado(partido, Entidades.inscripcion(101L, torneo, Entidades.usuario(1L, "ana")), Lado.LOCAL),
                Entidades.lado(partido, Entidades.inscripcion(102L, torneo, Entidades.usuario(2L, "beto")),
                        Lado.VISITANTE));
        lados.forEach(j -> j.setEsGanador(false));
        when(juegaRepository.existsByPartidoTorneoIdAndPartidoFase(1L, FasePartido.ELIMINACION)).thenReturn(true);

        faseDeGrupos.confirmar(partido, lados, EstadoPartido.CONFIRMADO);

        assertThat(partido.getEstado()).isEqualTo(EstadoPartido.CONFIRMADO);
        ArgumentCaptor<Object> publicado = ArgumentCaptor.forClass(Object.class);
        verify(eventos).publishEvent(publicado.capture());
        assertThat(publicado.getValue()).isEqualTo(new ResultadoConfirmado(1L, 30L, null, false));
    }

    @Test
    void conUnGrupoSinTerminarLaLlaveSigueVacia() {
        TablaGruposService.Datos datos = new TablaGruposService.Datos(List.of(grupoA), Map.of(),
                Map.of(3L, List.of(partido)), Map.of());
        when(juegaRepository.existsByPartidoTorneoIdAndPartidoFase(1L, FasePartido.ELIMINACION)).thenReturn(false);
        when(tablaGruposService.datos(torneo)).thenReturn(datos);

        faseDeGrupos.terminado(partido);

        verify(juegaRepository, never()).saveAll(anyList());
        verifyNoInteractions(eventos, auditoriaRepository, partidoRepository);
    }
}
