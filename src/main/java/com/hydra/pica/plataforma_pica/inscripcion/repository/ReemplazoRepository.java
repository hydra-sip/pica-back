package com.hydra.pica.plataforma_pica.inscripcion.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import com.hydra.pica.plataforma_pica.inscripcion.domain.Reemplazo;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ReemplazoRepository extends JpaRepository<Reemplazo, Long> {

    @EntityGraph(attributePaths = {"sale.persona", "entra.persona", "realizadoPor.persona"})
    List<Reemplazo> findAllByInscripcionIdOrderByCreadoEnAscIdAsc(Long inscripcionId);

    /** El reemplazo que le propusieron a {@code entraId} en la inscripción y todavía no respondió (V72: uno solo). */
    @EntityGraph(attributePaths = {"sale.persona", "entra.persona"})
    Optional<Reemplazo> findByInscripcionIdAndEntraIdAndAceptadoEnIsNull(Long inscripcionId, Long entraId);

    boolean existsByInscripcionIdAndEntraIdAndAceptadoEnIsNull(Long inscripcionId, Long entraId);

    /** Los pendientes de la inscripción: uno nuevo para el mismo que sale reemplaza al anterior. */
    List<Reemplazo> findAllByInscripcionIdAndAceptadoEnIsNull(Long inscripcionId);

    /** De esas inscripciones, en cuáles {@code usuarioId} tiene un reemplazo pendiente para entrar. */
    @Query("select r.inscripcion.id from Reemplazo r where r.entra.id = :usuarioId and r.aceptadoEn is null "
            + "and r.inscripcion.id in :inscripcionIds")
    List<Long> conReemplazoPendienteDe(@Param("usuarioId") Long usuarioId,
            @Param("inscripcionIds") Collection<Long> inscripcionIds);
}
