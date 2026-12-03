package com.hydra.pica.plataforma_pica.user.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import jakarta.persistence.EntityManager;

import com.hydra.pica.plataforma_pica.TestcontainersConfiguration;
import com.hydra.pica.plataforma_pica.common.audit.AuditConstants;
import com.hydra.pica.plataforma_pica.common.security.CurrentUserProvider;
import com.hydra.pica.plataforma_pica.user.domain.EstadoGeneral;
import com.hydra.pica.plataforma_pica.user.domain.EstadoUsuario;
import com.hydra.pica.plataforma_pica.user.domain.Permiso;
import com.hydra.pica.plataforma_pica.user.domain.Persona;
import com.hydra.pica.plataforma_pica.user.domain.Rol;
import com.hydra.pica.plataforma_pica.user.domain.Usuario;
import com.hydra.pica.plataforma_pica.user.domain.UsuarioRol;
import com.hydra.pica.plataforma_pica.user.dto.RolDetalle;
import com.hydra.pica.plataforma_pica.user.dto.RolRequest;
import com.hydra.pica.plataforma_pica.user.event.RolesDeUsuarioCambiados;
import com.hydra.pica.plataforma_pica.user.repository.PermisoRepository;
import com.hydra.pica.plataforma_pica.user.repository.PersonaRepository;
import com.hydra.pica.plataforma_pica.user.repository.RolRepository;
import com.hydra.pica.plataforma_pica.user.repository.UsuarioRepository;
import com.hydra.pica.plataforma_pica.user.repository.UsuarioRolRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.transaction.annotation.Transactional;

/**
 * Roles de un usuario contra Postgres, con el seed de V2 y V4. Quien llama se simula con el mock de
 * {@link CurrentUserProvider}: por defecto tiene todos los permisos y no es el usuario que se edita.
 * Los {@code clear()} separan "requests": en la app cada una es su propia transacción.
 */
@SpringBootTest
@ActiveProfiles("dev")
@Import(TestcontainersConfiguration.class)
@Transactional
@RecordApplicationEvents
class UsuarioRolServiceIntegracionTest {

    @Autowired private UsuarioRolService usuarioRolService;
    @Autowired private RolService rolService;
    @Autowired private RolRepository rolRepository;
    @Autowired private PermisoRepository permisoRepository;
    @Autowired private UsuarioRepository usuarioRepository;
    @Autowired private UsuarioRolRepository usuarioRolRepository;
    @Autowired private PersonaRepository personaRepository;
    @Autowired private EntityManager entityManager;
    @Autowired private ApplicationEvents eventos;

    @MockitoBean private CurrentUserProvider currentUserProvider;

    private Set<String> todosLosPermisos;

    @BeforeEach
    void quienLlamaTieneTodosLosPermisos() {
        todosLosPermisos = permisoRepository.findAllByOrderByIdAsc().stream()
                .map(Permiso::getCodigo)
                .collect(Collectors.toSet());
        when(currentUserProvider.getPermisos()).thenReturn(todosLosPermisos);
    }

    // --- reemplazo ------------------------------------------------------------

    @Test
    void reemplazaLosRolesYDaDeBajaLosQueSaca() {
        Usuario usuario = usuarioCon("juan", "PARTICIPANTE", "ARBITRO");

        reemplazar(usuario, "ARBITRO", "SOPORTE");

        assertThat(nombresDeRoles(usuario)).containsExactlyInAnyOrder("ARBITRO", "SOPORTE");
        assertThat(filaDe(usuario, "PARTICIPANTE"))
                .satisfies(fila -> {
                    assertThat(fila[0]).as("eliminado_en").isNotNull();
                    assertThat(fila[1]).as("eliminado_por").isEqualTo(AuditConstants.SISTEMA);
                });
        assertThat(eventos.stream(RolesDeUsuarioCambiados.class))
                .containsExactly(new RolesDeUsuarioCambiados(usuario.getId()));
    }

