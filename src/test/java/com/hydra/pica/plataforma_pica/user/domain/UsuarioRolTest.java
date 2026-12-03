package com.hydra.pica.plataforma_pica.user.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/** La asignación de un rol exige un usuario y un rol ya guardados: su clave son los dos ids. */
class UsuarioRolTest {

    @Test
    void usuarioRolRechazaUsuarioNoPersistido() {
        Usuario sinId = new Usuario();
        Rol rol = rol(6L);
        Rol rolSinId = new Rol();

        assertThatIllegalArgumentException().isThrownBy(() -> new UsuarioRol(sinId, rol));
        assertThatIllegalArgumentException().isThrownBy(() -> new UsuarioRol(usuario(3L), rolSinId));
        assertThatIllegalArgumentException().isThrownBy(() -> new UsuarioRol(null, rol));
        assertThatIllegalArgumentException().isThrownBy(() -> new UsuarioRol(usuario(3L), null));
    }

    @Test
    void conUsuarioYRolGuardadosLaClaveSonLosDosIds() {
        Usuario usuario = usuario(3L);
        Rol rol = rol(6L);

        UsuarioRol asignacion = new UsuarioRol(usuario, rol);

        assertThat(asignacion.getId()).isEqualTo(new UsuarioRolId(3L, 6L));
        assertThat(asignacion.getUsuario()).isSameAs(usuario);
        assertThat(asignacion.getRol()).isSameAs(rol);
    }

    private static Usuario usuario(Long id) {
        Usuario usuario = new Usuario();
        ReflectionTestUtils.setField(usuario, "id", id);
        return usuario;
    }

    private static Rol rol(Long id) {
        Rol rol = new Rol();
        ReflectionTestUtils.setField(rol, "id", id);
        return rol;
    }
}
