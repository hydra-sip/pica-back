package com.hydra.pica.plataforma_pica.user.service;

import java.time.Clock;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import com.hydra.pica.plataforma_pica.common.config.SesionConfig.SesionProperties;
import com.hydra.pica.plataforma_pica.common.error.ApiException;
import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import com.hydra.pica.plataforma_pica.common.security.JwtService;
import com.hydra.pica.plataforma_pica.common.security.OAuthCodeStore;
import com.hydra.pica.plataforma_pica.control.service.BloqueoService;
import com.hydra.pica.plataforma_pica.user.domain.EstadoGeneral;
import com.hydra.pica.plataforma_pica.user.domain.EstadoUsuario;
import com.hydra.pica.plataforma_pica.user.domain.RefreshToken;
import com.hydra.pica.plataforma_pica.user.domain.Rol;
import com.hydra.pica.plataforma_pica.user.domain.Usuario;
import com.hydra.pica.plataforma_pica.user.domain.UsuarioRol;
import com.hydra.pica.plataforma_pica.user.dto.LoginRequest;
import com.hydra.pica.plataforma_pica.user.dto.TokenPair;
import com.hydra.pica.plataforma_pica.user.event.RolesDeUsuarioCambiados;
import com.hydra.pica.plataforma_pica.user.event.SesionesDeUsuarioInvalidadas;
import com.hydra.pica.plataforma_pica.user.repository.RefreshTokenRepository;
import com.hydra.pica.plataforma_pica.user.repository.UsuarioRepository;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

    @Mock private UsuarioRepository usuarioRepository;
    @Mock private RefreshTokenRepository refreshTokenRepository;
    @Mock private PasswordEncoder passwordEncoder;
    @Mock private JwtService jwtService;
    @Mock private PermisoService permisoService;
    @Mock private UsuarioService usuarioService;
    @Mock private OAuthCodeStore oAuthCodeStore;
    @Mock private BloqueoService bloqueoService;
    @Mock private IntentosLogin intentosLogin;

    private AuthService authService;
    private Usuario usuario;

    @BeforeEach
    void setUp() {
        authService = new AuthService(usuarioRepository, refreshTokenRepository, passwordEncoder, jwtService,
                permisoService, usuarioService, oAuthCodeStore, SesionProperties.porDefecto(), bloqueoService,
                intentosLogin, Clock.systemUTC());
        usuario = new Usuario();
        ReflectionTestUtils.setField(usuario, "id", 42L);
        usuario.setUsername("jperez");
        usuario.setEmail("juan@example.com");
        usuario.setPasswordHash("hash");
        usuario.setEstado(EstadoUsuario.ACTIVO);
        usuario.setEmailVerificado(true);
        usuario.setRoles(Set.of());
    }

    @Test
    void loginExitosoEmiteParYGuardaRefreshHasheado() {
        when(usuarioRepository.findByUsernameIgnoreCase("jperez")).thenReturn(Optional.of(usuario));
        when(passwordEncoder.matches("Pica2026", "hash")).thenReturn(true);
        when(jwtService.generarAccessToken(42L, "jperez", java.util.List.<String>of(), java.util.List.<String>of(), 0))
                .thenReturn("access");
        when(refreshTokenRepository.save(any(RefreshToken.class))).thenAnswer(invocation -> invocation.getArgument(0));

        TokenPair par = authService.login(new LoginRequest("jperez", "Pica2026"), "browser");

        assertThat(par.accessToken()).isEqualTo("access");
        assertThat(par.refreshToken()).isNotBlank();
        assertThat(par.tokenType()).isEqualTo("Bearer");
        assertThat(par.expiresIn()).isEqualTo(900);
        ArgumentCaptor<RefreshToken> captor = ArgumentCaptor.forClass(RefreshToken.class);
        verify(refreshTokenRepository).save(captor.capture());
        assertThat(captor.getValue().getTokenHash()).hasSize(64);
        assertThat(captor.getValue().getUserAgent()).isEqualTo("browser");
    }

    @Test
    void loginBloqueadoRespondeCodigoEspecifico() {
        usuario.setEstado(EstadoUsuario.BLOQUEADO);
        when(usuarioRepository.findByUsernameIgnoreCase("jperez")).thenReturn(Optional.of(usuario));
        when(passwordEncoder.matches("Pica2026", "hash")).thenReturn(true);

        assertThatThrownBy(() -> authService.login(new LoginRequest("jperez", "Pica2026"), null))
                .isInstanceOf(ApiException.class)
                .satisfies(error -> {
                    ApiException exception = (ApiException) error;
                    assertThat(exception.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(exception.getCodigo()).isEqualTo(CodigoError.USUARIO_BLOQUEADO);
                });
    }

    @Test
    void loginConElBloqueoVencidoLoLevantaYEntra() {
        usuario.setEstado(EstadoUsuario.BLOQUEADO);
        when(usuarioRepository.findByUsernameIgnoreCase("jperez")).thenReturn(Optional.of(usuario));
        when(passwordEncoder.matches("Pica2026", "hash")).thenReturn(true);
        when(bloqueoService.levantarSiVencio(usuario)).thenAnswer(invocacion -> {
            usuario.setEstado(EstadoUsuario.ACTIVO);
            return true;
        });
        when(jwtService.generarAccessToken(42L, "jperez", java.util.List.<String>of(), java.util.List.<String>of(), 0))
                .thenReturn("access");
        when(refreshTokenRepository.save(any(RefreshToken.class))).thenAnswer(invocation -> invocation.getArgument(0));

        TokenPair par = authService.login(new LoginRequest("jperez", "Pica2026"), null);

        assertThat(par.accessToken()).isEqualTo("access");
        assertThat(usuario.getEstado()).isEqualTo(EstadoUsuario.ACTIVO);
    }

    @Test
    void loginConCredencialesInvalidasResponde401() {
        when(usuarioRepository.findByUsernameIgnoreCase("jperez")).thenReturn(Optional.of(usuario));
        when(passwordEncoder.matches("incorrecta", "hash")).thenReturn(false);

        assertThatThrownBy(() -> authService.login(new LoginRequest("jperez", "incorrecta"), null))
                .extracting("codigo").isEqualTo(CodigoError.CREDENCIALES_INVALIDAS);
    }

    @Test
    void refreshValidoRevocaElActualYGuardaElReemplazo() {
        RefreshToken actual = new RefreshToken();
        actual.setUsuario(usuario);
        actual.setTokenHash("hash");
        actual.setExpiraEn(Instant.now().plusSeconds(60));
        when(refreshTokenRepository.findByTokenHash(any(String.class))).thenReturn(Optional.of(actual));
        when(usuarioRepository.existsByIdAndEstado(42L, EstadoUsuario.ACTIVO)).thenReturn(true);
        when(jwtService.generarAccessToken(42L, "jperez", java.util.List.<String>of(), java.util.List.<String>of(), 0))
                .thenReturn("access-new");
        when(refreshTokenRepository.save(any(RefreshToken.class))).thenAnswer(invocation -> invocation.getArgument(0));

        TokenPair par = authService.refresh("refresh-old", "new-agent");

        assertThat(par.accessToken()).isEqualTo("access-new");
        assertThat(par.refreshToken()).isNotEqualTo("refresh-old");
        assertThat(actual.getRevocadoEn()).isNotNull();
        assertThat(actual.getReemplazadoPor()).hasSize(64);
        verify(refreshTokenRepository, org.mockito.Mockito.times(2)).save(any(RefreshToken.class));
    }

    @Test
    void refreshReutilizadoRevocaFamiliaDelUsuarioYCortaSusAccess() {
        RefreshToken token = new RefreshToken();
        token.setUsuario(usuario);
        token.setTokenHash("hash");
        token.setExpiraEn(Instant.now().plusSeconds(60));
        token.setRevocadoEn(Instant.now().minusSeconds(1));
        token.setReemplazadoPor("hash-del-siguiente");
        when(refreshTokenRepository.findByTokenHash(any(String.class))).thenReturn(Optional.of(token));

        assertThatThrownBy(() -> authService.refresh("refresh", null))
                .extracting("codigo").isEqualTo(CodigoError.REFRESH_REUTILIZADO);

        verify(refreshTokenRepository).revocarActivosPorUsuario(org.mockito.ArgumentMatchers.eq(42L), any(Instant.class));
        verify(usuarioRepository).incrementarVersionSesion(42L);
        verify(refreshTokenRepository, never()).save(any(RefreshToken.class));
    }

    @Test
    void logoutRevocaTokenActivo() {
        RefreshToken token = new RefreshToken();
        token.setRevocadoEn(null);
        when(refreshTokenRepository.findByTokenHash(any(String.class))).thenReturn(Optional.of(token));
        when(refreshTokenRepository.save(token)).thenReturn(token);

        authService.logout("refresh");

        assertThat(token.getRevocadoEn()).isNotNull();
        verify(refreshTokenRepository).save(token);
    }

    @Test
    void refreshCerradoSinRotarVencidoODeUsuarioNoActivoEsInvalidoYNoRevocaNada() {
        RefreshToken cerrado = token(Instant.now().plusSeconds(60));
        cerrado.setRevocadoEn(Instant.now().minusSeconds(1));
        RefreshToken vencido = token(Instant.now().minusSeconds(1));
        RefreshToken deBloqueado = token(Instant.now().plusSeconds(60));
        when(refreshTokenRepository.findByTokenHash(any(String.class)))
                .thenReturn(Optional.of(cerrado), Optional.of(vencido), Optional.of(deBloqueado));
        when(usuarioRepository.existsByIdAndEstado(42L, EstadoUsuario.ACTIVO)).thenReturn(false);

        for (int i = 0; i < 3; i++) {
            assertThatThrownBy(() -> authService.refresh("refresh", null))
                    .extracting("codigo").isEqualTo(CodigoError.REFRESH_INVALIDO);
        }
        verify(refreshTokenRepository, never()).revocarActivosPorUsuario(any(), any());
        verify(usuarioRepository, never()).incrementarVersionSesion(any());
        verify(refreshTokenRepository, never()).save(any(RefreshToken.class));
    }

    @Test
    void elTokenLlevaSoloLosRolesActivosYLosPermisosDePermisoService() {
        usuario.setRoles(Set.of(
                new UsuarioRol(usuario, rol(1L, "ORGANIZADOR", EstadoGeneral.ACTIVO)),
                new UsuarioRol(usuario, rol(2L, "SOPORTE", EstadoGeneral.INACTIVO))));
        when(usuarioRepository.findByUsernameIgnoreCase("jperez")).thenReturn(Optional.of(usuario));
        when(passwordEncoder.matches("Pica2026", "hash")).thenReturn(true);
        when(permisoService.permisosDe(42L)).thenReturn(Set.of("USUARIO_VER", "PERSONA_VER"));

        authService.login(new LoginRequest("jperez", "Pica2026"), null);

        verify(jwtService).generarAccessToken(42L, "jperez", List.of("ORGANIZADOR"),
                List.of("PERSONA_VER", "USUARIO_VER"), 0);
    }

    @Test
    void cerrarSesionesYCambiarRolesRevocanLosRefreshYCortanLosAccessDelUsuario() {
        authService.alInvalidarSesiones(new SesionesDeUsuarioInvalidadas(42L));
        authService.alCambiarRoles(new RolesDeUsuarioCambiados(7L));

        verify(refreshTokenRepository).revocarActivosPorUsuario(org.mockito.ArgumentMatchers.eq(42L), any(Instant.class));
        verify(refreshTokenRepository).revocarActivosPorUsuario(org.mockito.ArgumentMatchers.eq(7L), any(Instant.class));
        verify(usuarioRepository).incrementarVersionSesion(42L);
        verify(usuarioRepository).incrementarVersionSesion(7L);
    }

    // --- duraciones configurables (CE2-8) ---------------------------------------------

    private AuthService conSesion(Duration access, Duration inactividad, Duration maxima) {
        return new AuthService(usuarioRepository, refreshTokenRepository, passwordEncoder, jwtService,
                permisoService, usuarioService, oAuthCodeStore, new SesionProperties(access, inactividad, maxima),
                bloqueoService, intentosLogin, Clock.systemUTC());
    }

    @Test
    void loginUsaLasDuracionesConfiguradasYMarcaElInicioDeLaSesion() {
        AuthService servicio = conSesion(Duration.ofMinutes(5), Duration.ofHours(2), Duration.ofDays(1));
        when(usuarioRepository.findByUsernameIgnoreCase("jperez")).thenReturn(Optional.of(usuario));
        when(passwordEncoder.matches("Pica2026", "hash")).thenReturn(true);
        when(refreshTokenRepository.save(any(RefreshToken.class))).thenAnswer(invocation -> invocation.getArgument(0));
        Instant antes = Instant.now();

        TokenPair par = servicio.login(new LoginRequest("jperez", "Pica2026"), "browser");

        assertThat(par.expiresIn()).isEqualTo(300);
        ArgumentCaptor<RefreshToken> captor = ArgumentCaptor.forClass(RefreshToken.class);
        verify(refreshTokenRepository).save(captor.capture());
        RefreshToken guardado = captor.getValue();
        // vence por inactividad: 2 horas desde ahora, que es antes que el máximo de 1 día
        assertThat(guardado.getExpiraEn()).isBetween(antes.plus(Duration.ofHours(2)), Instant.now().plus(Duration.ofHours(2)));
        assertThat(guardado.getSesionIniciadaEn()).isBetween(antes, Instant.now());
    }

    @Test
    void refreshConservaElInicioDeLaSesionYNoVencePasadoElMaximo() {
        AuthService servicio = conSesion(Duration.ofMinutes(15), Duration.ofHours(24), Duration.ofDays(7));
        // sesión empezada hace 6 días y 23 horas: queda 1 hora de máximo, menos que las 24 de inactividad
        Instant inicio = Instant.now().minus(Duration.ofDays(7)).plus(Duration.ofHours(1));
        RefreshToken actual = token(Instant.now().plusSeconds(60));
        actual.setSesionIniciadaEn(inicio);
        when(refreshTokenRepository.findByTokenHash(any(String.class))).thenReturn(Optional.of(actual));
        when(usuarioRepository.existsByIdAndEstado(42L, EstadoUsuario.ACTIVO)).thenReturn(true);
        when(refreshTokenRepository.save(any(RefreshToken.class))).thenAnswer(invocation -> invocation.getArgument(0));

        servicio.refresh("refresh-old", "browser");

        ArgumentCaptor<RefreshToken> captor = ArgumentCaptor.forClass(RefreshToken.class);
        verify(refreshTokenRepository, org.mockito.Mockito.times(2)).save(captor.capture());
        RefreshToken nuevo = captor.getAllValues().get(0);
        assertThat(nuevo.getSesionIniciadaEn()).isEqualTo(inicio);
        assertThat(nuevo.getExpiraEn()).isEqualTo(inicio.plus(Duration.ofDays(7)));
    }

    @Test
    void refreshDeUnaSesionQuePasoElMaximoRespondeRefreshInvalido() {
        AuthService servicio = conSesion(Duration.ofMinutes(15), Duration.ofHours(24), Duration.ofDays(7));
        RefreshToken actual = token(Instant.now().plusSeconds(60));
        actual.setSesionIniciadaEn(Instant.now().minus(Duration.ofDays(7)).minusSeconds(1));
        when(refreshTokenRepository.findByTokenHash(any(String.class))).thenReturn(Optional.of(actual));

        assertThatThrownBy(() -> servicio.refresh("refresh-old", "browser"))
                .extracting("codigo").isEqualTo(CodigoError.REFRESH_INVALIDO);
        verify(refreshTokenRepository, never()).save(any(RefreshToken.class));
    }

    @Test
    void refreshVencidoPorInactividadRespondeRefreshInvalido() {
        RefreshToken actual = token(Instant.now().minusSeconds(1));
        actual.setSesionIniciadaEn(Instant.now().minus(Duration.ofHours(30)));
        when(refreshTokenRepository.findByTokenHash(any(String.class))).thenReturn(Optional.of(actual));

        assertThatThrownBy(() -> authService.refresh("refresh-old", "browser"))
                .extracting("codigo").isEqualTo(CodigoError.REFRESH_INVALIDO);
        verify(refreshTokenRepository, never()).save(any(RefreshToken.class));
    }

    // --- login con Google ----------------------------------------------------------

    @Test
    void unUsuarioNuevoDeGoogleConElEmailVerificadoSeCreaDesdeGoogle() {
        when(usuarioRepository.findByGoogleSub("sub-google-1001")).thenReturn(Optional.empty());
        when(usuarioRepository.findByEmailIgnoreCase("nuevo.google@example.com")).thenReturn(Optional.empty());
        when(usuarioService.crear(NuevoUsuario.desdeGoogle("nuevo.google@example.com", "sub-google-1001", "Carlos",
                "Gómez"))).thenReturn(usuario);

        Usuario creado = authService.procesarLoginGoogle("sub-google-1001", "nuevo.google@example.com", true,
                "Carlos", "Gómez");

        assertThat(creado).isSameAs(usuario);
        verify(usuarioRepository, never()).save(any(Usuario.class));
    }

    @Test
    void vinculaUsuarioExistentePorEmail() {
        usuario.setEstado(EstadoUsuario.PENDIENTE_VERIFICACION);
        usuario.setEmailVerificado(false);
        when(usuarioRepository.findByGoogleSub("sub-google-2002")).thenReturn(Optional.empty());
        when(usuarioRepository.findByEmailIgnoreCase("juan@example.com")).thenReturn(Optional.of(usuario));
        when(usuarioRepository.saveAndFlush(usuario)).thenReturn(usuario);

        Usuario vinculado = authService.procesarLoginGoogle("sub-google-2002", "juan@example.com", true, "Juan", "Pérez");

        assertThat(vinculado).isSameAs(usuario);
        assertThat(vinculado.getGoogleSub()).isEqualTo("sub-google-2002");
        assertThat(vinculado.isEmailVerificado()).isTrue();
        assertThat(vinculado.getEstado()).isEqualTo(EstadoUsuario.ACTIVO);
        verifyNoInteractions(usuarioService);
    }

    @Test
    void vincularUnaCuentaSinVerificarBorraLaClaveYCierraLasSesiones() {
        // pre-registro: alguien se registró con este mail y una clave suya, y el dueño del mail entra con Google
        usuario.setEstado(EstadoUsuario.PENDIENTE_VERIFICACION);
        usuario.setEmailVerificado(false);
        when(usuarioRepository.findByGoogleSub("sub-google-2003")).thenReturn(Optional.empty());
        when(usuarioRepository.findByEmailIgnoreCase("juan@example.com")).thenReturn(Optional.of(usuario));
        when(usuarioRepository.saveAndFlush(usuario)).thenReturn(usuario);

        Usuario vinculado = authService.procesarLoginGoogle("sub-google-2003", "juan@example.com", true, "Juan", "Pérez");

        assertThat(vinculado.getPasswordHash()).isNull();
        verify(refreshTokenRepository).revocarActivosPorUsuario(any(), any());
        verify(usuarioRepository).incrementarVersionSesion(42L);
    }

    @Test
    void vincularUnaCuentaVerificadaConservaLaClaveYLasSesiones() {
        when(usuarioRepository.findByGoogleSub("sub-google-2004")).thenReturn(Optional.empty());
        when(usuarioRepository.findByEmailIgnoreCase("juan@example.com")).thenReturn(Optional.of(usuario));
        when(usuarioRepository.saveAndFlush(usuario)).thenReturn(usuario);

        Usuario vinculado = authService.procesarLoginGoogle("sub-google-2004", "juan@example.com", true, "Juan", "Pérez");

        assertThat(vinculado.getGoogleSub()).isEqualTo("sub-google-2004");
        assertThat(vinculado.getPasswordHash()).isEqualTo("hash");
        verify(refreshTokenRepository, never()).revocarActivosPorUsuario(any(), any());
        verify(usuarioRepository, never()).incrementarVersionSesion(any());
    }

    @Test
    void mailNoVerificadoNoVinculaNiCrea() {
        when(usuarioRepository.findByGoogleSub("sub-google-3003")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> authService.procesarLoginGoogle("sub-google-3003", "juan@example.com", false,
                "Juan", "Pérez"))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.EMAIL_NO_VERIFICADO);
                });
        verify(usuarioRepository, never()).save(any(Usuario.class));
        verifyNoInteractions(usuarioService);
    }

    @Test
    void otraCuentaDeGoogleNoEntra() {
        usuario.setGoogleSub("sub-google-4004");
        when(usuarioRepository.findByGoogleSub("sub-google-otra")).thenReturn(Optional.empty());
        when(usuarioRepository.findByEmailIgnoreCase("juan@example.com")).thenReturn(Optional.of(usuario));

        assertThatThrownBy(() -> authService.procesarLoginGoogle("sub-google-otra", "juan@example.com", true,
                "Juan", "Pérez"))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.CREDENCIALES_INVALIDAS);
                });
        assertThat(usuario.getGoogleSub()).isEqualTo("sub-google-4004");
    }

    @Test
    void usuarioBloqueadoNoCanjea() {
        usuario.setEstado(EstadoUsuario.BLOQUEADO);
        when(oAuthCodeStore.consumirCodigo("codigo")).thenReturn(42L);
        when(usuarioRepository.findById(42L)).thenReturn(Optional.of(usuario));
        when(bloqueoService.levantarSiVencio(usuario)).thenReturn(false);

        assertThatThrownBy(() -> authService.canjearCodigoOAuth("codigo", "browser"))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.USUARIO_BLOQUEADO);
                });
        verify(refreshTokenRepository, never()).save(any(RefreshToken.class));
    }

    @Test
    void canjeCodigoInvalido() {
        when(oAuthCodeStore.consumirCodigo("codigo-fantasma-123")).thenReturn(null);

        assertThatThrownBy(() -> authService.canjearCodigoOAuth("codigo-fantasma-123", "browser"))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.CODIGO_INVALIDO);
                });
        verifyNoInteractions(usuarioRepository);
    }

    private RefreshToken token(Instant expiraEn) {
        RefreshToken token = new RefreshToken();
        token.setUsuario(usuario);
        token.setTokenHash("hash");
        token.setExpiraEn(expiraEn);
        return token;
    }

    private static Rol rol(Long id, String nombre, EstadoGeneral estado) {
        Rol rol = new Rol();
        ReflectionTestUtils.setField(rol, "id", id);
        ReflectionTestUtils.setField(rol, "nombre", nombre);
        rol.setEstado(estado);
        return rol;
    }
}
