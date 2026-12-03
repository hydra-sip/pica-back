package com.hydra.pica.plataforma_pica.notificacion.aviso;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;

import com.hydra.pica.plataforma_pica.equipo.domain.Equipo;
import com.hydra.pica.plataforma_pica.equipo.repository.NominaRepository;
import com.hydra.pica.plataforma_pica.inscripcion.domain.Inscripcion;
import com.hydra.pica.plataforma_pica.notificacion.service.NotificacionService;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/** Lo común a los avisos de un partido (HU-808): a quiénes les llega y en qué hora. */
@ExtendWith(MockitoExtension.class)
class AvisosDePartidoTest {

    @Mock private NominaRepository nominaRepository;
    @Mock private NotificacionService notificacionService;

    @InjectMocks private AvisosDePartido avisos;

    private final Torneo torneo = Entidades.torneo(Entidades.usuario(9L, "org"));

    @Test
    void laFechaVaEnLaHoraDeArgentina() {
        assertThat(AvisosDePartido.diaYHora(Instant.parse("2031-03-10T21:00:00Z"))).isEqualTo("10/03 a las 18:00");
    }

    @Test
    void deUnaInscripcionIndividualLeLlegaAlJugador() {
        Inscripcion individual = Entidades.inscripcion(101L, torneo, Entidades.usuario(1L, "ana"), Instant.EPOCH);

        assertThat(avisos.integrantes(individual)).containsExactly(1L);
        verifyNoInteractions(nominaRepository);
    }

    @Test
    void deUnEquipoLeLlegaATodaLaNomina() {
        Equipo equipo = new Equipo();
        equipo.setNombre("Los Halcones");
        Inscripcion deEquipo = Entidades.inscripcion(201L, torneo, null, Instant.EPOCH);
        deEquipo.setEquipo(equipo);
        when(nominaRepository.jugadoresDe(201L))
                .thenReturn(List.of(Entidades.usuario(3L, "capitan"), Entidades.usuario(4L, "suplente")));

        assertThat(avisos.integrantes(deEquipo)).containsExactly(3L, 4L);
    }
}
