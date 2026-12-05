package com.hydra.pica.plataforma_pica.user.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;

import jakarta.persistence.EntityManager;

import com.hydra.pica.plataforma_pica.TestcontainersConfiguration;
import com.hydra.pica.plataforma_pica.common.audit.AuditConstants;
import com.hydra.pica.plataforma_pica.common.error.ApiException;
import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import com.hydra.pica.plataforma_pica.user.domain.EstadoGeneral;
import com.hydra.pica.plataforma_pica.user.domain.EstadoUsuario;
import com.hydra.pica.plataforma_pica.user.domain.Persona;
import com.hydra.pica.plataforma_pica.user.domain.Usuario;
import com.hydra.pica.plataforma_pica.user.domain.UsuarioRol;
import com.hydra.pica.plataforma_pica.user.dto.FiltroRoles;
import com.hydra.pica.plataforma_pica.user.dto.RolDetalle;
import com.hydra.pica.plataforma_pica.user.dto.RolRequest;
import com.hydra.pica.plataforma_pica.user.dto.RolResumen;
import com.hydra.pica.plataforma_pica.user.repository.PersonaRepository;
import com.hydra.pica.plataforma_pica.user.repository.RolRepository;
import com.hydra.pica.plataforma_pica.user.repository.UsuarioRepository;
import com.hydra.pica.plataforma_pica.user.repository.UsuarioRolRepository;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

/**
 * ABM de roles y sus permisos contra Postgres, con el seed de V2 y V4. Lo que más interesa acá es lo que un mock
 * no muestra: las consultas nativas que saltan el @SQLRestriction (listado, detalle y reactivación
 * de eliminados, nombre único contando eliminados) y que la baja de un rol se note en los permisos.
 * Cada test hace rollback al terminar.
 */
@SpringBootTest
@ActiveProfiles("dev")
@Import(TestcontainersConfiguration.class)
@Transactional
class RolServiceIntegracionTest {

    private static final String[] PERMISOS_SOPORTE = {
            "CANCELACION_REVISAR", "RECLAMO_RESOLVER", "AUDITORIA_VER", "USUARIO_VER", "USUARIO_BLOQUEAR",
            "ALERTA_FRAUDE_REVISAR", "RIFA_ADMINISTRAR"};

    private static final FiltroRoles SIN_FILTRO = new FiltroRoles(null, null, null);
    private static final PageRequest PRIMERA_PAGINA = PageRequest.of(0, 20, Sort.by("id"));

    @Autowired private RolService rolService;
    @Autowired private PermisoService permisoService;
    @Autowired private RolRepository rolRepository;
    @Autowired private UsuarioRepository usuarioRepository;
    @Autowired private UsuarioRolRepository usuarioRolRepository;
    @Autowired private PersonaRepository personaRepository;
    @Autowired private EntityManager entityManager;

    // --- listado ------------------------------------------------------------

    @Test
    void listaLosRolesDelSeedEnOrden() {
        Page<RolResumen> pagina = rolService.listar(SIN_FILTRO, PRIMERA_PAGINA);

        assertThat(pagina.getContent()).extracting(RolResumen::nombre)
                .containsExactly("SUPER_USUARIO", "ADMINISTRADOR", "ORGANIZADOR", "ARBITRO", "SOPORTE", "PARTICIPANTE");
        assertThat(pagina.getContent()).filteredOn(RolResumen::esSistema)
                .extracting(RolResumen::nombre).containsExactly("SUPER_USUARIO");
        assertThat(pagina.getContent()).noneMatch(RolResumen::eliminado);
    }

    @Test
    void cantidadUsuariosCuentaAsignacionesVigentesDeUsuariosNoEliminados() {
        RolDetalle veedor = rolService.crear(new RolRequest("VEEDOR", "Veedor", null, null));
        usuarioCon("activo", "VEEDOR");
        Usuario bloqueado = usuarioCon("bloqueado", "VEEDOR");
        Usuario eliminado = usuarioCon("eliminado", "VEEDOR");
        Usuario sinElRol = usuarioCon("revocado", "VEEDOR");

        bloqueado.setEstado(EstadoUsuario.BLOQUEADO);
        eliminado.setEliminadoEn(Instant.now());
        UsuarioRol asignacion = usuarioRolRepository.findByUsuarioId(sinElRol.getId()).getFirst();
        asignacion.setEliminadoEn(Instant.now());
        entityManager.flush();
        entityManager.clear();

        assertThat(rolService.listar(new FiltroRoles("VEEDOR", null, null), PRIMERA_PAGINA).getContent())
                .singleElement()
                .extracting(RolResumen::cantidadUsuarios).isEqualTo(2L);
        assertThat(rolService.detalle(veedor.id()).cantidadUsuarios()).isEqualTo(2L);
    }

