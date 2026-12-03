package com.hydra.pica.plataforma_pica.user.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import com.hydra.pica.plataforma_pica.common.error.ApiException;
import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import com.hydra.pica.plataforma_pica.user.domain.EstadoGeneral;
import com.hydra.pica.plataforma_pica.user.domain.Modulo;
import com.hydra.pica.plataforma_pica.user.domain.Permiso;
import com.hydra.pica.plataforma_pica.user.domain.Rol;
import com.hydra.pica.plataforma_pica.user.dto.FiltroRoles;
import com.hydra.pica.plataforma_pica.user.dto.RolDetalle;
import com.hydra.pica.plataforma_pica.user.dto.RolRequest;
import com.hydra.pica.plataforma_pica.user.repository.PermisoRepository;
import com.hydra.pica.plataforma_pica.user.repository.RolRepository;
import com.hydra.pica.plataforma_pica.user.repository.UsuarioRolRepository;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.BeanUtils;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.auditing.AuditingHandler;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * Las reglas de {@link RolService} que se deciden en Java: protecciones, estados, nombres repetidos y el reemplazo
 * de permisos. Las consultas nativas (listado, eliminados, cantidad de usuarios) están en
 * {@code RolServiceIntegracionTest}.
 */
@ExtendWith(MockitoExtension.class)
class RolServiceTest {

    private static final RolRequest VEEDOR = new RolRequest("VEEDOR", "Veedor", null, null);
    private static final Long ID = 7L;

    @Mock private RolRepository rolRepository;
    @Mock private UsuarioRolRepository usuarioRolRepository;
    @Mock private PermisoRepository permisoRepository;
    @Mock private AuditingHandler auditingHandler;

    @InjectMocks
    private RolService rolService;

    @Test
    @DisplayName("Si otra solicitud crea el mismo nombre entre el chequeo y el INSERT: 409, no 500")
    void carreraContraElIndiceUnicoDa409() {
        when(rolRepository.findByNombreIncluyendoEliminados("VEEDOR")).thenReturn(Optional.empty());
        when(rolRepository.saveAndFlush(any(Rol.class))).thenThrow(violacion("uq_rol_nombre"));

        assertThatThrownBy(() -> rolService.crear(VEEDOR))
                .isInstanceOf(ApiException.class)
                .extracting("codigo").isEqualTo(CodigoError.ROL_DUPLICADO);
    }

