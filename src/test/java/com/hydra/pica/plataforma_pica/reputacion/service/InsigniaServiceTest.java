package com.hydra.pica.plataforma_pica.reputacion.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import com.hydra.pica.plataforma_pica.equipo.repository.NominaRepository;
import com.hydra.pica.plataforma_pica.inscripcion.domain.EstadoInscripcion;
import com.hydra.pica.plataforma_pica.inscripcion.domain.Inscripcion;
import com.hydra.pica.plataforma_pica.inscripcion.repository.InscripcionRepository;
import com.hydra.pica.plataforma_pica.partido.repository.JuegaRepository;
import com.hydra.pica.plataforma_pica.reputacion.domain.CodigoInsignia;
import com.hydra.pica.plataforma_pica.reputacion.repository.InsigniaRepository;
import com.hydra.pica.plataforma_pica.reputacion.repository.RifasGanadasRepository;
import com.hydra.pica.plataforma_pica.reputacion.repository.UsuarioInsigniaRepository;
import com.hydra.pica.plataforma_pica.torneo.domain.EstadoTorneo;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;
import com.hydra.pica.plataforma_pica.torneo.repository.TorneoRepository;
import com.hydra.pica.plataforma_pica.user.domain.Usuario;
import com.hydra.pica.plataforma_pica.user.repository.UsuarioRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * Qué insignia se gana con cada hito (HU-804). El otorgamiento idempotente en SQL, las consultas de la racha y las
 * nóminas están en {@code InsigniasYLogrosIntegracionTest}.
 */
@ExtendWith(MockitoExtension.class)
class InsigniaServiceTest {

    private static final Instant AHORA = Instant.parse("2026-11-20T15:00:00Z");
    private static final Long TORNEO = 1L;
    private static final String DIEZ_CHECKINS = CodigoInsignia.DIEZ_CHECKINS_SEGUIDOS.name();

    @Mock private InsigniaRepository insigniaRepository;
    @Mock private UsuarioInsigniaRepository usuarioInsigniaRepository;
    @Mock private RifasGanadasRepository rifasGanadasRepository;
    @Mock private JuegaRepository juegaRepository;
    @Mock private InscripcionRepository inscripcionRepository;
    @Mock private NominaRepository nominaRepository;
    @Mock private TorneoRepository torneoRepository;
    @Mock private UsuarioRepository usuarioRepository;

    private InsigniaService servicio;

    @BeforeEach
    void preparar() {
        servicio = new InsigniaService(insigniaRepository, usuarioInsigniaRepository, rifasGanadasRepository,
                juegaRepository, inscripcionRepository, nominaRepository, torneoRepository, usuarioRepository,
                Clock.fixed(AHORA, ZoneOffset.UTC));
    }

    @Test
    void otorgarEsIdempotenteEIgnoraNulos() {
        when(usuarioInsigniaRepository.otorgarSiNoTiene(7L, "PRIMER_PODIO", AHORA)).thenReturn(1, 0);

        boolean sinUsuario = servicio.otorgar(null, CodigoInsignia.PRIMER_PODIO);
        boolean sinCodigo = servicio.otorgar(7L, null);
        boolean primera = servicio.otorgar(7L, CodigoInsignia.PRIMER_PODIO);
        boolean segunda = servicio.otorgar(7L, CodigoInsignia.PRIMER_PODIO);

        assertThat(sinUsuario).isFalse();
        assertThat(sinCodigo).isFalse();
        assertThat(primera).isTrue();
        assertThat(segunda).isFalse();
    }

    // --- racha de check-ins ------------------------------------------------------

    @Test
    void diezCheckinsSeguidosOtorganLaInsignia() {
        inscripcionDe(7L);
        when(usuarioInsigniaRepository.rachaCheckinsRecientes(7L)).thenReturn(checkins(10));

        servicio.evaluarCheckin(40L);

        verify(usuarioInsigniaRepository).otorgarSiNoTiene(7L, DIEZ_CHECKINS, AHORA);
    }

