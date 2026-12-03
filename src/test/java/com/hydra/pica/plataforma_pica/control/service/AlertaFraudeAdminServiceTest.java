package com.hydra.pica.plataforma_pica.control.service;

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
import com.hydra.pica.plataforma_pica.common.error.ErrorCampo;
import com.hydra.pica.plataforma_pica.control.domain.AccionAuditoria;
import com.hydra.pica.plataforma_pica.control.domain.AlertaFraude;
import com.hydra.pica.plataforma_pica.control.domain.EntidadAuditoria;
import com.hydra.pica.plataforma_pica.control.domain.EstadoAlertaFraude;
import com.hydra.pica.plataforma_pica.control.domain.ReglaFraude;
import com.hydra.pica.plataforma_pica.control.dto.AlertaFraudeDetalle;
import com.hydra.pica.plataforma_pica.control.dto.RevisarAlertaFraudeRequest;
import com.hydra.pica.plataforma_pica.control.repository.AlertaFraudeRepository;
import com.hydra.pica.plataforma_pica.user.domain.Usuario;
import com.hydra.pica.plataforma_pica.user.repository.UsuarioRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * La revisión de una alerta de fraude (HU-705) por soporte. Los filtros del listado y el panel por HTTP están en
 * {@code AlertaFraudeIntegracionTest}.
 */
@ExtendWith(MockitoExtension.class)
class AlertaFraudeAdminServiceTest {

    private static final Instant AHORA = Instant.parse("2026-11-20T15:00:00Z");

    @Mock private AlertaFraudeRepository alertaFraudeRepository;
    @Mock private UsuarioRepository usuarioRepository;
    @Mock private AuditoriaService auditoriaService;

    private AlertaFraudeAdminService servicio;
    private Usuario soporte;

    @BeforeEach
    void preparar() {
        servicio = new AlertaFraudeAdminService(alertaFraudeRepository, usuarioRepository, auditoriaService,
                Clock.fixed(AHORA, ZoneOffset.UTC));
        soporte = usuario(9L, "soporte_fraude");
    }

    @Test
    void conUnaNotaLaAlertaQuedaRevisadaPorQuienLaRevisoYAuditada() {
        AlertaFraude alerta = alerta(EstadoAlertaFraude.PENDIENTE);
        when(usuarioRepository.findById(9L)).thenReturn(Optional.of(soporte));
        when(alertaFraudeRepository.buscarBloqueado(30L)).thenReturn(Optional.of(alerta));
        when(alertaFraudeRepository.saveAndFlush(alerta)).thenReturn(alerta);

        AlertaFraudeDetalle detalle = servicio.revisar(9L, 30L,
                new RevisarAlertaFraudeRequest("  Se revisó el historial del usuario  "));

        assertThat(detalle.estado()).isEqualTo(EstadoAlertaFraude.REVISADA);
        assertThat(detalle.nota()).isEqualTo("Se revisó el historial del usuario");
        assertThat(detalle.revisadaPor()).isEqualTo("soporte_fraude");
        assertThat(detalle.revisadaEn()).isEqualTo(AHORA);
        verify(auditoriaService).registrar(9L, AccionAuditoria.MODIFICACION, EntidadAuditoria.ALERTA_FRAUDE, "30",
                Map.of("regla", "COMPRA_MASIVA_RIFA", "usuarioId", 5L, "nota", "Se revisó el historial del usuario"));
    }

    @ParameterizedTest(name = "nota = \"{0}\"")
    @NullSource
    @ValueSource(strings = {"", "   "})
    void sinNotaEs400YNoTocaLaAlerta(String nota) {
        assertThatThrownBy(() -> servicio.revisar(9L, 30L, new RevisarAlertaFraudeRequest(nota)))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.VALIDACION);
                    assertThat(e.getPropiedades()).containsEntry("errores", List.of(new ErrorCampo("nota",
                            ErrorCampo.Codigo.REQUERIDO, "Indicá una nota de revisión")));
                });
        verifyNoInteractions(alertaFraudeRepository, auditoriaService);
    }

    @Test
    void unaNotaDeMasDeMilCaracteresEs400() {
        RevisarAlertaFraudeRequest larga = new RevisarAlertaFraudeRequest("x".repeat(1001));

        assertThatThrownBy(() -> servicio.revisar(9L, 30L, larga))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.VALIDACION);
                    assertThat(e.getPropiedades()).containsEntry("errores", List.of(new ErrorCampo("nota",
                            ErrorCampo.Codigo.LONGITUD, "Hasta 1000 caracteres")));
                });
    }

    @Test
    void unaAlertaYaRevisadaNoSeVuelveARevisar() {
        AlertaFraude alerta = alerta(EstadoAlertaFraude.REVISADA);
        when(usuarioRepository.findById(9L)).thenReturn(Optional.of(soporte));
        when(alertaFraudeRepository.buscarBloqueado(30L)).thenReturn(Optional.of(alerta));

        assertThatThrownBy(() -> servicio.revisar(9L, 30L, new RevisarAlertaFraudeRequest("Reintento")))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.ALERTA_FRAUDE_YA_REVISADA);
                });
        verify(alertaFraudeRepository, never()).saveAndFlush(any());
        verifyNoInteractions(auditoriaService);
    }

    @Test
    void unaAlertaQueNoExisteEs404() {
        when(usuarioRepository.findById(9L)).thenReturn(Optional.of(soporte));
        when(alertaFraudeRepository.buscarBloqueado(999L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> servicio.revisar(9L, 999L, new RevisarAlertaFraudeRequest("Nota")))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.ALERTA_FRAUDE_NO_ENCONTRADA);
                });
    }

    private static AlertaFraude alerta(EstadoAlertaFraude estado) {
        AlertaFraude alerta = new AlertaFraude();
        ReflectionTestUtils.setField(alerta, "id", 30L);
        alerta.setRegla(ReglaFraude.COMPRA_MASIVA_RIFA);
        alerta.setUsuario(usuario(5L, "part_fraude"));
        alerta.setEstado(estado);
        return alerta;
    }

    private static Usuario usuario(Long id, String username) {
        Usuario usuario = new Usuario();
        ReflectionTestUtils.setField(usuario, "id", id);
        usuario.setUsername(username);
        return usuario;
    }
}
