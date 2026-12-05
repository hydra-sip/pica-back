package com.hydra.pica.plataforma_pica.user.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import com.hydra.pica.plataforma_pica.user.domain.Permiso;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PermisoRepository extends JpaRepository<Permiso, Long> {

    Optional<Permiso> findByCodigo(String codigo);

    List<Permiso> findByCodigoIn(Collection<String> codigos);

    /** Catálogo completo en el orden del seed, para agrupar por módulo en la pantalla de roles. */
    List<Permiso> findAllByOrderByIdAsc();

    /**
     * Unión de los permisos de los roles activos del usuario. Es lo que se mete en el JWT al
     * emitirlo y lo que se vuelve a calcular en cada refresh.
     *
     * El join con Usuario no es decorativo: sin él no se puede mirar su estado ni su baja, así que
     * un usuario bloqueado o dado de baja seguiría renovando el token con todos sus permisos. La
     * baja del usuario va escrita a mano porque su filtro no se aplica en un join (PICA-503). Las
     * asignaciones y los roles con baja lógica quedan afuera solos por el {@code @SQLRestriction}
     * de UsuarioRol y Rol; los estados (usuario y rol) hay que filtrarlos a mano.
     */
    @Query("""
            select distinct permiso.codigo
            from UsuarioRol usuarioRol
              join usuarioRol.usuario usuario
              join usuarioRol.rol rol
              join rol.permisos permiso
            where usuario.id = :usuarioId
              and usuario.eliminadoEn is null
              and usuario.estado = com.hydra.pica.plataforma_pica.user.domain.EstadoUsuario.ACTIVO
              and rol.estado = com.hydra.pica.plataforma_pica.user.domain.EstadoGeneral.ACTIVO
            """)
    Set<String> findCodigosByUsuarioId(@Param("usuarioId") Long usuarioId);

    /**
     * Los permisos que el usuario tiene asignados, esté como esté su cuenta: los que recupera cuando lo desbloquean o
     * verifica el mail. Es lo que hay que tener para tocarle la cuenta (PICA-507); con {@link #findCodigosByUsuarioId}
     * un usuario bloqueado no tenía ninguno y cualquiera con USUARIO_EDITAR le cambiaba la clave.
     */
    @Query("""
            select distinct permiso.codigo
            from UsuarioRol usuarioRol
              join usuarioRol.usuario usuario
              join usuarioRol.rol rol
              join rol.permisos permiso
            where usuario.id = :usuarioId
              and rol.estado = com.hydra.pica.plataforma_pica.user.domain.EstadoGeneral.ACTIVO
            """)
    Set<String> findCodigosAsignadosByUsuarioId(@Param("usuarioId") Long usuarioId);
}