    @Test
    void volverADarUnRolQuitadoReviveLaMismaFila() {
        Usuario usuario = usuarioCon("juan", "PARTICIPANTE", "SOPORTE");
        reemplazar(usuario, "PARTICIPANTE");
        entityManager.clear();

        reemplazar(usuario, "PARTICIPANTE", "SOPORTE");

        assertThat(nombresDeRoles(usuario)).containsExactlyInAnyOrder("PARTICIPANTE", "SOPORTE");
        assertThat(filaDe(usuario, "SOPORTE")[0]).as("eliminado_en").isNull();
    }

    @Test
    void quitarYVolverADarEnLaMismaSesionNoDejaLaEntidadVieja() {
        Usuario usuario = usuarioCon("juan", "PARTICIPANTE", "SOPORTE");
        reemplazar(usuario, "PARTICIPANTE");

        Usuario resultado = reemplazar(usuario, "PARTICIPANTE", "SOPORTE");

        assertThat(resultado.getRoles()).extracting(asignacion -> asignacion.getRol().getNombre())
                .containsExactlyInAnyOrder("PARTICIPANTE", "SOPORTE");
        assertThat(resultado.getRoles()).allSatisfy(asignacion -> assertThat(asignacion.getEliminadoEn()).isNull());
    }

    @Test
    void lasAsignacionesARolesDadosDeBajaNoSeTocanYVuelvenAlReactivar() {
        RolDetalle veedor = rolService.crear(new RolRequest("VEEDOR", "Veedor", null, null));
        Usuario usuario = usuarioCon("juan", "PARTICIPANTE", "VEEDOR");
        rolService.eliminar(veedor.id());
        entityManager.flush();
        entityManager.clear();

        reemplazar(usuario, "SOPORTE");
        rolService.reactivar(veedor.id());
        entityManager.flush();
        entityManager.clear();

        assertThat(nombresDeRoles(usuario)).containsExactlyInAnyOrder("SOPORTE", "VEEDOR");
    }

    // --- helpers --------------------------------------------------------------

    private Usuario reemplazar(Usuario usuario, String... roles) {
        return usuarioRolService.reemplazarRoles(usuario.getId(), List.of(roles).stream().map(this::idDe).toList());
    }

    private List<String> nombresDeRoles(Usuario usuario) {
        entityManager.flush();
        entityManager.clear();
        return usuarioRepository.findById(usuario.getId()).orElseThrow().getRoles().stream()
                .map(asignacion -> asignacion.getRol().getNombre())
                .toList();
    }

    /** eliminado_en y eliminado_por de la fila, esté o no dada de baja (la consulta nativa no filtra). */
    private Object[] filaDe(Usuario usuario, String rol) {
        entityManager.flush();
        return (Object[]) entityManager.createNativeQuery(
                        "SELECT eliminado_en, eliminado_por FROM usuario_rol WHERE usuario_id = ?1 AND rol_id = ?2")
                .setParameter(1, usuario.getId())
                .setParameter(2, idDe(rol))
                .getSingleResult();
    }

    private Long idDe(String rol) {
        return rolRepository.findByNombre(rol).map(Rol::getId).orElseThrow();
    }

    private Usuario usuarioCon(String username, String... roles) {
        Persona persona = new Persona();
        persona.setNombres("Test");
        persona.setApellidos(username);
        persona.setEstado(EstadoGeneral.ACTIVO);
        persona = personaRepository.saveAndFlush(persona);

        Usuario usuario = new Usuario();
        usuario.setUsername(username);
        usuario.setEmail(username + "@example.com");
        usuario.setEstado(EstadoUsuario.ACTIVO);
        usuario.setEmailVerificado(true);
        usuario.setPersona(persona);
        usuario = usuarioRepository.saveAndFlush(usuario);

        for (String nombre : roles) {
            UsuarioRol asignacion = new UsuarioRol(usuario, rolRepository.findByNombre(nombre).orElseThrow());
            asignacion.setAsignadoEn(Instant.now());
            asignacion.setAsignadoPor(AuditConstants.SISTEMA);
            usuarioRolRepository.saveAndFlush(asignacion);
        }
        entityManager.clear();
        return usuario;
    }
}
