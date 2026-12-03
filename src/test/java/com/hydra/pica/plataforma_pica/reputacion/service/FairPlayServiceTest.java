package com.hydra.pica.plataforma_pica.reputacion.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.hydra.pica.plataforma_pica.common.error.ApiException;
import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import com.hydra.pica.plataforma_pica.control.domain.ClaveParametro;
import com.hydra.pica.plataforma_pica.control.service.ParametrosPlataforma;
import com.hydra.pica.plataforma_pica.equipo.domain.Equipo;
import com.hydra.pica.plataforma_pica.inscripcion.domain.Inscripcion;
import com.hydra.pica.plataforma_pica.inscripcion.repository.InscripcionRepository;
import com.hydra.pica.plataforma_pica.partido.repository.PartidoRepository;
import com.hydra.pica.plataforma_pica.reputacion.domain.EventoFairPlay;
import com.hydra.pica.plataforma_pica.reputacion.domain.FairPlay;
import com.hydra.pica.plataforma_pica.reputacion.domain.Gravedad;
import com.hydra.pica.plataforma_pica.reputacion.domain.TipoEventoFairPlay;
import com.hydra.pica.plataforma_pica.reputacion.dto.FairPlayDetalle;
import com.hydra.pica.plataforma_pica.reputacion.repository.EventoFairPlayRepository;
import com.hydra.pica.plataforma_pica.reputacion.repository.FairPlayRepository;
import com.hydra.pica.plataforma_pica.reputacion.repository.SancionRepository;
import com.hydra.pica.plataforma_pica.torneo.repository.TorneoRepository;
import com.hydra.pica.plataforma_pica.user.domain.Usuario;
import com.hydra.pica.plataforma_pica.user.repository.UsuarioRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * La fórmula del índice de fair play (HU-802) con los parámetros de V57: arranca en 100, un check-in suma 1 hasta 100,
 * una ausencia resta 10 y una sanción 5, 15 o 30, sin bajar de 0. El bloqueo de la fila y el historial contra la base
 * están en {@code FairPlayIntegracionTest}.
 */
@ExtendWith(MockitoExtension.class)
class FairPlayServiceTest {

    private static final Instant AHORA = Instant.parse("2026-11-20T15:00:00Z");
    private static final Long JUGADOR = 7L;
    private static final Long TORNEO = 1L;

    @Mock private FairPlayRepository fairPlayRepository;
    @Mock private EventoFairPlayRepository eventoRepository;
    @Mock private ParametrosPlataforma parametros;
    @Mock private TorneoRepository torneoRepository;
    @Mock private PartidoRepository partidoRepository;
    @Mock private SancionRepository sancionRepository;
    @Mock private UsuarioRepository usuarioRepository;
    @Mock private InscripcionRepository inscripcionRepository;

    private FairPlayService servicio;

    @BeforeEach
    void preparar() {
        servicio = new FairPlayService(fairPlayRepository, eventoRepository, parametros, torneoRepository,
                partidoRepository, sancionRepository, usuarioRepository, inscripcionRepository,
                Clock.fixed(AHORA, ZoneOffset.UTC));
    }

    // --- ver e índices -----------------------------------------------------------

    @ParameterizedTest(name = "inicial {0}")
    @ValueSource(ints = {100, 80})
    void unJugadorSinParticipacionesTieneElValorInicial(int inicial) {
        when(usuarioRepository.existsById(JUGADOR)).thenReturn(true);
        when(fairPlayRepository.findById(JUGADOR)).thenReturn(Optional.empty());
        when(parametros.puntos(ClaveParametro.FAIR_PLAY_INICIAL)).thenReturn(inicial);

        FairPlayDetalle indice = servicio.ver(JUGADOR);

        assertThat(indice.valor()).isEqualTo(inicial);
        assertThat(indice.actualizadoEn()).isNull();
        assertThat(indice.historial()).isEmpty();
    }

