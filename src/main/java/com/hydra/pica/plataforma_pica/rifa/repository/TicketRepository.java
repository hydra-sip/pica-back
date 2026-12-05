package com.hydra.pica.plataforma_pica.rifa.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import com.hydra.pica.plataforma_pica.rifa.domain.Ticket;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TicketRepository extends JpaRepository<Ticket, Long> {

    /** La compra que ya se hizo con esa clave (HU-403): repetirla devuelve el mismo ticket. */
    Optional<Ticket> findByClaveIdempotencia(String claveIdempotencia);

    /** Los tickets del comprador, el más nuevo primero (HU-404), con la rifa, su torneo y el comprador (PICA-554). */
    @EntityGraph(attributePaths = {"rifa", "rifa.torneo", "comprador", "comprador.persona"})
    List<Ticket> findByCompradorIdOrderByIdDesc(Long compradorId);

    boolean existsByRifaIdAndCompradorId(Long rifaId, Long compradorId);

    /** Los tickets de esas compras, con la rifa y su torneo para el listado de la billetera (PICA-554). */
    @EntityGraph(attributePaths = {"rifa", "rifa.torneo"})
    List<Ticket> findByMovimientoIdIn(Collection<Long> movimientoIds);

}

