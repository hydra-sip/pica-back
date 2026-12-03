package com.hydra.pica.plataforma_pica.user.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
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
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import jakarta.persistence.EntityManager;

import com.hydra.pica.plataforma_pica.common.audit.AuditConstants;
import com.hydra.pica.plataforma_pica.common.config.AdminConfig.AdminProperties;
import com.hydra.pica.plataforma_pica.common.error.ApiException;
import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import com.hydra.pica.plataforma_pica.common.security.CurrentUserProvider;
import com.hydra.pica.plataforma_pica.user.domain.EstadoGeneral;
import com.hydra.pica.plataforma_pica.user.domain.EstadoUsuario;
import com.hydra.pica.plataforma_pica.user.domain.Modulo;
import com.hydra.pica.plataforma_pica.user.domain.Permiso;
import com.hydra.pica.plataforma_pica.user.domain.Rol;
import com.hydra.pica.plataforma_pica.user.domain.Usuario;
import com.hydra.pica.plataforma_pica.user.domain.UsuarioRol;
import com.hydra.pica.plataforma_pica.user.event.RolesDeUsuarioCambiados;
import com.hydra.pica.plataforma_pica.user.repository.RolRepository;
import com.hydra.pica.plataforma_pica.user.repository.UsuarioRepository;
import com.hydra.pica.plataforma_pica.user.repository.UsuarioRolRepository;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.BeanUtils;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.auditing.AuditingHandler;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * Las reglas de {@link UsuarioRolService#reemplazarRoles}: errores, protecciones y qué filas se dan de baja. Revivir
 * la misma fila (consulta nativa) y las asignaciones a roles dados de baja están en
 * {@code UsuarioRolServiceIntegracionTest}.
 */
@ExtendWith(MockitoExtension.class)
class UsuarioRolServiceTest {

    private static final Instant AHORA = Instant.parse("2026-11-20T15:00:00Z");
    private static final Clock CLOCK = Clock.fixed(AHORA, ZoneOffset.UTC);

    @Mock private UsuarioRepository usuarioRepository;
    @Mock private UsuarioRolRepository usuarioRolRepository;
    @Mock private RolRepository rolRepository;
    @Mock private CurrentUserProvider currentUserProvider;
    @Mock private AuditingHandler auditingHandler;
    @Mock private ApplicationEventPublisher eventos;
    @Mock private EntityManager entityManager;

    private UsuarioRolService servicio;
    private Rol superUsuario;
    private Rol administrador;
    private Rol organizador;
    private Rol arbitro;
    private Rol soporte;
    private Rol participante;

    @BeforeEach
    void preparar() {
        servicio = new UsuarioRolService(usuarioRepository, usuarioRolRepository, rolRepository, currentUserProvider,
                new AdminProperties("admin", "admin@pica.local", null), auditingHandler, eventos, entityManager, CLOCK);
        superUsuario = rol(1L, "SUPER_USUARIO", "ROL_ASIGNAR");
        superUsuario.setEsSistema(true);
        administrador = rol(2L, "ADMINISTRADOR", "ROL_ASIGNAR");
        organizador = rol(3L, "ORGANIZADOR");
        arbitro = rol(4L, "ARBITRO");
        soporte = rol(5L, "SOPORTE");
        participante = rol(6L, "PARTICIPANTE");
    }

    // --- reemplazo ---------------------------------------------------------------

    @Test
    void listaVaciaLoDejaSinRolesYLosRepetidosCuentanUnaVez() {
        Usuario juan = usuario(10L, "juan", EstadoUsuario.ACTIVO, participante);
        UsuarioRol asignacionVieja = juan.getRoles().iterator().next();
        when(usuarioRepository.findById(10L)).thenReturn(Optional.of(juan));
        existen(soporte);
        guardaLasAsignaciones();

        servicio.reemplazarRoles(10L, List.of(5L, 5L));
        List<String> conSoporte = nombres(juan);
        servicio.reemplazarRoles(10L, List.of());

        assertThat(conSoporte).containsExactly("SOPORTE");
        assertThat(nombres(juan)).isEmpty();
        assertThat(asignacionVieja.getEliminadoEn()).isEqualTo(AHORA);
        assertThat(asignacionVieja.getEliminadoPor()).isEqualTo(AuditConstants.SISTEMA);
    }

    @Test
    void marcaAlUsuarioComoModificadoSoloSiCambiaAlgo() {
        Usuario juan = usuario(10L, "juan", EstadoUsuario.ACTIVO, participante);
        when(usuarioRepository.findById(10L)).thenReturn(Optional.of(juan));
        existen(participante);

        Usuario resultado = servicio.reemplazarRoles(10L, List.of(6L));

        assertThat(resultado).isSameAs(juan);
        assertThat(nombres(juan)).containsExactly("PARTICIPANTE");
        verify(usuarioRepository, never()).saveAndFlush(any());
        verifyNoInteractions(auditingHandler, eventos);
    }

    @Test
    void cambiarLosRolesGuardaAlUsuarioComoModificadoYAvisa() {
        Usuario juan = usuario(10L, "juan", EstadoUsuario.ACTIVO, participante);
        when(usuarioRepository.findById(10L)).thenReturn(Optional.of(juan));
        existen(participante, soporte);
        guardaLasAsignaciones();

        servicio.reemplazarRoles(10L, List.of(6L, 5L));

        assertThat(nombres(juan)).containsExactlyInAnyOrder("PARTICIPANTE", "SOPORTE");
        verify(auditingHandler).markModified(juan);
        verify(usuarioRepository).saveAndFlush(juan);
        verify(eventos).publishEvent(new RolesDeUsuarioCambiados(10L));
    }

    // --- errores -----------------------------------------------------------------

    @Test
    void usuarioInexistenteODadoDeBajaDa404() {
        // al dado de baja findById no lo trae: lo esconde @SQLRestriction (UserRepositoriesTest)
        when(usuarioRepository.findById(10L)).thenReturn(Optional.empty());

        assertError(() -> servicio.reemplazarRoles(10L, List.of()), HttpStatus.NOT_FOUND,
                CodigoError.USUARIO_NO_ENCONTRADO);
    }

    @Test
    void unRolInexistenteDa404YNoCambiaNada() {
        Usuario juan = usuario(10L, "juan", EstadoUsuario.ACTIVO, participante);
        when(usuarioRepository.findById(10L)).thenReturn(Optional.of(juan));
        existen(soporte);
        when(rolRepository.findById(999L)).thenReturn(Optional.empty());

        assertError(() -> servicio.reemplazarRoles(10L, List.of(5L, 999L)), HttpStatus.NOT_FOUND,
                CodigoError.ROL_NO_ENCONTRADO);
        assertThat(nombres(juan)).containsExactly("PARTICIPANTE");
        verifyNoInteractions(eventos);
    }

    @ParameterizedTest
    @EnumSource(value = EstadoUsuario.class, names = {"BLOQUEADO", "PENDIENTE_VERIFICACION"})
    void usuarioQueNoEstaActivoDa409(EstadoUsuario estado) {
        when(usuarioRepository.findById(10L)).thenReturn(Optional.of(usuario(10L, "juan", estado, participante)));
        existen(soporte);

        assertError(() -> servicio.reemplazarRoles(10L, List.of(5L)), HttpStatus.CONFLICT,
                CodigoError.USUARIO_NO_ACTIVO);
    }

    @Test
    void agregarUnRolInactivoDa409PeroSiYaLoTeniaSeConserva() {
        soporte.setEstado(EstadoGeneral.INACTIVO);
        arbitro.setEstado(EstadoGeneral.INACTIVO);
        Usuario juan = usuario(10L, "juan", EstadoUsuario.ACTIVO, participante, soporte);
        when(usuarioRepository.findById(10L)).thenReturn(Optional.of(juan));
        existen(participante, soporte, arbitro, organizador);
        guardaLasAsignaciones();

        assertError(() -> servicio.reemplazarRoles(10L, List.of(6L, 5L, 4L)), HttpStatus.CONFLICT,
                CodigoError.ROL_INACTIVO);
        servicio.reemplazarRoles(10L, List.of(5L, 3L));

        assertThat(nombres(juan)).containsExactlyInAnyOrder("SOPORTE", "ORGANIZADOR");
    }

    // --- protecciones ------------------------------------------------------------

    @Test
    void nadiePuedeDarNiQuitarUnRolConPermisosQueNoTiene() {
        Set<String> propios = Set.of("USUARIO_VER", "ROL_ASIGNAR");
        Stream<Rol> roles = Stream.of(rol(20L, "ZETA", "ROL_CREAR"), rol(21L, "ALFA", "PARAMETRO_ADMINISTRAR"),
                rol(22L, "BETA", "USUARIO_VER"));

        assertThatThrownBy(() -> UsuarioRolService.validarQuePuedeAsignar(propios, roles))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.SIN_PERMISO);
                    assertThat(e.getPropiedades()).containsEntry("roles", List.of("ALFA", "ZETA"));
                });
    }

    @Test
    void unRolConPermisosPropiosOSinPermisosSePuedeAsignar() {
        Set<String> propios = Set.of("USUARIO_VER", "ROL_ASIGNAR");
        Stream<Rol> roles = Stream.of(rol(22L, "BETA", "USUARIO_VER", "ROL_ASIGNAR"), rol(23L, "VACIO"));

        assertThatCode(() -> UsuarioRolService.validarQuePuedeAsignar(propios, roles)).doesNotThrowAnyException();
    }

    @Test
    void alAdminDelSistemaNoSeLeQuitaSuperUsuarioPeroSeLeAgreganOtros() {
        Usuario admin = usuario(1L, "admin", EstadoUsuario.ACTIVO, superUsuario);
        when(usuarioRepository.findById(1L)).thenReturn(Optional.of(admin));
        when(currentUserProvider.getPermisos()).thenReturn(Set.of("ROL_ASIGNAR"));
        existen(superUsuario, administrador, soporte);
        guardaLasAsignaciones();

        assertError(() -> servicio.reemplazarRoles(1L, List.of()), HttpStatus.FORBIDDEN,
                CodigoError.USUARIO_PROTEGIDO);
        assertError(() -> servicio.reemplazarRoles(1L, List.of(2L)), HttpStatus.FORBIDDEN,
                CodigoError.USUARIO_PROTEGIDO);
        servicio.reemplazarRoles(1L, List.of(1L, 5L));

        assertThat(nombres(admin)).containsExactlyInAnyOrder("SUPER_USUARIO", "SOPORTE");
    }

    @Test
    void unoNoSePuedeQuitarElUltimoRolConRolAsignar() {
        Usuario yo = usuario(10L, "juan", EstadoUsuario.ACTIVO, administrador, participante);
        when(usuarioRepository.findById(10L)).thenReturn(Optional.of(yo));
        when(currentUserProvider.getCurrentUserId()).thenReturn(Optional.of(10L));
        when(currentUserProvider.getPermisos()).thenReturn(Set.of("ROL_ASIGNAR"));
        existen(participante, superUsuario);
        guardaLasAsignaciones();

        assertError(() -> servicio.reemplazarRoles(10L, List.of(6L)), HttpStatus.FORBIDDEN,
                CodigoError.ULTIMO_ASIGNADOR);
        // cambiarlo por otro rol que también asigna sí se puede
        servicio.reemplazarRoles(10L, List.of(1L));

        assertThat(nombres(yo)).containsExactly("SUPER_USUARIO");
    }

    @Test
    void aOtroUsuarioSiSeLeQuitaElUltimoRolConRolAsignar() {
        Usuario otro = usuario(11L, "ana", EstadoUsuario.ACTIVO, administrador);
        when(usuarioRepository.findById(11L)).thenReturn(Optional.of(otro));
        when(currentUserProvider.getCurrentUserId()).thenReturn(Optional.of(10L));
        when(currentUserProvider.getPermisos()).thenReturn(Set.of("ROL_ASIGNAR"));
        existen(participante);
        guardaLasAsignaciones();

        servicio.reemplazarRoles(11L, List.of(6L));

        assertThat(nombres(otro)).containsExactly("PARTICIPANTE");
    }

    // --- ayudas ------------------------------------------------------------------

    private void existen(Rol... roles) {
        for (Rol rol : roles) {
            when(rolRepository.findById(rol.getId())).thenReturn(Optional.of(rol));
        }
    }

    /** Ninguna fila para revivir: cada rol nuevo se guarda como asignación nueva. */
    private void guardaLasAsignaciones() {
        when(usuarioRolRepository.save(any(UsuarioRol.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    private static List<String> nombres(Usuario usuario) {
        return usuario.getRoles().stream().map(asignacion -> asignacion.getRol().getNombre()).toList();
    }

    private static Usuario usuario(Long id, String username, EstadoUsuario estado, Rol... roles) {
        Usuario usuario = new Usuario();
        ReflectionTestUtils.setField(usuario, "id", id);
        usuario.setUsername(username);
        usuario.setEstado(estado);
        for (Rol rol : roles) {
            UsuarioRol asignacion = new UsuarioRol(usuario, rol);
            asignacion.setAsignadoEn(AHORA.minusSeconds(3600));
            usuario.getRoles().add(asignacion);
        }
        return usuario;
    }

    private static Rol rol(Long id, String nombre, String... permisos) {
        Rol rol = new Rol();
        ReflectionTestUtils.setField(rol, "id", id);
        rol.setNombre(nombre);
        rol.setEstado(EstadoGeneral.ACTIVO);
        long permisoId = 1;
        for (String codigo : permisos) {
            Permiso permiso = BeanUtils.instantiateClass(Permiso.class);
            ReflectionTestUtils.setField(permiso, "id", permisoId++);
            ReflectionTestUtils.setField(permiso, "codigo", codigo);
            ReflectionTestUtils.setField(permiso, "modulo", Modulo.ROLES);
            rol.getPermisos().add(permiso);
        }
        return rol;
    }

    private static void assertError(ThrowingCallable llamada, HttpStatus status, CodigoError codigo) {
        assertThatThrownBy(llamada)
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(status);
                    assertThat(e.getCodigo()).isEqualTo(codigo);
                });
    }
}
