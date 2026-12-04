package com.hydra.pica.plataforma_pica.rifa.dto;

import java.math.BigDecimal;
import java.time.Instant;

import com.hydra.pica.plataforma_pica.rifa.domain.EstadoNumero;
import com.hydra.pica.plataforma_pica.rifa.domain.Numero;
import com.hydra.pica.plataforma_pica.rifa.domain.Rifa;
import com.hydra.pica.plataforma_pica.user.domain.Persona;
import com.hydra.pica.plataforma_pica.user.domain.Usuario;

/**
 * Un número vendido (o reintegrado) de una rifa, con quién lo compró: una fila del listado de ventas del backoffice
 * y del reporte que baja el organizador.
 *
 * @param compradorDocumento "DNI 30123456"; null si el comprador no lo cargó
 * @param precio             el del número, no el del ticket entero
 */
public record VentaRifa(
        Long rifaId,
        String rifaTitulo,
        String organizadorNombre,
        String organizadorUsername,
        int numero,
        String ticketCodigo,
        String compradorNombre,
        String compradorUsername,
        String compradorDocumento,
        Instant compradoEn,
        BigDecimal precio,
        String moneda,
        EstadoNumero estado) {

    public static VentaRifa de(Numero numero) {
        Rifa rifa = numero.getRifa();
        Usuario organizador = rifa.getOrganizador();
        Usuario comprador = numero.getTicket().getComprador();
        Persona persona = comprador.getPersona();
        return new VentaRifa(rifa.getId(), rifa.getTitulo(), nombre(organizador.getPersona()),
                organizador.getUsername(), numero.getId().getNumero(), numero.getTicket().getCodigo(),
                nombre(persona), comprador.getUsername(),
                persona.getNroDoc() == null ? null : persona.getTipoDoc() + " " + persona.getNroDoc(),
                numero.getTicket().getCreadoEn(), rifa.getPrecioNumero(), rifa.getMoneda(), numero.getEstado());
    }

    private static String nombre(Persona persona) {
        return persona.getNombres() + " " + persona.getApellidos();
    }
}
