package com.hydra.pica.plataforma_pica.user.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import java.util.List;

import com.hydra.pica.plataforma_pica.user.domain.Modulo;
import com.hydra.pica.plataforma_pica.user.domain.Permiso;
import com.hydra.pica.plataforma_pica.user.dto.ModuloPermisos;
import com.hydra.pica.plataforma_pica.user.repository.PermisoRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.BeanUtils;
import org.springframework.test.util.ReflectionTestUtils;

/** El catálogo de permisos que arma {@link PermisoService} para la pantalla de roles. El seed está en PermisoRepositoryTest. */
@ExtendWith(MockitoExtension.class)
class PermisoServiceTest {

    @Mock private PermisoRepository permisoRepository;

    @InjectMocks
    private PermisoService permisoService;

    @Test
    void elCatalogoAgrupaPorModuloEnElOrdenDelSeed() {
        when(permisoRepository.findAllByOrderByIdAsc()).thenReturn(List.of(
                permiso(1L, "USUARIO_VER", Modulo.USUARIOS, "Ver usuarios"),
                permiso(2L, "USUARIO_CREAR", Modulo.USUARIOS, "Crear usuarios"),
                permiso(3L, "ROL_VER", Modulo.ROLES, "Ver roles"),
                permiso(4L, "PERSONA_VER", Modulo.PERSONAS, "Ver personas"),
                permiso(5L, "ROL_ASIGNAR", Modulo.ROLES, "Asignar roles")));

        List<ModuloPermisos> catalogo = permisoService.catalogo();

        assertThat(catalogo).extracting(ModuloPermisos::modulo)
                .containsExactly(Modulo.USUARIOS, Modulo.ROLES, Modulo.PERSONAS);
        assertThat(catalogo.get(0).permisos()).containsExactly(
                new ModuloPermisos.Item("USUARIO_VER", "Ver usuarios"),
                new ModuloPermisos.Item("USUARIO_CREAR", "Crear usuarios"));
        assertThat(catalogo.get(1).permisos()).containsExactly(
                new ModuloPermisos.Item("ROL_VER", "Ver roles"),
                new ModuloPermisos.Item("ROL_ASIGNAR", "Asignar roles"));
        assertThat(catalogo.get(2).permisos()).containsExactly(new ModuloPermisos.Item("PERSONA_VER", "Ver personas"));
    }

    /** Permiso es inmutable y su constructor es protegido: se arma por reflexión, como lo haría Hibernate. */
    private static Permiso permiso(Long id, String codigo, Modulo modulo, String descripcion) {
        Permiso permiso = BeanUtils.instantiateClass(Permiso.class);
        ReflectionTestUtils.setField(permiso, "id", id);
        ReflectionTestUtils.setField(permiso, "codigo", codigo);
        ReflectionTestUtils.setField(permiso, "modulo", modulo);
        ReflectionTestUtils.setField(permiso, "descripcion", descripcion);
        return permiso;
    }
}