    @Test
    void filtraPorTextoEnNombreONombreAmigableSinDistinguirMayusculas() {
        assertThat(nombres(new FiltroRoles("arbi", null, null))).containsExactly("ARBITRO");
        // solo el nombre amigable lleva tilde
        assertThat(nombres(new FiltroRoles("Árbi", null, null))).containsExactly("ARBITRO");
        assertThat(nombres(new FiltroRoles("super usu", null, null))).containsExactly("SUPER_USUARIO");
        assertThat(nombres(new FiltroRoles("   ", null, null))).hasSize(6);
        // un % no es comodín
        assertThat(nombres(new FiltroRoles("%", null, null))).isEmpty();
    }

    @Test
    void filtraPorEstadoYSoloMuestraEliminadosSiSePide() {
        rolService.crear(new RolRequest("VEEDOR", "Veedor", null, EstadoGeneral.INACTIVO));
        RolDetalle observador = rolService.crear(new RolRequest("OBSERVADOR", "Observador", null, null));
        rolService.eliminar(observador.id());
        entityManager.flush();

        assertThat(nombres(new FiltroRoles(null, EstadoGeneral.INACTIVO, null))).containsExactly("VEEDOR");
        assertThat(nombres(SIN_FILTRO)).doesNotContain("OBSERVADOR");
        assertThat(rolService.listar(new FiltroRoles("OBSERVADOR", null, true), PRIMERA_PAGINA).getContent())
                .singleElement()
                .satisfies(rol -> assertThat(rol.eliminado()).isTrue());
    }

    @Test
    void paginaYOrdenaPorLosCamposDelContrato() {
        Page<RolResumen> pagina = rolService.listar(SIN_FILTRO, PageRequest.of(0, 2, Sort.by(Sort.Direction.DESC, "nombre")));

        assertThat(pagina.getContent()).extracting(RolResumen::nombre).containsExactly("SUPER_USUARIO", "SOPORTE");
        assertThat(pagina.getTotalElements()).isEqualTo(6);
        assertThat(pagina.getTotalPages()).isEqualTo(3);

        assertThat(rolService.listar(SIN_FILTRO, PageRequest.of(0, 1, Sort.by("nombreAmigable"))).getContent())
                .extracting(RolResumen::nombre).containsExactly("ADMINISTRADOR");
    }

    // --- detalle ------------------------------------------------------------

    @Test
    void detalleDeUnRolEliminadoLoMuestraComoEliminado() {
        Long id = idDe("SOPORTE");
        rolService.eliminar(id);
        entityManager.flush();
        entityManager.clear();

        RolDetalle soporte = rolService.detalle(id);
        assertThat(soporte.eliminado()).isTrue();
        assertThat(soporte.eliminadoEn()).isNotNull();
    }

    // --- alta y modificación --------------------------------------------------

    @Test
    void crearConElNombreDeOtroRolDa409AunqueEsteDadoDeBaja() {
        assertCodigo(() -> rolService.crear(new RolRequest("ARBITRO", "Otro árbitro", null, null)),
                HttpStatus.CONFLICT, CodigoError.ROL_DUPLICADO);

        rolService.eliminar(idDe("SOPORTE"));
        entityManager.flush();
        entityManager.clear();

        assertThatThrownBy(() -> rolService.crear(new RolRequest("SOPORTE", "Soporte nuevo", null, null)))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("reactivalo")
                .extracting("codigo").isEqualTo(CodigoError.ROL_DUPLICADO);
    }

    @Test
    void modificarCambiaTodosLosCampos() {
        RolDetalle veedor = rolService.crear(new RolRequest("VEEDOR", "Veedor", "Mira", null));

        RolDetalle modificado = rolService.modificar(veedor.id(),
                new RolRequest("OBSERVADOR", "Observador", null, EstadoGeneral.INACTIVO));

        assertThat(modificado.nombre()).isEqualTo("OBSERVADOR");
        assertThat(modificado.nombreAmigable()).isEqualTo("Observador");
        assertThat(modificado.descripcion()).isNull();
        assertThat(modificado.estado()).isEqualTo(EstadoGeneral.INACTIVO);
        assertThat(modificado.modificadoEn()).isAfterOrEqualTo(veedor.modificadoEn());
    }

    // --- baja y reactivación ------------------------------------------------

    @Test
    void laBajaLeSacaLosPermisosASusUsuariosYReactivarSeLosDevuelve() {
        Usuario usuario = usuarioCon("admin2", "ADMINISTRADOR");
        Long id = idDe("ADMINISTRADOR");
        assertThat(permisoService.permisosDe(usuario.getId())).hasSize(21);

        rolService.eliminar(id);
        entityManager.flush();
        entityManager.clear();
        assertThat(permisoService.permisosDe(usuario.getId())).isEmpty();
        assertThat(nombres(SIN_FILTRO)).doesNotContain("ADMINISTRADOR");

        RolDetalle reactivado = rolService.reactivar(id);
        entityManager.clear();
        assertThat(reactivado.eliminado()).isFalse();
        assertThat(reactivado.cantidadUsuarios()).isEqualTo(1L);
        assertThat(permisoService.permisosDe(usuario.getId())).hasSize(21);
        assertThat(nombres(SIN_FILTRO)).contains("ADMINISTRADOR");
    }

