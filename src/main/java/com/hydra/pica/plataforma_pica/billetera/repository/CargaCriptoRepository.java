package com.hydra.pica.plataforma_pica.billetera.repository;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import com.hydra.pica.plataforma_pica.billetera.domain.CargaCripto;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface CargaCriptoRepository extends JpaRepository<CargaCripto, Long> {

    Optional<CargaCripto> findByReferenciaAndUsuarioId(String referencia, Long usuarioId);

    /** Para la conciliación (HU-608): todas, con quién las inició y su movimiento si se acreditaron. */
    @Query("select c from CargaCripto c join fetch c.usuario left join fetch c.movimiento")
    List<CargaCripto> todasConUsuarioYMovimiento();

    boolean existsByHash(String hash);

    /** Lo que el usuario cargó con cripto, en pesos: el tope de lo que puede retirar a la wallet. */
    @Query("SELECT COALESCE(SUM(c.montoPesos), 0) FROM CargaCripto c WHERE c.usuario.id = :usuarioId AND c.estado = 'ACREDITADA'")
    BigDecimal totalAcreditadoDe(@Param("usuarioId") Long usuarioId);

    /** Si esta carga es la que se acreditó con ese hash (PICA-492). */
    boolean existsByIdAndHash(Long id, String hash);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT c FROM CargaCripto c WHERE c.id = :id")
    Optional<CargaCripto> findConBloqueoPorId(@Param("id") Long id);
}
