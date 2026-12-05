package com.hydra.pica.plataforma_pica.reputacion.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.hydra.pica.plataforma_pica.common.error.ApiException;
import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import com.hydra.pica.plataforma_pica.control.service.AuditoriaService;
import com.hydra.pica.plataforma_pica.reputacion.dto.CalificacionRequest;
import com.hydra.pica.plataforma_pica.reputacion.dto.Reputacion;
import com.hydra.pica.plataforma_pica.reputacion.repository.CalificacionRepository;
import com.hydra.pica.plataforma_pica.reputacion.repository.CalificacionRepository.FilaReputacion;
import com.hydra.pica.plataforma_pica.reputacion.repository.SancionRepository;
import com.hydra.pica.plataforma_pica.torneo.domain.EstadoTorneo;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;
import com.hydra.pica.plataforma_pica.torneo.repository.TorneoRepository;
import com.hydra.pica.plataforma_pica.user.domain.Usuario;
import com.hydra.pica.plataforma_pica.user.repository.UsuarioRepository;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * Quién califica y cuándo (HU-805), y el puntaje por defecto. El promedio en SQL y la marca de no confiable en las
 * inscripciones están en {@code CalificacionIntegracionTest}.
 */
@ExtendWith(MockitoExtension.class)
class CalificacionServiceTest {

    private static final Long TORNEO = 1L;
    private static final Long ORGANIZADOR = 2L;
    private static final Long JUGADOR = 7L;

    @Mock private CalificacionRepository calificacionRepository;
    @Mock private SancionRepository sancionRepository;
    @Mock private TorneoRepository torneoRepository;
    @Mock private UsuarioRepository usuarioRepository;
    @Mock private AuditoriaService auditoriaService;

    private CalificacionService servicio;

    @BeforeEach
    void preparar() {
        servicio = new CalificacionService(calificacionRepository, sancionRepository, torneoRepository,
                usuarioRepository, auditoriaService, Clock.fixed(Instant.parse("2026-11-20T15:00:00Z"), ZoneOffset.UTC));
    }

    @Test
    void aUnJugadorQueNuncaParticipoIndicaError() {
        existe(torneo(EstadoTorneo.FINALIZADO));
        when(sancionRepository.inscripcionDelJugador(TORNEO, JUGADOR)).thenReturn(Optional.empty());

        assertError(() -> servicio.calificar(ORGANIZADOR, TORNEO, calificacion()), HttpStatus.CONFLICT,
                CodigoError.JUGADOR_NO_PARTICIPA);
        verify(calificacionRepository, never()).saveAndFlush(any());
    }

    @Test
    void dosVecesAlMismoJugadorEnElMismoTorneoIndicaError() {
        existe(torneo(EstadoTorneo.FINALIZADO));
        when(sancionRepository.inscripcionDelJugador(TORNEO, JUGADOR)).thenReturn(Optional.of(50L));
        when(calificacionRepository.existsByTorneoIdAndUsuarioId(TORNEO, JUGADOR)).thenReturn(true);

        assertError(() -> servicio.calificar(ORGANIZADOR, TORNEO, calificacion()), HttpStatus.CONFLICT,
                CodigoError.JUGADOR_YA_CALIFICADO);
        verify(calificacionRepository, never()).saveAndFlush(any());
        verifyNoInteractions(auditoriaService);
    }

    // PICA-540: doble clic; los dos pasan el chequeo y la base frena al segundo con su unique
    @Test
    void siLaBaseFrenaLaSegundaCalificacionEsUn409YNoUn500() {
        existe(torneo(EstadoTorneo.FINALIZADO));
        when(sancionRepository.inscripcionDelJugador(TORNEO, JUGADOR)).thenReturn(Optional.of(50L));
        when(calificacionRepository.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("dup",
                new ConstraintViolationException("dup", new SQLException(), "uk_calificacion_torneo_usuario")));

        assertError(() -> servicio.calificar(ORGANIZADOR, TORNEO, calificacion()), HttpStatus.CONFLICT,
                CodigoError.JUGADOR_YA_CALIFICADO);
        verifyNoInteractions(auditoriaService);
    }

    @Test
    void soloElOrganizadorCalificaYVeLosCalificables() {
        existe(torneo(EstadoTorneo.FINALIZADO));

        assertError(() -> servicio.calificar(JUGADOR, TORNEO, calificacion()), HttpStatus.FORBIDDEN,
                CodigoError.SIN_PERMISO);
        assertError(() -> servicio.calificables(JUGADOR, TORNEO), HttpStatus.FORBIDDEN, CodigoError.SIN_PERMISO);
        verifyNoInteractions(sancionRepository);
    }

    @ParameterizedTest
    @EnumSource(value = EstadoTorneo.class, names = {"INSCRIPCION_ABIERTA", "INSCRIPCION_CERRADA", "EN_CURSO"})
    void soloConElTorneoTerminado(EstadoTorneo estado) {
        existe(torneo(estado));

        assertError(() -> servicio.calificar(ORGANIZADOR, TORNEO, calificacion()), HttpStatus.CONFLICT,
                CodigoError.TORNEO_NO_TERMINADO);
        verifyNoInteractions(sancionRepository);
    }

    @Test
    void unBorradorNoExisteParaCalificar() {
        existe(torneo(EstadoTorneo.BORRADOR));

        assertError(() -> servicio.calificar(ORGANIZADOR, TORNEO, calificacion()), HttpStatus.NOT_FOUND,
                CodigoError.TORNEO_NO_ENCONTRADO);
    }

    // --- reputación --------------------------------------------------------------

    @Test
    void laReputacionEsElPromedioYSinCalificacionesLaDeArranque() {
        FilaReputacion fila = mock(FilaReputacion.class);
        when(fila.getUsuarioId()).thenReturn(7L);
        when(fila.getPromedio()).thenReturn(2.5);
        when(fila.getCantidad()).thenReturn(2L);
        when(calificacionRepository.reputaciones(List.of(7L, 8L))).thenReturn(List.of(fila));

        Map<Long, Reputacion> reputaciones = servicio.reputaciones(List.of(7L, 8L));

        assertThat(reputaciones).isEqualTo(Map.of(7L, new Reputacion(2.5, 2), 8L, Reputacion.SIN_CALIFICACIONES));
    }

    @Test
    void sinUsuariosNoSeConsultaNada() {
        Map<Long, Reputacion> reputaciones = servicio.reputaciones(List.of());
        Set<Long> noConfiables = servicio.noConfiables(List.of());

        assertThat(reputaciones).isEmpty();
        assertThat(noConfiables).isEmpty();
        verifyNoInteractions(calificacionRepository);
    }

    // --- ayudas ------------------------------------------------------------------

    private void existe(Torneo torneo) {
        when(torneoRepository.findByIdAndEliminadoEnIsNull(TORNEO)).thenReturn(Optional.of(torneo));
    }

    private static CalificacionRequest calificacion() {
        return new CalificacionRequest(JUGADOR, 4, null, false);
    }

    private static Torneo torneo(EstadoTorneo estado) {
        Usuario organizador = new Usuario();
        ReflectionTestUtils.setField(organizador, "id", ORGANIZADOR);
        Torneo torneo = new Torneo();
        ReflectionTestUtils.setField(torneo, "id", TORNEO);
        torneo.setOrganizador(organizador);
        torneo.setEstado(estado);
        return torneo;
    }

    private static void assertError(ThrowingCallable llamada, HttpStatus status, CodigoError codigo) {
        assertThatThrownBy(llamada)
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(status);
                    assertThat(e.getCodigo()).isEqualTo(codigo);
                });
    }
}
