package com.hydra.pica.plataforma_pica.rifa.dto;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import com.hydra.pica.plataforma_pica.rifa.domain.EstadoRifa;
import com.hydra.pica.plataforma_pica.rifa.domain.Rifa;
import com.hydra.pica.plataforma_pica.rifa.domain.Ticket;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;
import com.hydra.pica.plataforma_pica.user.domain.Persona;
import com.hydra.pica.plataforma_pica.user.domain.Usuario;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/** El ticket digital (HU-404) como lo ve quien lo descarga. */
class TicketDetalleTest {

    private static final Instant COMPRADO_EN = Instant.parse("2026-11-20T15:00:00Z");

    @Test
    void elTicketDescargadoCoincideConLaCompra() {
        Ticket ticket = ticket(null);

        TicketDetalle detalle = TicketDetalle.de(ticket, List.of(12), 7L, false, List.of(), null);

        assertThat(detalle).isEqualTo(new TicketDetalle(30L, "R10-ABC234", 10L, "Rifa del club", null, null, 7L,
                "Ana Paz", "ana", List.of(12), new BigDecimal("500.00"), new BigDecimal("50.00"), "ARS", COMPRADO_EN,
                EstadoRifa.EN_VENTA, null, true, false, List.of(), null));
    }

    @Test
    void conTorneoMuestraSuNombre() {
        Torneo torneo = new Torneo();
        ReflectionTestUtils.setField(torneo, "id", 20L);
        torneo.setNombre("Copa PICA");

        TicketDetalle detalle = TicketDetalle.de(ticket(torneo), List.of(12), 7L, true, List.of(), null);

        assertThat(detalle.torneoId()).isEqualTo(20L);
        assertThat(detalle.torneoNombre()).isEqualTo("Copa PICA");
        assertThat(detalle.ventanaReclamoAbierta()).isTrue();
    }

    @Test
    void quienNoLoComproNoEsElComprador() {
        assertThat(TicketDetalle.de(ticket(null), List.of(12), 8L, false, List.of(), null).esComprador()).isFalse();
    }

    private static Ticket ticket(Torneo torneo) {
        Rifa rifa = new Rifa();
        ReflectionTestUtils.setField(rifa, "id", 10L);
        rifa.setTitulo("Rifa del club");
        rifa.setEstado(EstadoRifa.EN_VENTA);
        rifa.setTorneo(torneo);
        Persona persona = new Persona();
        persona.setNombres("Ana");
        persona.setApellidos("Paz");
        Usuario comprador = new Usuario();
        ReflectionTestUtils.setField(comprador, "id", 7L);
        comprador.setUsername("ana");
        comprador.setPersona(persona);
        Ticket ticket = new Ticket();
        ReflectionTestUtils.setField(ticket, "id", 30L);
        ReflectionTestUtils.setField(ticket, "creadoEn", COMPRADO_EN);
        ticket.setCodigo("R10-ABC234");
        ticket.setRifa(rifa);
        ticket.setComprador(comprador);
        ticket.setMonto(new BigDecimal("500.00"));
        ticket.setComision(new BigDecimal("50.00"));
        return ticket;
    }
}
