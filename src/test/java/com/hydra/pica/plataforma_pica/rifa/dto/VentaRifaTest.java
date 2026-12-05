package com.hydra.pica.plataforma_pica.rifa.dto;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;

import com.hydra.pica.plataforma_pica.rifa.domain.EstadoNumero;
import com.hydra.pica.plataforma_pica.rifa.domain.Numero;
import com.hydra.pica.plataforma_pica.rifa.domain.Rifa;
import com.hydra.pica.plataforma_pica.rifa.domain.Ticket;
import com.hydra.pica.plataforma_pica.user.domain.Persona;
import com.hydra.pica.plataforma_pica.user.domain.Usuario;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

class VentaRifaTest {

    private static final Instant COMPRADO = Instant.parse("2026-11-20T15:00:00Z");

    @Test
    void armaLaVentaConElPrecioDelNumeroYElDocumentoDelComprador() {
        VentaRifa venta = VentaRifa.de(numero(usuario("juanp", "Juan", "Pérez", "30123456")));

        assertThat(venta.rifaId()).isEqualTo(7L);
        assertThat(venta.rifaTitulo()).isEqualTo("Rifa del club");
        assertThat(venta.organizadorNombre()).isEqualTo("Laura Fernández");
        assertThat(venta.organizadorUsername()).isEqualTo("lfernandez");
        assertThat(venta.numero()).isEqualTo(12);
        assertThat(venta.ticketCodigo()).isEqualTo("R7-ABC");
        assertThat(venta.compradorNombre()).isEqualTo("Juan Pérez");
        assertThat(venta.compradorUsername()).isEqualTo("juanp");
        assertThat(venta.compradorDocumento()).isEqualTo("DNI 30123456");
        assertThat(venta.compradoEn()).isEqualTo(COMPRADO);
        // el ticket es de dos números: el precio es el de uno
        assertThat(venta.precio()).isEqualByComparingTo("500");
        assertThat(venta.estado()).isEqualTo(EstadoNumero.VENDIDO);
    }

    @Test
    void sinDocumentoCargadoQuedaNull() {
        assertThat(VentaRifa.de(numero(usuario("anag", "Ana", "Gómez", null))).compradorDocumento()).isNull();
    }

    private static Numero numero(Usuario comprador) {
        Rifa rifa = new Rifa();
        ReflectionTestUtils.setField(rifa, "id", 7L);
        rifa.setTitulo("Rifa del club");
        rifa.setOrganizador(usuario("lfernandez", "Laura", "Fernández", null));
        rifa.setPrecioNumero(new BigDecimal("500"));

        Ticket ticket = new Ticket();
        ticket.setCodigo("R7-ABC");
        ticket.setComprador(comprador);
        ticket.setMonto(new BigDecimal("1000"));
        ReflectionTestUtils.setField(ticket, "creadoEn", COMPRADO);
        return Numero.vendido(rifa, 12, ticket);
    }

    private static Usuario usuario(String username, String nombres, String apellidos, String dni) {
        Persona persona = new Persona();
        persona.setNombres(nombres);
        persona.setApellidos(apellidos);
        if (dni != null) {
            persona.setTipoDoc("DNI");
            persona.setNroDoc(dni);
        }
        Usuario usuario = new Usuario();
        usuario.setUsername(username);
        usuario.setPersona(persona);
        return usuario;
    }
}
