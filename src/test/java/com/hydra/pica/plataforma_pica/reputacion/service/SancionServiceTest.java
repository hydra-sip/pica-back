package com.hydra.pica.plataforma_pica.reputacion.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import com.hydra.pica.plataforma_pica.common.error.ApiException;
import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import com.hydra.pica.plataforma_pica.common.error.ErrorCampo;
import com.hydra.pica.plataforma_pica.control.service.AuditoriaService;
import com.hydra.pica.plataforma_pica.partido.repository.PartidoRepository;
import com.hydra.pica.plataforma_pica.reputacion.domain.Gravedad;
import com.hydra.pica.plataforma_pica.reputacion.dto.SancionRequest;
import com.hydra.pica.plataforma_pica.reputacion.repository.SancionRepository;
import com.hydra.pica.plataforma_pica.torneo.domain.EstadoTorneo;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;
import com.hydra.pica.plataforma_pica.torneo.repository.TorneoRepository;
import com.hydra.pica.plataforma_pica.torneo.service.Arbitraje;
import com.hydra.pica.plataforma_pica.user.domain.Usuario;
import com.hydra.pica.plataforma_pica.user.repository.UsuarioRepository;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * Quién puede sancionar y a quién (HU-803). Las consultas de participación, los sancionables y los listados están en
 * {@code SancionIntegracionTest}.
 */
@ExtendWith(MockitoExtension.class)
class SancionServiceTest {

    private static final Long TORNEO = 1L;
    private static final Long ORGANIZADOR = 2L;
    private static final Long ARBITRO = 3L;
    private static final Long JUGADOR = 7L;

    @Mock private SancionRepository sancionRepository;
    @Mock private TorneoRepository torneoRepository;
    @Mock private PartidoRepository partidoRepository;
    @Mock private UsuarioRepository usuarioRepository;
    @Mock private Arbitraje arbitraje;
    @Mock private AuditoriaService auditoriaService;
    @Mock private ApplicationEventPublisher eventos;

    private SancionService servicio;

    @BeforeEach
    void preparar() {
        servicio = new SancionService(sancionRepository, torneoRepository, partidoRepository, usuarioRepository,
                arbitraje, auditoriaService, eventos, Clock.fixed(Instant.parse("2026-11-20T15:00:00Z"), ZoneOffset.UTC));
    }

    @Test
    void sinMotivoIndicaError() {
        SancionRequest sinMotivo = new SancionRequest(JUGADOR, null, Gravedad.LEVE, "  ");

        assertThatThrownBy(() -> servicio.aplicar(ORGANIZADOR, TORNEO, sinMotivo))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.VALIDACION);
                    assertThat(e.getPropiedades()).containsEntry("errores",
                            List.of(new ErrorCampo("motivo", ErrorCampo.Codigo.REQUERIDO, "Falta el motivo")));
                });
        verifyNoInteractions(sancionRepository, auditoriaService, eventos);
    }

    @Test
    void enUnBorradorNoExisteElTorneo() {
        existe(torneo(EstadoTorneo.BORRADOR));

        assertError(() -> servicio.aplicar(ORGANIZADOR, TORNEO, sancion()), HttpStatus.NOT_FOUND,
                CodigoError.TORNEO_NO_ENCONTRADO);
    }

    @Test
    void quienNoOrganizaNiArbitraNoPuedeSancionar() {
        existe(torneo(EstadoTorneo.EN_CURSO));
        when(arbitraje.esArbitroAceptado(TORNEO, JUGADOR)).thenReturn(false);

        assertError(() -> servicio.aplicar(JUGADOR, TORNEO, sancion()), HttpStatus.FORBIDDEN, CodigoError.SIN_PERMISO);
        verifyNoInteractions(sancionRepository, auditoriaService, eventos);
    }

    @Test
    void aUnJugadorQueNoParticipaIndicaError() {
        existe(torneo(EstadoTorneo.EN_CURSO));
        when(sancionRepository.inscripcionDelJugador(TORNEO, JUGADOR)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> servicio.aplicar(ORGANIZADOR, TORNEO, sancion()))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.JUGADOR_NO_PARTICIPA);
                    assertThat(e.getPropiedades()).containsEntry("usuarioId", JUGADOR);
                });
        verifyNoInteractions(auditoriaService, eventos);
    }

    // --- quién puede sancionar ---------------------------------------------------

    @Test
    void elOrganizadorPuedeSancionar() {
        boolean puede = servicio.puedeSancionar(torneo(EstadoTorneo.EN_CURSO), ORGANIZADOR);

        assertThat(puede).isTrue();
        verifyNoInteractions(arbitraje);
    }

    @Test
    void unArbitroQueAceptoPuedeSancionar() {
        when(arbitraje.esArbitroAceptado(TORNEO, ARBITRO)).thenReturn(true);

        boolean puede = servicio.puedeSancionar(torneo(EstadoTorneo.EN_CURSO), ARBITRO);

        assertThat(puede).isTrue();
    }

    @Test
    void sinSesionNoSePuedeSancionar() {
        boolean puede = servicio.puedeSancionar(torneo(EstadoTorneo.EN_CURSO), null);

        assertThat(puede).isFalse();
    }

    // --- ayudas ------------------------------------------------------------------

    private void existe(Torneo torneo) {
        when(torneoRepository.findByIdAndEliminadoEnIsNull(TORNEO)).thenReturn(Optional.of(torneo));
    }

    private static SancionRequest sancion() {
        return new SancionRequest(JUGADOR, null, Gravedad.LEVE, "Insultó al árbitro");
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