    @Test
    @DisplayName("Otra violación de integridad no se disfraza de ROL_DUPLICADO")
    void otraViolacionSigueDeLargo() {
        when(rolRepository.findByNombreIncluyendoEliminados("VEEDOR")).thenReturn(Optional.empty());
        when(rolRepository.saveAndFlush(any(Rol.class))).thenThrow(violacion("ck_rol_estado"));

        assertThatThrownBy(() -> rolService.crear(VEEDOR))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    // --- listado y detalle -------------------------------------------------------

    @ParameterizedTest
    @ValueSource(strings = {"descripcion", "nombre_amigable", "cantidadUsuarios"})
    @DisplayName("Ordenar por un campo que no está en el contrato (ni por el nombre de la columna) es 400")
    void ordenarPorUnCampoQueNoEstaEnElContratoDa400(String campo) {
        PageRequest pagina = PageRequest.of(0, 20, Sort.by(campo));

        assertCodigo(() -> rolService.listar(new FiltroRoles(null, null, null), pagina),
                HttpStatus.BAD_REQUEST, CodigoError.VALIDACION);
    }

    @Test
    void detalleDeUnRolQueNoExisteDa404() {
        when(rolRepository.findByIdIncluyendoEliminados(999L)).thenReturn(Optional.empty());

        assertCodigo(() -> rolService.detalle(999L), HttpStatus.NOT_FOUND, CodigoError.ROL_NO_ENCONTRADO);
    }

    // --- alta y modificación -----------------------------------------------------

    @Test
    @DisplayName("El alta deja el rol ACTIVO, sin permisos, con los textos limpios y la descripción en blanco como null")
    void crearArmaUnRolActivoSinPermisos() {
        when(rolRepository.findByNombreIncluyendoEliminados("VEEDOR")).thenReturn(Optional.empty());
        guardaConId();

        RolDetalle veedor = rolService.crear(new RolRequest("VEEDOR", "  Veedor ", "   ", null));

        assertThat(veedor.id()).isEqualTo(ID);
        assertThat(veedor.nombre()).isEqualTo("VEEDOR");
        assertThat(veedor.nombreAmigable()).isEqualTo("Veedor");
        assertThat(veedor.descripcion()).isNull();
        assertThat(veedor.estado()).isEqualTo(EstadoGeneral.ACTIVO);
        assertThat(veedor.esSistema()).isFalse();
        assertThat(veedor.permisos()).isEmpty();
        assertThat(veedor.cantidadUsuarios()).isZero();
    }

    @Test
    void modificarSinEstadoMantieneElQueTenia() {
        when(rolRepository.findById(ID)).thenReturn(Optional.of(rol("VEEDOR", EstadoGeneral.INACTIVO)));
        guardaConId();

        RolDetalle modificado = rolService.modificar(ID, new RolRequest("VEEDOR", "Veedor 2", null, null));

        assertThat(modificado.nombreAmigable()).isEqualTo("Veedor 2");
        assertThat(modificado.estado()).isEqualTo(EstadoGeneral.INACTIVO);
    }

    @Test
    void renombrarAlNombreDeOtroRolDa409() {
        when(rolRepository.findById(ID)).thenReturn(Optional.of(rol("VEEDOR", EstadoGeneral.ACTIVO)));
        when(rolRepository.findByNombreIncluyendoEliminados("ARBITRO"))
                .thenReturn(Optional.of(rol(4L, "ARBITRO", EstadoGeneral.ACTIVO)));

        assertCodigo(() -> rolService.modificar(ID, new RolRequest("ARBITRO", "Veedor", null, null)),
                HttpStatus.CONFLICT, CodigoError.ROL_DUPLICADO);
    }

    @Test
    @DisplayName("Un rol dado de baja que quedó en la sesión no se modifica ni se vuelve a dar de baja: 404")
    void unRolDadoDeBajaNoSeModificaNiSeVuelveABajar() {
        Rol soporte = rol("SOPORTE", EstadoGeneral.ACTIVO);
        soporte.setEliminadoEn(Instant.parse("2026-11-01T00:00:00Z"));
        when(rolRepository.findById(ID)).thenReturn(Optional.of(soporte));

        assertCodigo(() -> rolService.modificar(ID, new RolRequest("SOPORTE", "Soporte", null, null)),
                HttpStatus.NOT_FOUND, CodigoError.ROL_NO_ENCONTRADO);
        assertCodigo(() -> rolService.eliminar(ID), HttpStatus.NOT_FOUND, CodigoError.ROL_NO_ENCONTRADO);
    }

    // --- protecciones ------------------------------------------------------------

    @Test
    void superUsuarioNoSeModificaNiSeDaDeBaja() {
        Rol superUsuario = rol("SUPER_USUARIO", EstadoGeneral.ACTIVO);
        superUsuario.setEsSistema(true);
        when(rolRepository.findById(ID)).thenReturn(Optional.of(superUsuario));

        assertCodigo(() -> rolService.modificar(ID, new RolRequest("SUPER_USUARIO", "Súper", null, null)),
                HttpStatus.FORBIDDEN, CodigoError.ROL_PROTEGIDO);
        assertCodigo(() -> rolService.eliminar(ID), HttpStatus.FORBIDDEN, CodigoError.ROL_PROTEGIDO);
    }

    @Test
    void participanteNoSeRenombraNiSeInactivaNiSeDaDeBaja() {
        when(rolRepository.findById(ID)).thenReturn(Optional.of(rol("PARTICIPANTE", EstadoGeneral.ACTIVO)));

        assertCodigo(() -> rolService.modificar(ID, new RolRequest("JUGADOR", "Participante", null, null)),
                HttpStatus.FORBIDDEN, CodigoError.ROL_PROTEGIDO);
        assertCodigo(() -> rolService.modificar(ID,
                        new RolRequest("PARTICIPANTE", "Participante", null, EstadoGeneral.INACTIVO)),
                HttpStatus.FORBIDDEN, CodigoError.ROL_PROTEGIDO);
        assertCodigo(() -> rolService.eliminar(ID), HttpStatus.FORBIDDEN, CodigoError.ROL_PROTEGIDO);
    }

    @Test
    void aParticipanteSeLePuedenCambiarLosTextos() {
        when(rolRepository.findById(ID)).thenReturn(Optional.of(rol("PARTICIPANTE", EstadoGeneral.ACTIVO)));
        guardaConId();

        RolDetalle participante = rolService.modificar(ID,
                new RolRequest("PARTICIPANTE", "Jugador", "Se inscribe en torneos", null));

        assertThat(participante.nombre()).isEqualTo("PARTICIPANTE");
        assertThat(participante.nombreAmigable()).isEqualTo("Jugador");
        assertThat(participante.descripcion()).isEqualTo("Se inscribe en torneos");
        assertThat(participante.estado()).isEqualTo(EstadoGeneral.ACTIVO);
    }

    // --- reactivación ------------------------------------------------------------

    @Test
    void reactivarUnRolQueNoEstabaDadoDeBajaLoDevuelveIgual() {
        when(rolRepository.findByIdIncluyendoEliminados(ID)).thenReturn(Optional.of(rol("ARBITRO", EstadoGeneral.ACTIVO)));
        guardaConId();

        RolDetalle arbitro = rolService.reactivar(ID);

        assertThat(arbitro.eliminado()).isFalse();
        assertThat(arbitro.nombre()).isEqualTo("ARBITRO");
    }

    @Test
    void reactivarUnRolQueNoExisteDa404() {
        when(rolRepository.findByIdIncluyendoEliminados(999L)).thenReturn(Optional.empty());

        assertCodigo(() -> rolService.reactivar(999L), HttpStatus.NOT_FOUND, CodigoError.ROL_NO_ENCONTRADO);
    }

    // --- permisos ----------------------------------------------------------------

    @Test
    void unaListaVaciaDejaAlRolSinPermisosYLosRepetidosCuentanUnaVez() {
        Rol administrador = rol("ADMINISTRADOR", EstadoGeneral.ACTIVO);
        administrador.getPermisos().add(permiso(5L, "PERSONA_VER"));
        when(rolRepository.findById(ID)).thenReturn(Optional.of(administrador));
        when(permisoRepository.findByCodigoIn(Set.of("USUARIO_VER"))).thenReturn(List.of(permiso(1L, "USUARIO_VER")));
        guardaConId();

        RolDetalle sinPermisos = rolService.reemplazarPermisos(ID, List.of());
        RolDetalle conUno = rolService.reemplazarPermisos(ID, List.of("USUARIO_VER", "USUARIO_VER"));

        assertThat(sinPermisos.permisos()).isEmpty();
        assertThat(conUno.permisos()).containsExactly("USUARIO_VER");
    }

    @Test
    @DisplayName("Un permiso que no existe: 404 con los que faltan en 'invalidos' y el rol queda como estaba")
    void unPermisoQueNoExisteDa404ConLosQueFaltanYNoCambiaNada() {
        Rol soporte = rol("SOPORTE", EstadoGeneral.ACTIVO);
        soporte.getPermisos().add(permiso(19L, "CANCELACION_REVISAR"));
        when(rolRepository.findById(ID)).thenReturn(Optional.of(soporte));
        when(permisoRepository.findByCodigoIn(Set.of("USUARIO_VER", "PROYECTO_VER", "CONVOCATORIA_VER")))
                .thenReturn(List.of(permiso(1L, "USUARIO_VER")));

        assertThatThrownBy(() -> rolService.reemplazarPermisos(ID,
                        List.of("USUARIO_VER", "PROYECTO_VER", "CONVOCATORIA_VER")))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.PERMISO_NO_ENCONTRADO);
                    assertThat(e.getPropiedades()).containsEntry("invalidos", List.of("PROYECTO_VER", "CONVOCATORIA_VER"));
                });
        assertThat(soporte.getPermisos()).extracting(Permiso::getCodigo).containsExactly("CANCELACION_REVISAR");
    }

    @Test
    void aSuperUsuarioNoSeLeCambianLosPermisos() {
        Rol superUsuario = rol("SUPER_USUARIO", EstadoGeneral.ACTIVO);
        superUsuario.setEsSistema(true);
        when(rolRepository.findById(ID)).thenReturn(Optional.of(superUsuario));

        assertCodigo(() -> rolService.reemplazarPermisos(ID, List.of("USUARIO_VER")),
                HttpStatus.FORBIDDEN, CodigoError.ROL_PROTEGIDO);
    }

    @Test
    void aUnRolInactivoNoSeLeCambianLosPermisos() {
        when(rolRepository.findById(ID)).thenReturn(Optional.of(rol("VEEDOR", EstadoGeneral.INACTIVO)));

        assertCodigo(() -> rolService.reemplazarPermisos(ID, List.of("USUARIO_VER")),
                HttpStatus.CONFLICT, CodigoError.ROL_INACTIVO);
    }

    @Test
    @DisplayName("Un rol dado de baja no aparece por findById (lo esconde @SQLRestriction): 404")
    void aUnRolDadoDeBajaNoSeLeCambianLosPermisos() {
        when(rolRepository.findById(ID)).thenReturn(Optional.empty());

        assertCodigo(() -> rolService.reemplazarPermisos(ID, List.of("USUARIO_VER")),
                HttpStatus.NOT_FOUND, CodigoError.ROL_NO_ENCONTRADO);
    }

    @Test
    void aParticipanteSeLePuedenCambiarLosPermisos() {
        when(rolRepository.findById(ID)).thenReturn(Optional.of(rol("PARTICIPANTE", EstadoGeneral.ACTIVO)));
        when(permisoRepository.findByCodigoIn(Set.of("PERSONA_VER"))).thenReturn(List.of(permiso(5L, "PERSONA_VER")));
        guardaConId();

        RolDetalle participante = rolService.reemplazarPermisos(ID, List.of("PERSONA_VER"));

        assertThat(participante.permisos()).containsExactly("PERSONA_VER");
    }

    // --- ayudas ------------------------------------------------------------------

    /** El saveAndFlush devuelve el mismo rol, con el id que le pondría la base si no lo tiene. */
    private void guardaConId() {
        when(rolRepository.saveAndFlush(any(Rol.class))).thenAnswer(inv -> {
            Rol rol = inv.getArgument(0);
            if (rol.getId() == null) {
                ReflectionTestUtils.setField(rol, "id", ID);
            }
            return rol;
        });
    }

    private static Rol rol(String nombre, EstadoGeneral estado) {
        return rol(ID, nombre, estado);
    }

    private static Rol rol(Long id, String nombre, EstadoGeneral estado) {
        Rol rol = new Rol();
        ReflectionTestUtils.setField(rol, "id", id);
        rol.setNombre(nombre);
        rol.setNombreAmigable(nombre);
        rol.setEstado(estado);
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

    private static void assertCodigo(ThrowingCallable llamada, HttpStatus status, CodigoError codigo) {
        assertThatThrownBy(llamada)
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(status);
                    assertThat(e.getCodigo()).isEqualTo(codigo);
                });
    }

    private static DataIntegrityViolationException violacion(String constraint) {
        return new DataIntegrityViolationException("violación",
                new ConstraintViolationException("violación", new SQLException(), constraint));
    }
}
