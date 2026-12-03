package com.hydra.pica.plataforma_pica.reputacion.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import com.hydra.pica.plataforma_pica.common.error.ApiException;
import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import com.hydra.pica.plataforma_pica.reputacion.dto.FairPlayDetalle;
import com.hydra.pica.plataforma_pica.reputacion.dto.HistorialCompetitivo;
import com.hydra.pica.plataforma_pica.reputacion.dto.PerfilJugador;
import com.hydra.pica.plataforma_pica.user.domain.EstadoUsuario;
import com.hydra.pica.plataforma_pica.user.domain.Persona;
import com.hydra.pica.plataforma_pica.user.domain.Usuario;
import com.hydra.pica.plataforma_pica.user.repository.UsuarioRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * Qué usuarios tienen perfil público (HU-801) y cómo se arma. Las consultas del historial, los últimos torneos y los
 * logros están en {@code PerfilJugadorIntegracionTest} y en las de cada servicio.
 */
@ExtendWith(MockitoExtension.class)
class PerfilJugadorServiceTest {

    private static final Long JUGADOR = 7L;

    @Mock private UsuarioRepository usuarioRepository;
    @Mock private HistorialCompetitivoService historialService;
    @Mock private FairPlayService fairPlayService;
    @Mock private InsigniaService insigniaService;

    @InjectMocks
    private PerfilJugadorService servicio;

    @Test
    void unUsuarioQueNoExisteDa404() {
        when(usuarioRepository.findById(JUGADOR)).thenReturn(Optional.empty());

        assertNoEncontrado();
    }

    @Test
    @DisplayName("Un usuario dado de baja que quedó en la sesión tampoco tiene perfil: 404")
    void unUsuarioDadoDeBajaDa404() {
        Usuario baja = jugador(EstadoUsuario.ACTIVO);
        baja.setEliminadoEn(Instant.parse("2026-11-01T00:00:00Z"));
        when(usuarioRepository.findById(JUGADOR)).thenReturn(Optional.of(baja));

        assertNoEncontrado();
        verifyNoInteractions(fairPlayService, historialService, insigniaService);
    }

    @Test
    void unUsuarioBloqueadoSeMuestraIgual() {
        when(usuarioRepository.findById(JUGADOR)).thenReturn(Optional.of(jugador(EstadoUsuario.BLOQUEADO)));
        when(fairPlayService.ver(JUGADOR)).thenReturn(new FairPlayDetalle(JUGADOR, 85, null, List.of()));
        when(historialService.de(JUGADOR)).thenReturn(new HistorialCompetitivo(2, 1, 1, 1));

        PerfilJugador perfil = servicio.ver(JUGADOR);

        assertThat(perfil.id()).isEqualTo(JUGADOR);
        assertThat(perfil.username()).isEqualTo("jugador_bloqueado");
        assertThat(perfil.nombreCompleto()).isEqualTo("Juan Pérez");
        assertThat(perfil.avatar()).isNull();
        assertThat(perfil.fairPlay().valor()).isEqualTo(85);
        assertThat(perfil.historial()).isEqualTo(new HistorialCompetitivo(2, 1, 1, 1));
        assertThat(perfil.ultimosTorneos()).isEmpty();
    }

    private void assertNoEncontrado() {
        assertThatThrownBy(() -> servicio.ver(JUGADOR))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.USUARIO_NO_ENCONTRADO);
                });
    }

    private static Usuario jugador(EstadoUsuario estado) {
        Persona persona = new Persona();
        persona.setNombres("Juan");
        persona.setApellidos("Pérez");
        Usuario usuario = new Usuario();
        ReflectionTestUtils.setField(usuario, "id", JUGADOR);
        usuario.setUsername("jugador_bloqueado");
        usuario.setEstado(estado);
        usuario.setPersona(persona);
        return usuario;
    }
}
