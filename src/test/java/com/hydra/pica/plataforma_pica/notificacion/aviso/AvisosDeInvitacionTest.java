package com.hydra.pica.plataforma_pica.notificacion.aviso;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.hydra.pica.plataforma_pica.equipo.domain.Equipo;
import com.hydra.pica.plataforma_pica.equipo.repository.NominaRepository;
import com.hydra.pica.plataforma_pica.inscripcion.domain.Inscripcion;
import com.hydra.pica.plataforma_pica.inscripcion.event.InvitacionRespondida;
import com.hydra.pica.plataforma_pica.inscripcion.event.JugadoresInvitados;
import com.hydra.pica.plataforma_pica.inscripcion.repository.InscripcionRepository;
import com.hydra.pica.plataforma_pica.notificacion.domain.TipoNotificacion;
import com.hydra.pica.plataforma_pica.notificacion.service.NotificacionService;
import com.hydra.pica.plataforma_pica.user.domain.Usuario;
import com.hydra.pica.plataforma_pica.user.repository.UsuarioRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;

/** La invitación a una nómina: al invitado, para que responda, y al capitán, con la respuesta. */
@ExtendWith(MockitoExtension.class)
class AvisosDeInvitacionTest {

    @Mock private InscripcionRepository inscripcionRepository;
    @Mock private UsuarioRepository usuarioRepository;
    @Mock private NominaRepository nominaRepository;
    @Mock private NotificacionService notificacionService;
    @Mock private PlatformTransactionManager transacciones;

    private AvisosDeInvitacion avisos;
    private final Usuario capitan = Entidades.usuario(3L, "Ana");

    @BeforeEach
    void borradorDeLosHalcones() {
        avisos = new AvisosDeInvitacion(inscripcionRepository, usuarioRepository,
                new AvisosDePartido(nominaRepository, notificacionService), transacciones);
        Equipo equipo = new Equipo();
        ReflectionTestUtils.setField(equipo, "id", 4L);
        equipo.setNombre("Los Halcones");
        equipo.setCapitan(capitan);
        Inscripcion inscripcion = new Inscripcion();
        ReflectionTestUtils.setField(inscripcion, "id", 7L);
        inscripcion.setTorneo(Entidades.torneo(Entidades.usuario(9L, "org")));
        inscripcion.setEquipo(equipo);
        when(inscripcionRepository.findById(7L)).thenReturn(Optional.of(inscripcion));
    }

    @Test
    void cadaInvitadoRecibeElAvisoConElEnlaceALaInscripcion() {
        avisos.alInvitar(new JugadoresInvitados(7L, List.of(5L, 6L), false));

        String cuerpo = "Ana Test te sumó a la nómina del equipo Los Halcones para el torneo \"Copa Test\".\n\n"
                + "No jugás hasta que aceptes: entrá a la inscripción para aceptar o rechazar.";
        Map<String, Object> datos = Map.of("inscripcionId", 7L, "torneoId", 1L, "equipo", "Los Halcones",
                "reemplazo", false);
        for (Long invitado : List.of(5L, 6L)) {
            verify(notificacionService).notificar(invitado, TipoNotificacion.INVITACION_NOMINA,
                    "Te invitaron a jugar en Los Halcones", cuerpo, "/inscripciones/7", datos);
        }
        verifyNoMoreInteractions(notificacionService);
    }

    @Test
    void unReemplazoSeLeProponeAlQueEntra() {
        avisos.alInvitar(new JugadoresInvitados(7L, List.of(5L), true));

        verify(notificacionService).notificar(5L, TipoNotificacion.INVITACION_NOMINA, "Te proponen entrar a Los Halcones",
                "Ana Test te propone entrar al equipo Los Halcones en lugar de otro jugador para el torneo \"Copa Test\"."
                        + "\n\nNo jugás hasta que aceptes: entrá a la inscripción para aceptar o rechazar.",
                "/inscripciones/7",
                Map.of("inscripcionId", 7L, "torneoId", 1L, "equipo", "Los Halcones", "reemplazo", true));
    }

    @Test
    void alCapitanLeLlegaQuienRechazo() {
        when(usuarioRepository.findById(5L)).thenReturn(Optional.of(Entidades.usuario(5L, "Beto")));

        avisos.alResponder(new InvitacionRespondida(7L, 5L, false, false));

        verify(notificacionService).notificar(3L, TipoNotificacion.INVITACION_RESPONDIDA,
                "Beto Test rechazó jugar en Los Halcones",
                "Beto Test rechazó la invitación y salió de la nómina de Los Halcones.", "/inscripciones/7",
                Map.of("inscripcionId", 7L, "torneoId", 1L, "equipo", "Los Halcones", "usuarioId", 5L,
                        "aceptada", false, "reemplazo", false));
    }
}
