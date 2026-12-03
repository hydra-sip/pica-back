package com.hydra.pica.plataforma_pica.user.dto;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;

import com.hydra.pica.plataforma_pica.user.domain.EstadoGeneral;
import com.hydra.pica.plataforma_pica.user.domain.Modulo;
import com.hydra.pica.plataforma_pica.user.domain.Permiso;
import com.hydra.pica.plataforma_pica.user.domain.Rol;
import org.junit.jupiter.api.Test;
import org.springframework.beans.BeanUtils;
import org.springframework.test.util.ReflectionTestUtils;

/** Cómo {@link RolDetalle} y {@link RolResumen} arman la respuesta a partir del rol. */
class RolDetalleTest {

    private static final Instant BAJA = Instant.parse("2026-11-01T12:00:00Z");

    @Test
    void detalleTraeLosPermisosEnElOrdenDelCatalogo() {
        Rol rol = rol("ADMINISTRADOR");
        rol.getPermisos().add(permiso(9L, "ROL_VER"));
        rol.getPermisos().add(permiso(1L, "USUARIO_VER"));
        rol.getPermisos().add(permiso(5L, "PERSONA_VER"));

        RolDetalle detalle = RolDetalle.de(rol, 3);

        assertThat(detalle.permisos()).containsExactly("USUARIO_VER", "PERSONA_VER", "ROL_VER");
        assertThat(detalle.cantidadUsuarios()).isEqualTo(3);
        assertThat(detalle.eliminado()).isFalse();
        assertThat(detalle.eliminadoEn()).isNull();
    }

    @Test
    void unRolConFechaDeBajaSaleComoEliminado() {
        Rol rol = rol("SOPORTE");
        rol.setEliminadoEn(BAJA);

        RolDetalle detalle = RolDetalle.de(rol, 0);
        RolResumen resumen = RolResumen.de(rol, 2);

        assertThat(detalle.eliminado()).isTrue();
        assertThat(detalle.eliminadoEn()).isEqualTo(BAJA);
        assertThat(resumen.eliminado()).isTrue();
        assertThat(resumen.cantidadUsuarios()).isEqualTo(2);
        assertThat(resumen.nombre()).isEqualTo("SOPORTE");
    }

    private static Rol rol(String nombre) {
        Rol rol = new Rol();
        ReflectionTestUtils.setField(rol, "id", 7L);
        rol.setNombre(nombre);
        rol.setNombreAmigable(nombre);
        rol.setEstado(EstadoGeneral.ACTIVO);
        return rol;
    }

    /** Permiso es inmutable y su constructor es protegido: se arma por reflexión, como lo haría Hibernate. */
    private static Permiso permiso(Long id, String codigo) {
        Permiso permiso = BeanUtils.instantiateClass(Permiso.class);
        ReflectionTestUtils.setField(permiso, "id", id);
        ReflectionTestUtils.setField(permiso, "codigo", codigo);
        ReflectionTestUtils.setField(permiso, "modulo", Modulo.USUARIOS);
        return permiso;
    }
}
