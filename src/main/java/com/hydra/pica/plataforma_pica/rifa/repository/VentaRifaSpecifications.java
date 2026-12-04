package com.hydra.pica.plataforma_pica.rifa.repository;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import com.hydra.pica.plataforma_pica.rifa.domain.EstadoNumero;
import com.hydra.pica.plataforma_pica.rifa.domain.Numero;
import com.hydra.pica.plataforma_pica.rifa.domain.Rifa;
import com.hydra.pica.plataforma_pica.rifa.domain.Ticket;
import com.hydra.pica.plataforma_pica.rifa.dto.FiltroVentasRifa;
import com.hydra.pica.plataforma_pica.user.domain.Persona;
import com.hydra.pica.plataforma_pica.user.domain.Usuario;
import com.hydra.pica.plataforma_pica.user.repository.BusquedaSinTildes;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.From;
import jakarta.persistence.criteria.Join;
import jakarta.persistence.criteria.Predicate;
import org.springframework.data.jpa.domain.Specification;

/**
 * Las ventas de rifas que cumplen un {@link FiltroVentasRifa}: los números con ticket (vendidos o reintegrados), los
 * reservados no. Fuera del conteo trae la rifa, el ticket y las personas en la misma consulta, y ordena del más nuevo
 * al más viejo.
 */
public final class VentaRifaSpecifications {

    private static final ZoneId ARGENTINA = ZoneId.of("America/Argentina/Buenos_Aires");

    private VentaRifaSpecifications() {
    }

    public static Specification<Numero> de(FiltroVentasRifa filtro) {
        return (root, query, cb) -> {
            boolean conteo = Long.class.equals(query.getResultType());
            Join<?, Rifa> rifa = unir(root, "rifa", conteo);
            Join<?, Ticket> ticket = unir(root, "ticket", conteo);
            Join<?, Usuario> organizador = unir(rifa, "organizador", conteo);
            Join<?, Usuario> comprador = unir(ticket, "comprador", conteo);
            Join<?, Persona> personaOrganizador = unir(organizador, "persona", conteo);
            Join<?, Persona> personaComprador = unir(comprador, "persona", conteo);

            List<Predicate> condiciones = new ArrayList<>();
            condiciones.add(filtro.estado() == null
                    ? root.get("estado").in(EstadoNumero.VENDIDO, EstadoNumero.REINTEGRADO)
                    : cb.equal(root.get("estado"), filtro.estado()));
            if (filtro.rifaId() != null) {
                condiciones.add(cb.equal(rifa.get("id"), filtro.rifaId()));
            }
            condiciones.add(texto(cb, filtro.rifa(), rifa.get("titulo")));
            condiciones.add(texto(cb, filtro.organizador(), personaOrganizador.get("nombres"),
                    personaOrganizador.get("apellidos"), organizador.get("username")));
            condiciones.add(texto(cb, filtro.comprador(), personaComprador.get("nombres"),
                    personaComprador.get("apellidos"), comprador.get("username"), personaComprador.get("nroDoc")));
            if (filtro.desde() != null) {
                condiciones.add(cb.greaterThanOrEqualTo(ticket.get("creadoEn"), inicio(filtro.desde())));
            }
            if (filtro.hasta() != null) {
                condiciones.add(cb.lessThan(ticket.get("creadoEn"), inicio(filtro.hasta().plusDays(1))));
            }

            if (!conteo) {
                query.orderBy(cb.desc(ticket.get("creadoEn")), cb.asc(rifa.get("id")),
                        cb.asc(root.get("id").get("numero")));
            }
            return cb.and(condiciones.stream().filter(Objects::nonNull).toArray(Predicate[]::new));
        };
    }

    @SuppressWarnings("unchecked")
    private static <T> Join<?, T> unir(From<?, ?> desde, String atributo, boolean conteo) {
        return conteo ? desde.join(atributo) : (Join<?, T>) desde.fetch(atributo);
    }

    /** Cada palabra tiene que aparecer en alguna de las columnas; null si no hay texto. */
    @SafeVarargs
    private static Predicate texto(CriteriaBuilder cb, String texto, Expression<String>... columnas) {
        List<String> patrones = BusquedaSinTildes.patronesPorPalabra(texto);
        if (patrones.isEmpty()) {
            return null;
        }
        return cb.and(patrones.stream()
                .map(patron -> BusquedaSinTildes.algunaContiene(cb, patron, List.of(columnas)))
                .toArray(Predicate[]::new));
    }

    private static Instant inicio(LocalDate dia) {
        return dia.atStartOfDay(ARGENTINA).toInstant();
    }
}