    @Test
    void elDeUnUsuarioQueNoExisteEs404() {
        when(usuarioRepository.existsById(999L)).thenReturn(false);

        assertThatThrownBy(() -> servicio.ver(999L))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.USUARIO_NO_ENCONTRADO);
                });
    }

    @Test
    void losIndicesDeVariosUsuariosConElInicialParaElQueNuncaSeMovio() {
        when(parametros.puntos(ClaveParametro.FAIR_PLAY_INICIAL)).thenReturn(100);
        when(fairPlayRepository.findByUsuarioIdIn(List.of(7L, 8L))).thenReturn(List.of(new FairPlay(7L, 90, AHORA)));

        Map<Long, Integer> indices = servicio.indices(List.of(7L, 8L));

        assertThat(indices).isEqualTo(Map.of(7L, 90, 8L, 100));
    }

    @Test
    void sinUsuariosNoHayIndicesNiConsulta() {
        Map<Long, Integer> indices = servicio.indices(List.of());

        assertThat(indices).isEmpty();
        verifyNoInteractions(fairPlayRepository);
    }

    // --- movimientos -------------------------------------------------------------

    @ParameterizedTest(name = "de {0} pasa a {1}")
    @CsvSource({"100, 100, 0", "90, 91, 1"})
    void unCheckinLoMantieneEnElMaximoYLoMejoraSiEstabaMasAbajo(int anterior, int nuevo, int delta) {
        indiceActual(anterior);
        when(parametros.puntos(ClaveParametro.FAIR_PLAY_MAXIMO)).thenReturn(100);
        when(parametros.puntos(ClaveParametro.FAIR_PLAY_CHECKIN)).thenReturn(1);

        EventoFairPlay evento = servicio.registrar(JUGADOR, TipoEventoFairPlay.CHECKIN, TORNEO, null, null, null);

        assertThat(evento.getDelta()).isEqualTo(delta);
        assertThat(evento.getValorResultante()).isEqualTo(nuevo);
        assertThat(evento.getCreadoEn()).isEqualTo(AHORA);
    }

    @Test
    void unaAusenciaSinAvisoLoBaja() {
        FairPlay indice = indiceActual(100);
        when(parametros.puntos(ClaveParametro.FAIR_PLAY_AUSENCIA)).thenReturn(10);

        EventoFairPlay evento = servicio.registrar(JUGADOR, TipoEventoFairPlay.AUSENCIA, TORNEO, null, null, null);

        assertThat(evento.getDelta()).isEqualTo(-10);
        assertThat(indice.getValor()).isEqualTo(90);
        assertThat(indice.getActualizadoEn()).isEqualTo(AHORA);
    }

    @ParameterizedTest(name = "{0} resta {1}")
    @CsvSource({"LEVE, FAIR_PLAY_SANCION_LEVE, 5", "MEDIA, FAIR_PLAY_SANCION_MEDIA, 20", "GRAVE, FAIR_PLAY_SANCION_GRAVE, 30"})
    void unaSancionLoBajaSegunLaGravedadConfigurada(Gravedad gravedad, ClaveParametro parametro, int resta) {
        indiceActual(100);
        when(parametros.puntos(parametro)).thenReturn(resta);

        EventoFairPlay evento = servicio.registrar(JUGADOR, TipoEventoFairPlay.SANCION, TORNEO, null, null, gravedad);

        assertThat(evento.getDelta()).isEqualTo(-resta);
        assertThat(evento.getValorResultante()).isEqualTo(100 - resta);
    }

    @Test
    void nuncaBajaDeCero() {
        indiceActual(40);
        when(parametros.puntos(ClaveParametro.FAIR_PLAY_AUSENCIA)).thenReturn(60);

        EventoFairPlay evento = servicio.registrar(JUGADOR, TipoEventoFairPlay.AUSENCIA, TORNEO, null, null, null);

        assertThat(evento.getValorResultante()).isZero();
        assertThat(evento.getDelta()).isEqualTo(-40);
    }

    @Test
    void unaSancionMueveElIndiceUnaSolaVez() {
        when(eventoRepository.existsBySancionId(55L)).thenReturn(true);

        servicio.registrarSancion(JUGADOR, TORNEO, 55L, Gravedad.GRAVE);

        verifyNoInteractions(fairPlayRepository);
        verify(eventoRepository, never()).save(any());
    }

    @Test
    void enUnEquipoElCheckinYLaAusenciaMuevenElDelCapitan() {
        Usuario capitan = new Usuario();
        ReflectionTestUtils.setField(capitan, "id", JUGADOR);
        Equipo equipo = new Equipo();
        equipo.setCapitan(capitan);
        Inscripcion deEquipo = new Inscripcion();
        deEquipo.setEquipo(equipo);
        when(inscripcionRepository.findById(40L)).thenReturn(Optional.of(deEquipo));
        FairPlay indiceDelCapitan = indiceActual(100);
        when(parametros.puntos(ClaveParametro.FAIR_PLAY_AUSENCIA)).thenReturn(10);

        servicio.registrarDeInscripcion(40L, TipoEventoFairPlay.AUSENCIA, TORNEO, null);

        assertThat(indiceDelCapitan.getValor()).isEqualTo(90);
    }

    // --- ayudas ------------------------------------------------------------------

    /** El índice que devuelve el bloqueo de la fila; el evento se guarda tal cual. */
    private FairPlay indiceActual(int valor) {
        FairPlay indice = new FairPlay(JUGADOR, valor, AHORA.minusSeconds(3600));
        when(parametros.puntos(ClaveParametro.FAIR_PLAY_INICIAL)).thenReturn(100);
        when(fairPlayRepository.bloquear(JUGADOR)).thenReturn(Optional.of(indice));
        when(eventoRepository.save(any(EventoFairPlay.class))).thenAnswer(inv -> inv.getArgument(0));
        return indice;
    }
}