    @Test
    void losRolesDeUnUsuarioNoIncluyenLosDadosDeBajaHastaQueSeReactivan() {
        Usuario usuario = usuarioCon("arbitro1", "ARBITRO");
        Long id = idDe("ARBITRO");
        rolService.eliminar(id);
        entityManager.flush();
        entityManager.clear();

        // antes tiraba EntityNotFoundException al leer el rol dado de baja
        assertThat(usuarioRepository.findById(usuario.getId()).orElseThrow().getRoles()).isEmpty();

        rolService.reactivar(id);
        entityManager.clear();
        assertThat(usuarioRepository.findById(usuario.getId()).orElseThrow().getRoles())
                .extracting(asignacion -> asignacion.getRol().getNombre())
                .containsExactly("ARBITRO");
    }

    // --- permisos (PICA-126) -------------------------------------------------

    @Test
    void cambiarLosPermisosDeUnRolCambiaLoQuePuedenHacerSusUsuarios() {
        Usuario usuario = usuarioCon("soporte1", "SOPORTE");
        Long id = idDe("SOPORTE");
        assertThat(permisoService.permisosDe(usuario.getId()))
                .containsExactlyInAnyOrder(PERMISOS_SOPORTE);

        RolDetalle soporte = rolService.reemplazarPermisos(id, List.of("PERSONA_VER", "USUARIO_VER"));
        entityManager.clear();

        // en el orden del catálogo, no en el que llegaron
        assertThat(soporte.permisos()).containsExactly("USUARIO_VER", "PERSONA_VER");
        assertThat(permisoService.permisosDe(usuario.getId())).containsExactlyInAnyOrder("USUARIO_VER", "PERSONA_VER");

        // reemplaza, no suma
        rolService.reemplazarPermisos(id, List.of("ROL_VER"));
        entityManager.clear();
        assertThat(permisoService.permisosDe(usuario.getId())).containsExactly("ROL_VER");
    }

    @Test
    void cambiarLosPermisosQuedaEnLaAuditoriaDelRol() {
        Long id = idDe("SOPORTE");
        Instant antes = rolService.detalle(id).modificadoEn();
        entityManager.clear();

        rolService.reemplazarPermisos(id, List.of("USUARIO_VER"));
        entityManager.clear();

        // se lee de la base: la colección sola no marca al rol como modificado
        assertThat(rolService.detalle(id).modificadoEn()).isAfter(antes);
    }

    // PICA-546: sin esto, un permiso quitado seguía valiendo en los access tokens ya emitidos hasta que vencían
    @Test
    void cambiarLosPermisosOInactivarOBajarUnRolCortaLosTokensDeSusUsuariosYNoLosDeOtros() {
        Usuario deSoporte = usuarioCon("soporte_tok", "SOPORTE");
        Usuario otro = usuarioCon("arbitro_tok", "ARBITRO");
        Long id = idDe("SOPORTE");

        rolService.reemplazarPermisos(id, List.of("USUARIO_VER"));
        entityManager.clear();
        assertThat(versionDeSesion(deSoporte)).isEqualTo(1);
        assertThat(versionDeSesion(otro)).isZero();

        rolService.eliminar(id);
        entityManager.flush();
        entityManager.clear();
        assertThat(versionDeSesion(deSoporte)).isEqualTo(2);
        assertThat(versionDeSesion(otro)).isZero();
    }

    // --- ayudas -------------------------------------------------------------

    private long versionDeSesion(Usuario usuario) {
        return ((Number) entityManager.createNativeQuery("SELECT version_sesion FROM usuario WHERE id = :id")
                .setParameter("id", usuario.getId()).getSingleResult()).longValue();
    }

    private List<String> nombres(FiltroRoles filtro) {
        return rolService.listar(filtro, PRIMERA_PAGINA).getContent().stream().map(RolResumen::nombre).toList();
    }

    private Long idDe(String nombre) {
        return rolRepository.findByNombre(nombre).orElseThrow().getId();
    }

    private static void assertCodigo(ThrowingCallable llamada,
                                     HttpStatus status, CodigoError codigo) {
        assertThatThrownBy(llamada)
                .isInstanceOf(ApiException.class)
                .satisfies(e -> {
                    assertThat(((ApiException) e).getStatus()).isEqualTo(status);
                    assertThat(((ApiException) e).getCodigo()).isEqualTo(codigo);
                });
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
        return usuario;
    }
}
