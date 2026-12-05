package com.hydra.pica.plataforma_pica.user.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;

import com.hydra.pica.plataforma_pica.common.config.RelojConfig;
import com.hydra.pica.plataforma_pica.TestcontainersConfiguration;
import com.hydra.pica.plataforma_pica.common.config.AdminConfig;
import com.hydra.pica.plataforma_pica.common.config.JpaAuditingConfig;
import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import com.hydra.pica.plataforma_pica.common.error.ConflictoException;
import com.hydra.pica.plataforma_pica.common.error.ProhibidoException;
import com.hydra.pica.plataforma_pica.common.security.SecurityContextCurrentUserProvider;
import com.hydra.pica.plataforma_pica.control.service.AuditoriaService;
import com.hydra.pica.plataforma_pica.control.service.BloqueoService;
import com.hydra.pica.plataforma_pica.user.domain.EstadoGeneral;
import com.hydra.pica.plataforma_pica.user.domain.EstadoUsuario;
import com.hydra.pica.plataforma_pica.user.domain.Persona;
import com.hydra.pica.plataforma_pica.user.domain.Permiso;
import com.hydra.pica.plataforma_pica.user.domain.Usuario;
import com.hydra.pica.plataforma_pica.user.domain.UsuarioRol;
import com.hydra.pica.plataforma_pica.user.dto.UsuarioDetalle;
import com.hydra.pica.plataforma_pica.user.dto.UsuarioUpdateRequest;
import com.hydra.pica.plataforma_pica.user.dto.UsuarioUpdateRequest.EstadoEditable;
import com.hydra.pica.plataforma_pica.user.repository.PermisoRepository;
import com.hydra.pica.plataforma_pica.user.repository.PersonaRepository;
import com.hydra.pica.plataforma_pica.user.repository.RolRepository;
import com.hydra.pica.plataforma_pica.user.repository.UsuarioRepository;
import com.hydra.pica.plataforma_pica.user.repository.UsuarioRolRepository;
import jakarta.persistence.EntityManager;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * Modificar, baja y reactivar de un usuario (PICA-116) contra Postgres real. Lo que con mocks no se
 * ve: el {@code @SQLRestriction} escondiendo o no a usuarios y personas eliminados, y que los nombres
 * de los índices únicos sean los que {@code UsuarioEdicionService} traduce a 409.
 */
@DataJpaTest(properties = "app.admin.username=admin")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({
        RelojConfig.class,
        JpaAuditingConfig.class,
        SecurityContextCurrentUserProvider.class,
        TestcontainersConfiguration.class,
        AdminConfig.class,
        UsuarioEdicionService.class,
        PermisoService.class,
        BloqueoService.class,
        AuditoriaService.class
})
class UsuarioEdicionServiceIntegracionTest {

    @MockitoBean
    private PasswordEncoder passwordEncoder;

    private final UsuarioEdicionService servicio;
    private final PersonaRepository personaRepository;
    private final UsuarioRepository usuarioRepository;
    private final EntityManager entityManager;

    @Autowired private RolRepository rolRepository;
    @Autowired private UsuarioRolRepository usuarioRolRepository;
    @Autowired private PermisoRepository permisoRepository;

    @AfterEach
    void salir() {
        SecurityContextHolder.clearContext();
    }

    @Autowired
    UsuarioEdicionServiceIntegracionTest(
            UsuarioEdicionService servicio,
            PersonaRepository personaRepository,
            UsuarioRepository usuarioRepository,
            EntityManager entityManager) {
        this.servicio = servicio;
        this.personaRepository = personaRepository;
        this.usuarioRepository = usuarioRepository;
        this.entityManager = entityManager;
    }

    // --- permisos del usuario que se toca -----------------------------------------

    // bloqueado o sin verificar también: si no, se lo bloqueaba por un minuto, se le reseteaba la clave y al vencer
    // el bloqueo se entraba como él
    @ParameterizedTest
    @EnumSource(value = EstadoUsuario.class, names = {"ACTIVO", "BLOQUEADO", "PENDIENTE_VERIFICACION"})
    @DisplayName("un Administrador no le resetea la clave ni le cambia el mail a un Super Usuario: 403 SIN_PERMISO")
    void administradorNoTomaUnSuperUsuario(EstadoUsuario estado) {
        Usuario superUsuario = usuario("edicion.super", persona("Sara", "Super", "70000001"), estado);
        UsuarioRol asignacion = new UsuarioRol(superUsuario, rolRepository.findByNombre("SUPER_USUARIO").orElseThrow());
        asignacion.setAsignadoEn(Instant.now());
        asignacion.setAsignadoPor("test");
        usuarioRolRepository.saveAndFlush(asignacion);
        // los permisos de ADMINISTRADOR en el seed: todos menos crear, editar y eliminar roles
        List<String> deAdministrador = permisoRepository.findAllByOrderByIdAsc().stream()
                .map(Permiso::getCodigo)
                .filter(codigo -> !List.of("ROL_CREAR", "ROL_EDITAR", "ROL_ELIMINAR").contains(codigo))
                .toList();
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken("999999", null,
                deAdministrador.stream().map(SimpleGrantedAuthority::new).toList()));

