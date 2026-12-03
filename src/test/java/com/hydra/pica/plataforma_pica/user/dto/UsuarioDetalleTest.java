package com.hydra.pica.plataforma_pica.user.dto;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;

import com.hydra.pica.plataforma_pica.user.domain.EstadoUsuario;
import com.hydra.pica.plataforma_pica.user.domain.Persona;
import com.hydra.pica.plataforma_pica.user.domain.Rol;
import com.hydra.pica.plataforma_pica.user.domain.Usuario;
import com.hydra.pica.plataforma_pica.user.domain.UsuarioRol;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/** Cómo {@link UsuarioDetalle#desde} arma la ficha de un usuario del backoffice. */
class UsuarioDetalleTest {

    private static final Instant BAJA = Instant.parse("2026-11-01T12:00:00Z");

    @Test
    void losRolesSalenOrdenadosPorNombreYLosIndicadoresSalenDeLosDatosDelUsuario() {
        Usuario usuario = usuario();
        usuario.setPasswordHash("hash");
        usuario.getRoles().add(new UsuarioRol(usuario, rol(6L, "PARTICIPANTE")));
        usuario.getRoles().add(new UsuarioRol(usuario, rol(4L, "ARBITRO")));
        BloqueoDatos bloqueo = new BloqueoDatos("Insultos", BAJA, null);

        UsuarioDetalle detalle = UsuarioDetalle.desde(usuario, persona(), true, bloqueo);

        assertThat(detalle.roles()).extracting(RolMinimo::nombre).containsExactly("ARBITRO", "PARTICIPANTE");
        assertThat(detalle.protegido()).isTrue();
        assertThat(detalle.tieneContrasena()).isTrue();
        assertThat(detalle.conGoogle()).isFalse();
        assertThat(detalle.eliminado()).isFalse();
        assertThat(detalle.bloqueo()).isEqualTo(bloqueo);
        assertThat(detalle.persona().apellidos()).isEqualTo("Pérez");
    }

    @Test
    void unUsuarioDeGoogleDadoDeBajaSaleSinContrasenaConGoogleYEliminado() {
        Usuario usuario = usuario();
        usuario.setGoogleSub("sub-123");
        usuario.setEliminadoEn(BAJA);

        UsuarioDetalle detalle = UsuarioDetalle.desde(usuario, persona(), false);

        assertThat(detalle.tieneContrasena()).isFalse();
        assertThat(detalle.conGoogle()).isTrue();
        assertThat(detalle.eliminado()).isTrue();
        assertThat(detalle.eliminadoEn()).isEqualTo(BAJA);
        assertThat(detalle.bloqueo()).isNull();
        assertThat(detalle.roles()).isEmpty();
    }

    private static Usuario usuario() {
        Usuario usuario = new Usuario();
        ReflectionTestUtils.setField(usuario, "id", 3L);
        usuario.setUsername("jperez");
        usuario.setEmail("juan@example.com");
        usuario.setEstado(EstadoUsuario.ACTIVO);
        return usuario;
    }

    private static Persona persona() {
        Persona persona = new Persona();
        persona.setNombres("Juan");
        persona.setApellidos("Pérez");
        return persona;
    }

    private static Rol rol(Long id, String nombre) {
        Rol rol = new Rol();
        ReflectionTestUtils.setField(rol, "id", id);
        rol.setNombre(nombre);
        rol.setNombreAmigable(nombre);
        return rol;
    }
}