    @Test
    void unaAusenciaCortaLaRacha() {
        inscripcionDe(7L);
        List<String> racha = Stream.of(checkins(3), List.of("AUSENCIA"), checkins(10)).flatMap(List::stream).toList();
        when(usuarioInsigniaRepository.rachaCheckinsRecientes(7L)).thenReturn(racha);

        servicio.evaluarCheckin(40L);

        verify(usuarioInsigniaRepository, never()).otorgarSiNoTiene(any(), anyString(), any());
    }

    @Test
    void nueveCheckinsNoAlcanzan() {
        inscripcionDe(7L);
        when(usuarioInsigniaRepository.rachaCheckinsRecientes(7L)).thenReturn(checkins(9));

        servicio.evaluarCheckin(40L);

        verify(usuarioInsigniaRepository, never()).otorgarSiNoTiene(any(), anyString(), any());
    }

    // --- torneo finalizado -------------------------------------------------------

    @Test
    void alFinalizarElPrimeroGanaYLosTresPrimerosSubenAlPodio() {
        torneo(EstadoTorneo.FINALIZADO);
        when(inscripcionRepository.findByTorneoIdAndEstadoInOrderByIdAsc(TORNEO, List.of(EstadoInscripcion.CONFIRMADA)))
                .thenReturn(List.of(confirmada(1L, 1), confirmada(2L, 3), confirmada(3L, 4), confirmada(4L, null)));

        servicio.evaluarTorneoFinalizado(TORNEO);

        verify(usuarioInsigniaRepository).otorgarSiNoTiene(1L, "PRIMER_TORNEO_GANADO", AHORA);
        verify(usuarioInsigniaRepository).otorgarSiNoTiene(1L, "PRIMER_PODIO", AHORA);
        verify(usuarioInsigniaRepository).otorgarSiNoTiene(2L, "PRIMER_PODIO", AHORA);
        verify(usuarioInsigniaRepository, never()).otorgarSiNoTiene(2L, "PRIMER_TORNEO_GANADO", AHORA);
        verify(usuarioInsigniaRepository, never()).otorgarSiNoTiene(eq(3L), anyString(), any());
        verify(usuarioInsigniaRepository, never()).otorgarSiNoTiene(eq(4L), anyString(), any());
    }

    @Test
    void unTorneoQueNoTerminoNoDaInsignias() {
        torneo(EstadoTorneo.EN_CURSO);

        servicio.evaluarTorneoFinalizado(TORNEO);

        verifyNoInteractions(usuarioInsigniaRepository, inscripcionRepository, juegaRepository);
    }

    // --- ayudas ------------------------------------------------------------------

    private void inscripcionDe(Long usuarioId) {
        when(inscripcionRepository.findById(40L)).thenReturn(Optional.of(confirmada(usuarioId, null)));
    }

    private void torneo(EstadoTorneo estado) {
        Torneo torneo = new Torneo();
        ReflectionTestUtils.setField(torneo, "id", TORNEO);
        torneo.setEstado(estado);
        when(torneoRepository.findByIdAndEliminadoEnIsNull(TORNEO)).thenReturn(Optional.of(torneo));
    }

    /** Una inscripción individual confirmada, con el puesto final que tuvo (null si no tiene). */
    private static Inscripcion confirmada(Long usuarioId, Integer posicion) {
        Usuario usuario = new Usuario();
        ReflectionTestUtils.setField(usuario, "id", usuarioId);
        Inscripcion inscripcion = new Inscripcion();
        inscripcion.setUsuario(usuario);
        inscripcion.setEstado(EstadoInscripcion.CONFIRMADA);
        inscripcion.setPosicion(posicion);
        return inscripcion;
    }

    private static List<String> checkins(int cantidad) {
        return Collections.nCopies(cantidad, "CHECKIN");
    }
}
