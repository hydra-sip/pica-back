package com.hydra.pica.plataforma_pica.torneo.repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import com.hydra.pica.plataforma_pica.torneo.domain.EstadoTorneo;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;

import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface TorneoRepository extends JpaRepository<Torneo, Long>, JpaSpecificationExecutor<Torneo> {

    Optional<Torneo> findByIdAndEliminadoEnIsNull(Long id);

    /** Los que tienen la inscripción abierta con la fecha de cierre vencida (HU-206), el más viejo primero. */
    @Query("select t.id from Torneo t where t.estado = com.hydra.pica.plataforma_pica.torneo.domain.EstadoTorneo.INSCRIPCION_ABIERTA "
            + "and t.eliminadoEn is null and t.cierreInscripcionEn <= :ahora order by t.cierreInscripcionEn, t.id")
    List<Long> conInscripcionVencida(@Param("ahora") Instant ahora);

    /** Bloquea la fila del torneo hasta el fin de la transacción: serializa los chequeos de cupo. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from Torneo t where t.id = :id")
    Optional<Torneo> buscarBloqueado(@Param("id") Long id);

    /** Designado y sin haber rechazado, aunque todavía no haya aceptado (HU-203, HU-807). */
    @Query("""
            select count(a) > 0 from ArbitroDesignado a
            where a.id.torneoId = :torneoId and a.id.usuarioId = :usuarioId
            and a.estado <> com.hydra.pica.plataforma_pica.torneo.domain.EstadoDesignacion.RECHAZADO""")
    boolean esArbitro(@Param("torneoId") Long torneoId, @Param("usuarioId") Long usuarioId);

    /** Incluye los dados de baja: el slug es único en toda la tabla. */
    boolean existsBySlug(String slug);

    /** Un torneo propio del organizador; el de otro no aparece. */
    Optional<Torneo> findByIdAndOrganizadorIdAndEliminadoEnIsNull(Long id, Long organizadorId);

    /** Para el filtro de Mis torneos: las que usó el organizador, sin repetir. */
    @Query("""
            select distinct t.disciplina from Torneo t
            where t.organizador.id = :organizadorId and t.eliminadoEn is null
            order by t.disciplina""")
    List<String> disciplinasDelOrganizador(@Param("organizadorId") Long organizadorId);

    @EntityGraph(attributePaths = {"organizador", "organizador.persona"})
    Optional<Torneo> findBySlugAndEliminadoEnIsNull(String slug);

    /** Con el organizador y su persona: los listados los muestran, y de a uno era una consulta por torneo (PICA-554). */
    @Override
    @EntityGraph(attributePaths = {"organizador", "organizador.persona"})
    Page<Torneo> findAll(Specification<Torneo> spec, Pageable pageable);

    /** Torneos publicados del organizador (excluye borradores y eliminados). */
    @Query("""
            select count(t) from Torneo t
            where t.organizador.id = :organizadorId and t.eliminadoEn is null
            and t.estado <> com.hydra.pica.plataforma_pica.torneo.domain.EstadoTorneo.BORRADOR""")
    long contarPublicadosDelOrganizador(@Param("organizadorId") Long organizadorId);

    /** Torneos del organizador en un estado puntual (ej. FINALIZADO o CANCELADO). */
    @Query("""
            select count(t) from Torneo t
            where t.organizador.id = :organizadorId and t.eliminadoEn is null
            and t.estado = :estado""")
    long contarDelOrganizadorConEstado(@Param("organizadorId") Long organizadorId, @Param("estado") EstadoTorneo estado);

    /**
     * Sube la versión del bracket (HU-809) en la transacción de quien llama, con un UPDATE atómico que toma el lock de
     * la fila: dos cambios concurrentes de la llave del mismo torneo quedan ordenados. La columna no está en la entidad
     * para que un Torneo cargado antes no la pise al guardarse.
     */
    @Modifying
    @Query(value = "UPDATE torneo SET bracket_version = bracket_version + 1 WHERE id = :id", nativeQuery = true)
    void subirVersionBracket(@Param("id") Long id);

    @Query(value = "SELECT bracket_version FROM torneo WHERE id = :id", nativeQuery = true)
    long versionBracket(@Param("id") Long id);
}
