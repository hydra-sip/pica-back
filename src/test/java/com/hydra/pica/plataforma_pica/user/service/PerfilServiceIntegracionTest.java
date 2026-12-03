package com.hydra.pica.plataforma_pica.user.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;

import com.hydra.pica.plataforma_pica.TestcontainersConfiguration;
import com.hydra.pica.plataforma_pica.common.config.JpaAuditingConfig;
import com.hydra.pica.plataforma_pica.common.error.ApiException;
import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import com.hydra.pica.plataforma_pica.common.security.SecurityContextCurrentUserProvider;
import com.hydra.pica.plataforma_pica.user.domain.EstadoGeneral;
import com.hydra.pica.plataforma_pica.user.domain.EstadoUsuario;
import com.hydra.pica.plataforma_pica.user.domain.Persona;
import com.hydra.pica.plataforma_pica.user.domain.TipoDoc;
import com.hydra.pica.plataforma_pica.user.domain.Usuario;
import com.hydra.pica.plataforma_pica.user.dto.CambioPasswordRequest;
import com.hydra.pica.plataforma_pica.user.dto.Me;
import com.hydra.pica.plataforma_pica.user.dto.MeUpdateRequest;
import com.hydra.pica.plataforma_pica.user.repository.PersonaRepository;
import com.hydra.pica.plataforma_pica.user.repository.UsuarioRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({
        JpaAuditingConfig.class,
        SecurityContextCurrentUserProvider.class,
        TestcontainersConfiguration.class,
        PerfilService.class,
        PersonaService.class,
        PermisoService.class,
        BCryptPasswordEncoder.class
})
class PerfilServiceIntegracionTest {

    private final PerfilService perfilService;
    private final PersonaRepository personaRepository;
    private final UsuarioRepository usuarioRepository;
    private final EntityManager entityManager;
    private final PasswordEncoder passwordEncoder;

    @Autowired
    PerfilServiceIntegracionTest(
            PerfilService perfilService,
            PersonaRepository personaRepository,
            UsuarioRepository usuarioRepository,
            EntityManager entityManager,
            PasswordEncoder passwordEncoder) {
        this.perfilService = perfilService;
        this.personaRepository = personaRepository;
        this.usuarioRepository = usuarioRepository;
        this.entityManager = entityManager;
        this.passwordEncoder = passwordEncoder;
    }

    @Test
    @DisplayName("Un usuario de Google completa sus datos y datosCompletos pasa a true")
    void usuarioDeGoogleCompletaSusDatos() {
        Usuario usuario = usuarioSinDocumento("perfil.google");
        entityManager.clear();

        Me antes = perfilService.obtener(usuario.getId());
        assertThat(antes.datosCompletos()).isFalse();
        assertThat(antes.usuario().tieneContrasena()).isFalse();
        assertThat(antes.persona().nroDoc()).isNull();

        Me despues = perfilService.actualizar(usuario.getId(), completo("PRF-1"));
        entityManager.flush();
        entityManager.clear();

        assertThat(despues.datosCompletos()).isTrue();
        assertThat(despues.persona().nroDoc()).isEqualTo("PRF-1");
        assertThat(perfilService.obtener(usuario.getId()).datosCompletos()).isTrue();
    }

    @Test
    @DisplayName("Cambiar la contraseña: con la actual correcta se guarda el hash nuevo; con una incorrecta da 400 y no cambia")
    void cambiarPasswordConLaActual() {
        Usuario usuario = usuarioSinDocumento("perfil.clave");
        usuario.setPasswordHash(passwordEncoder.encode("Actual123"));
        usuarioRepository.saveAndFlush(usuario);
        entityManager.clear();

        assertThatThrownBy(() -> perfilService.cambiarPassword(usuario.getId(),
                new CambioPasswordRequest("Equivocada1", "Nueva1234")))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getCodigo()).isEqualTo(CodigoError.PASSWORD_ACTUAL_INCORRECTA));
        entityManager.clear();
        assertThat(passwordEncoder.matches("Actual123",
                usuarioRepository.findById(usuario.getId()).orElseThrow().getPasswordHash())).isTrue();
        entityManager.clear();

        perfilService.cambiarPassword(usuario.getId(), new CambioPasswordRequest("Actual123", "Nueva1234"));
        entityManager.flush();
        entityManager.clear();

        String hash = usuarioRepository.findById(usuario.getId()).orElseThrow().getPasswordHash();
        assertThat(hash).startsWith("$2").isNotEqualTo("Nueva1234");
        assertThat(passwordEncoder.matches("Nueva1234", hash)).isTrue();
        assertThat(passwordEncoder.matches("Actual123", hash)).isFalse();
    }

    private static MeUpdateRequest completo(String nroDoc) {
        return new MeUpdateRequest("Ana", "Gomez", LocalDate.of(1990, 5, 20), "Calle 123", "1155550000",
                TipoDoc.DNI, nroDoc);
    }

    private Persona persona(String nombres, String apellidos, String nroDoc) {
        Persona persona = new Persona();
        persona.setNombres(nombres);
        persona.setApellidos(apellidos);
        persona.setTipoDoc(nroDoc == null ? null : "DNI");
        persona.setNroDoc(nroDoc);
        persona.setEstado(EstadoGeneral.ACTIVO);
        return personaRepository.saveAndFlush(persona);
    }

    private Usuario usuarioSinDocumento(String username) {
        Usuario usuario = new Usuario();
        usuario.setPersona(persona("Nombre", "Apellido", null));
        usuario.setUsername(username);
        usuario.setEmail(username + "@example.com");
        usuario.setEstado(EstadoUsuario.ACTIVO);
        usuario.setEmailVerificado(true);
        return usuarioRepository.saveAndFlush(usuario);
    }
}
