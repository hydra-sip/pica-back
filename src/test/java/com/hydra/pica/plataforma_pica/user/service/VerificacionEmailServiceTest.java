package com.hydra.pica.plataforma_pica.user.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.Optional;

import com.hydra.pica.plataforma_pica.common.email.EmailService;
import com.hydra.pica.plataforma_pica.common.error.ApiException;
import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import com.hydra.pica.plataforma_pica.user.domain.EstadoUsuario;
import com.hydra.pica.plataforma_pica.user.domain.Usuario;
import com.hydra.pica.plataforma_pica.user.event.UsuarioCreado;
import com.hydra.pica.plataforma_pica.user.repository.UsuarioRepository;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.mail.MailSendException;

/**
 * Las reglas de la verificación del email con el repositorio y el mail mockeados. El listener después del commit y
 * el canje del token de punta a punta están en {@code VerificacionEmailServiceIntegracionTest}.
 */
@ExtendWith(MockitoExtension.class)
class VerificacionEmailServiceTest {

    private static final Instant AHORA = Instant.parse("2026-11-20T15:00:00Z");
    private static final String TOKEN = "token-de-prueba";

    @Mock private UsuarioRepository usuarioRepository;
    @Mock private EmailService emailService;

    private VerificacionEmailService servicio;

    @BeforeEach
    void crearServicio() {
        servicio = new VerificacionEmailService(usuarioRepository, emailService, "http://localhost/verificar",
                Clock.fixed(AHORA, ZoneOffset.UTC));
    }

    // --- verificar ---------------------------------------------------------------

    @Test
    void conElTokenVigenteElUsuarioQuedaActivoYVerificado() {
        Usuario usuario = conToken(EstadoUsuario.PENDIENTE_VERIFICACION, AHORA.plus(Duration.ofHours(1)));

        servicio.verificar(TOKEN);

        assertThat(usuario.getEstado()).isEqualTo(EstadoUsuario.ACTIVO);
        assertThat(usuario.isEmailVerificado()).isTrue();
        verify(usuarioRepository).save(usuario);
    }

    @Test
    void tokenVencido() {
        conToken(EstadoUsuario.PENDIENTE_VERIFICACION, AHORA.minusSeconds(1));

        assertError(() -> servicio.verificar(TOKEN), CodigoError.TOKEN_EXPIRADO);
    }

    @Test
    void elTokenDeUnUsuarioQueYaEstaActivoYaFueUsado() {
        conToken(EstadoUsuario.ACTIVO, AHORA.plus(Duration.ofHours(1)));

        assertError(() -> servicio.verificar(TOKEN), CodigoError.TOKEN_USADO);
    }

    @Test
    void unTokenEnBlancoOQueNoEsDeNadieEsInvalido() {
        when(usuarioRepository.findByTokenVerificacionHash(sha256("otro"))).thenReturn(Optional.empty());

        assertError(() -> servicio.verificar("   "), CodigoError.TOKEN_INVALIDO);
        assertError(() -> servicio.verificar("otro"), CodigoError.TOKEN_INVALIDO);
    }

    // --- alta y reenvío ----------------------------------------------------------

    @Test
    void altaGoogleNoEmiteTokenNiEmail() {
        servicio.alCrearUsuario(new UsuarioCreado(1L, "juan.perez", "juan.perez@gmail.com", false));

        verifyNoInteractions(usuarioRepository, emailService);
    }

    @Test
    void usuarioActivoNoEmiteTokenAunqueElEventoRequieraVerificacion() {
        Usuario activo = usuario(EstadoUsuario.ACTIVO);
        when(usuarioRepository.findById(1L)).thenReturn(Optional.of(activo));

        servicio.alCrearUsuario(new UsuarioCreado(1L, "juan", "juan@example.com", true));

        assertThat(activo.getTokenVerificacionHash()).isNull();
        assertThat(activo.getTokenVerificacionExpiraEn()).isNull();
        verify(usuarioRepository, never()).saveAndFlush(activo);
        verifyNoInteractions(emailService);
    }

    @Test
    void elAutoregistroRecibeUnTokenQueVenceEn24HorasYElLink() {
        Usuario pendiente = usuario(EstadoUsuario.PENDIENTE_VERIFICACION);
        when(usuarioRepository.findById(1L)).thenReturn(Optional.of(pendiente));

        servicio.alCrearUsuario(new UsuarioCreado(1L, "juan", "juan@example.com", true));

        assertThat(pendiente.getTokenVerificacionHash()).hasSize(64);
        assertThat(pendiente.getTokenVerificacionExpiraEn()).isEqualTo(AHORA.plus(Duration.ofHours(24)));
        verify(usuarioRepository).saveAndFlush(pendiente);
        verify(emailService).enviarVerificacion(eq("juan@example.com"), startsWith("http://localhost/verificar?token="));
    }

    @Test
    void siFallaElMailDelReenvioNoSePropagaElError() {
        Usuario pendiente = usuario(EstadoUsuario.PENDIENTE_VERIFICACION);
        when(usuarioRepository.findByEmailIgnoreCase("juan@example.com")).thenReturn(Optional.of(pendiente));
        doThrow(new MailSendException("SMTP caído")).when(emailService).enviarVerificacion(anyString(), anyString());

        assertThatCode(() -> servicio.reenviar("juan@example.com")).doesNotThrowAnyException();
        assertThat(pendiente.getTokenVerificacionHash()).isNotNull();
    }

    // --- ayudas ------------------------------------------------------------------

    private Usuario conToken(EstadoUsuario estado, Instant expiraEn) {
        Usuario usuario = usuario(estado);
        usuario.setTokenVerificacionHash(sha256(TOKEN));
        usuario.setTokenVerificacionExpiraEn(expiraEn);
        when(usuarioRepository.findByTokenVerificacionHash(sha256(TOKEN))).thenReturn(Optional.of(usuario));
        return usuario;
    }

    private static Usuario usuario(EstadoUsuario estado) {
        Usuario usuario = new Usuario();
        usuario.setUsername("juan");
        usuario.setEmail("juan@example.com");
        usuario.setEstado(estado);
        usuario.setEmailVerificado(estado == EstadoUsuario.ACTIVO);
        return usuario;
    }

    private static String sha256(String texto) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(texto.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void assertError(ThrowingCallable llamada, CodigoError codigo) {
        assertThatThrownBy(llamada)
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(e.getCodigo()).isEqualTo(codigo);
                });
    }
}
