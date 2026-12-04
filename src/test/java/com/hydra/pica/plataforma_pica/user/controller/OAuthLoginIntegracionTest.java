package com.hydra.pica.plataforma_pica.user.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.time.LocalDate;

import com.hydra.pica.plataforma_pica.TestcontainersConfiguration;
import com.hydra.pica.plataforma_pica.common.error.ApiException;
import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import com.hydra.pica.plataforma_pica.common.email.EmailService;
import com.hydra.pica.plataforma_pica.common.security.OAuthCodeStore;
import com.hydra.pica.plataforma_pica.user.domain.TipoDoc;
import com.hydra.pica.plataforma_pica.user.domain.EstadoUsuario;
import com.hydra.pica.plataforma_pica.user.domain.Usuario;
import com.hydra.pica.plataforma_pica.user.repository.UsuarioRepository;
import com.hydra.pica.plataforma_pica.user.service.AuthService;
import com.hydra.pica.plataforma_pica.user.service.DatosPersona;
import com.hydra.pica.plataforma_pica.user.service.NuevoUsuario;
import com.hydra.pica.plataforma_pica.user.service.UsuarioService;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

// El application.yml de test no trae la registración de Google: sin esto no se arma el oauth2Login
@SpringBootTest(properties = {
        "spring.security.oauth2.client.registration.google.client-id=client-id-de-test",
        "spring.security.oauth2.client.registration.google.client-secret=client-secret-de-test",
        "spring.security.oauth2.client.registration.google.scope=openid,profile,email"})
@AutoConfigureMockMvc
@ActiveProfiles("dev")
@Import(TestcontainersConfiguration.class)
class OAuthLoginIntegracionTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private AuthService authService;
    @Autowired private UsuarioRepository usuarioRepository;
    @Autowired private OAuthCodeStore oAuthCodeStore;
    @Autowired private UsuarioService usuarioService;

    // el registro manda el mail de verificación
    @MockitoBean private EmailService emailService;

    @Test
    @DisplayName("Flujo completo Google Login: procesar usuario nuevo, generar código y canjearlo por tokens")
    void flujoCompletoGoogleLoginUsuarioNuevo() throws Exception {
        String googleSub = "sub-google-1001";
        String email = "nuevo.google@example.com";

        Usuario usuario = authService.procesarLoginGoogle(googleSub, email, true, "Carlos", "Gómez");

        assertThat(usuario).isNotNull();
        assertThat(usuario.getGoogleSub()).isEqualTo(googleSub);
        assertThat(usuario.getEmail()).isEqualTo(email);
        assertThat(usuario.getEstado()).isEqualTo(EstadoUsuario.ACTIVO);
        assertThat(usuario.isEmailVerificado()).isTrue();
        assertThat(usuario.getPersona().getNombres()).isEqualTo("Carlos");
        assertThat(usuario.getPersona().getApellidos()).isEqualTo("Gómez");
        assertThat(usuario.getPersona().getNroDoc()).isNull();

        String code = oAuthCodeStore.generarCodigo(usuario.getId());

        mockMvc.perform(post("/api/v1/auth/exchange")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"code": "%s"}
                                """.formatted(code)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andExpect(jsonPath("$.refreshToken").isNotEmpty())
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.expiresIn").value(900));

        // Reutilización del código falla con 400 CODIGO_INVALIDO
        mockMvc.perform(post("/api/v1/auth/exchange")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"code": "%s"}
                                """.formatted(code)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.codigo").value("CODIGO_INVALIDO"));
    }

    @Test
    @DisplayName("Iniciar el login redirige a Google")
    void iniciarLoginRedirigeAGoogle() throws Exception {
        mockMvc.perform(get("/oauth2/authorization/google"))
                .andExpect(status().is3xxRedirection())
                .andExpect(header().string("Location", startsWith("https://accounts.google.com/")));
    }

    @Test
    @DisplayName("Cancelar en Google vuelve al front con error=NO_AUTENTICADO")
    void cancelarEnGoogleVuelveAlFront() throws Exception {
        mockMvc.perform(get("/login/oauth2/code/google")
                        .param("error", "access_denied")
                        .param("state", "cualquiera"))
                .andExpect(redirectedUrl("http://localhost:5173/oauth/callback?error=NO_AUTENTICADO"));
    }

    @Test
    @DisplayName("Pre-registro con un mail ajeno: cuando el dueño entra con Google, la clave del que lo registró ya no sirve")
    void preRegistroConMailAjenoPierdeLaClave() throws Exception {
        String email = "victima.preregistro@example.com";
        Usuario preRegistrado = usuarioService.crear(NuevoUsuario.autoRegistro("preregistro", email, "ClaveDelOtro1",
                new DatosPersona(TipoDoc.DNI, "40111222", "Otro", "Nombre", LocalDate.of(1990, 1, 1), null, null)));
        assertThat(preRegistrado.getEstado()).isEqualTo(EstadoUsuario.PENDIENTE_VERIFICACION);

        Usuario vinculado = authService.procesarLoginGoogle("sub-google-6006", email, true, "Dueño", "DelMail");

        assertThat(vinculado.getId()).isEqualTo(preRegistrado.getId());
        assertThat(usuarioRepository.findById(vinculado.getId()).orElseThrow().getPasswordHash()).isNull();
        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"identificador": "%s", "password": "ClaveDelOtro1"}
                                """.formatted(email)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.codigo").value("CREDENCIALES_INVALIDAS"));
    }

    @Test
    @DisplayName("Usuario dado de baja: no se crea otro con su mail")
    void usuarioDadoDeBajaNoSeRecrea() {
        String email = "dado.de.baja@example.com";
        Usuario usuario = authService.procesarLoginGoogle("sub-google-5005", email, true, "Eva", "Ruiz");
        usuario.setEliminadoEn(Instant.now());
        usuarioRepository.saveAndFlush(usuario);

        assertThatThrownBy(() -> authService.procesarLoginGoogle("sub-google-5005", email, true, "Eva", "Ruiz"))
                .isInstanceOf(ApiException.class)
                .extracting("codigo").isEqualTo(CodigoError.EMAIL_DUPLICADO);
    }
}