        assertThatThrownBy(() -> servicio.resetearPassword(superUsuario.getId(), "Temporal1"))
                .isInstanceOfSatisfying(ProhibidoException.class, e -> {
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.SIN_PERMISO);
                    assertThat(e.getPropiedades()).containsEntry("permisos",
                            List.of("ROL_CREAR", "ROL_EDITAR", "ROL_ELIMINAR"));
                });
        assertThatThrownBy(() -> servicio.modificar(superUsuario.getId(),
                pedido("edicion.super", "otro.mail@example.com", superUsuario.getPersona().getId())))
                .isInstanceOf(ProhibidoException.class)
                .extracting("codigo").isEqualTo(CodigoError.SIN_PERMISO);
        entityManager.clear();
        assertThat(usuarioRepository.findById(superUsuario.getId()).orElseThrow().getEmail())
                .isEqualTo("edicion.super@example.com");
    }

    // --- reactivar y baja --------------------------------------------------------

    @Test
    @DisplayName("reactivar: trae de vuelta al usuario y a su persona, que estaban dados de baja")
    void reactivarUsuarioYPersonaEliminados() {
        Persona persona = persona("Ana", "Gómez", "70000001");
        Usuario usuario = usuario("edicion.reactivar", persona, EstadoUsuario.BLOQUEADO);
        persona.setEliminadoEn(Instant.now());
        usuario.setEliminadoEn(Instant.now());
        personaRepository.saveAndFlush(persona);
        usuarioRepository.saveAndFlush(usuario);
        entityManager.clear();
        assertThat(usuarioRepository.findById(usuario.getId())).isEmpty();
        assertThat(personaRepository.findById(persona.getId())).isEmpty();

        UsuarioDetalle detalle = servicio.reactivar(usuario.getId());
        entityManager.flush();
        entityManager.clear();

        assertThat(detalle.eliminado()).isFalse();
        assertThat(detalle.estado()).isEqualTo(EstadoUsuario.BLOQUEADO);
        assertThat(usuarioRepository.findById(usuario.getId())).isPresent();
        assertThat(personaRepository.findById(persona.getId())).isPresent();
    }

    @Test
    @DisplayName("eliminar: es idempotente y después un PUT sobre el usuario da 404")
    void eliminarDosVeces() {
        Usuario usuario = usuario("edicion.baja", persona("Luis", "Ruiz", "70000002"), EstadoUsuario.ACTIVO);
        entityManager.clear();

        servicio.eliminar(usuario.getId());
        entityManager.flush();
        entityManager.clear();
        servicio.eliminar(usuario.getId());
        // el segundo eliminar lo cargó (con su baja) en la sesión: sin limpiar, findById devolvería esa copia
        entityManager.clear();

        assertThat(usuarioRepository.findById(usuario.getId())).isEmpty();
        assertThat(usuarioRepository.findByIdIncluyendoEliminados(usuario.getId()))
                .get().extracting(Usuario::getEliminadoEn).isNotNull();
        // la consulta nativa de arriba también lo dejó cargado en la sesión: el PUT lo vería como vivo
        entityManager.clear();
        assertThatThrownBy(() -> servicio.modificar(usuario.getId(), pedido("edicion.baja", "edicion.baja@example.com",
                usuario.getPersona().getId())))
                .hasMessageContaining("No existe el usuario");
    }

    // --- modificar ---------------------------------------------------------------

    @Test
    @DisplayName("modificar: username o email de un usuario eliminado siguen ocupados (409)")
    void usernameYEmailDeEliminadosOcupados() {
        Usuario eliminado = usuario("edicion.viejo", persona("Eli", "Minado", "70000003"), EstadoUsuario.ACTIVO);
        eliminado.setEliminadoEn(Instant.now());
        usuarioRepository.saveAndFlush(eliminado);
        Usuario vivo = usuario("edicion.vivo", persona("Vivo", "Vivo", "70000004"), EstadoUsuario.ACTIVO);
        entityManager.clear();
        Long personaId = vivo.getPersona().getId();

        assertThatThrownBy(() -> servicio.modificar(vivo.getId(),
                pedido("edicion.viejo", "edicion.vivo@example.com", personaId)))
                .isInstanceOfSatisfying(ConflictoException.class,
                        e -> assertThat(e.getCodigo()).isEqualTo(CodigoError.USERNAME_DUPLICADO));
        assertThatThrownBy(() -> servicio.modificar(vivo.getId(),
                pedido("edicion.vivo", "edicion.viejo@example.com", personaId)))
                .isInstanceOfSatisfying(ConflictoException.class,
                        e -> assertThat(e.getCodigo()).isEqualTo(CodigoError.EMAIL_DUPLICADO));
    }

    // --- índices únicos ----------------------------------------------------------

    @Test
    @DisplayName("El índice único de username se llama uq_usuario_username_lower y no distingue mayúsculas")
    void indiceDeUsername() {
        usuario("edicion.dup", persona("Uno", "Uno", "70000006"), EstadoUsuario.ACTIVO);
        Usuario otro = nuevoUsuario("EDICION.DUP", persona("Dos", "Dos", "70000007"), EstadoUsuario.ACTIVO);
        // el email que arma el helper coincidiría con el del primero: con dos violaciones a la vez, cuál
        // reporta Postgres dependería del orden de los índices
        otro.setEmail("otro.distinto@example.com");

        assertThat(constraintDe(otro)).isEqualTo("uq_usuario_username_lower");
    }

    @Test
    @DisplayName("El índice único de email se llama uq_usuario_email_lower")
    void indiceDeEmail() {
        usuario("edicion.mail1", persona("Uno", "Uno", "70000008"), EstadoUsuario.ACTIVO);
        Usuario otro = nuevoUsuario("edicion.mail2", persona("Dos", "Dos", "70000009"), EstadoUsuario.ACTIVO);
        otro.setEmail("EDICION.MAIL1@example.com");

        assertThat(constraintDe(otro)).isEqualTo("uq_usuario_email_lower");
    }

    @Test
    @DisplayName("El índice único de persona se llama uq_usuario_persona_id")
    void indiceDePersona() {
        Persona persona = persona("Uno", "Uno", "70000010");
        usuario("edicion.pers1", persona, EstadoUsuario.ACTIVO);
        Usuario otro = nuevoUsuario("edicion.pers2", persona, EstadoUsuario.ACTIVO);

        assertThat(constraintDe(otro)).isEqualTo("uq_usuario_persona_id");
    }

    // --- helpers -----------------------------------------------------------------

    /** Guarda y devuelve el nombre de la restricción que saltó, como lo lee el servicio. */
    private String constraintDe(Usuario usuario) {
        try {
            usuarioRepository.saveAndFlush(usuario);
        } catch (DataIntegrityViolationException e) {
            Throwable causa = e;
            while (causa != null && !(causa instanceof ConstraintViolationException)) {
                causa = causa.getCause();
            }
            assertThat(causa).as("causa ConstraintViolationException").isNotNull();
            return ((ConstraintViolationException) causa).getConstraintName();
        }
        throw new AssertionError("Se esperaba una violación de un índice único");
    }

    private static UsuarioUpdateRequest pedido(String username, String email, Long personaId) {
        return new UsuarioUpdateRequest(username, email, null, EstadoEditable.ACTIVO, personaId);
    }

    private Persona persona(String nombres, String apellidos, String nroDoc) {
        Persona persona = new Persona();
        persona.setNombres(nombres);
        persona.setApellidos(apellidos);
        persona.setTipoDoc("DNI");
        persona.setNroDoc(nroDoc);
        persona.setEstado(EstadoGeneral.ACTIVO);
        return personaRepository.saveAndFlush(persona);
    }

    private Usuario usuario(String username, Persona persona, EstadoUsuario estado) {
        return usuarioRepository.saveAndFlush(nuevoUsuario(username, persona, estado));
    }

    private static Usuario nuevoUsuario(String username, Persona persona, EstadoUsuario estado) {
        Usuario usuario = new Usuario();
        usuario.setPersona(persona);
        usuario.setUsername(username);
        usuario.setEmail(username.toLowerCase() + "@example.com");
        usuario.setEstado(estado);
        usuario.setEmailVerificado(true);
        return usuario;
    }
}
