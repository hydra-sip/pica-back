package com.hydra.pica.plataforma_pica.rifa.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import com.hydra.pica.plataforma_pica.torneo.domain.SelloTorneo;
import com.hydra.pica.plataforma_pica.user.domain.Usuario;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/** El sello de la lista de vendidos y el compromiso del sorteo (HU-407, HU-502, CR-06), que cualquiera recalcula. */
class SelloRifaTest {

    private final Rifa rifa = rifa();

    @Test
    void laListaSelladaLlevaElCompradorAnonimoDeCadaNumero() {
        // C1 es quien compró el número más bajo (3 y 12), C2 el siguiente (25, 40 y 77)
        List<Numero> vendidos = List.of(vendido(40, "R7-B", 9L), vendido(3, "R7-A", 8L), vendido(77, "R7-B", 9L),
                vendido(12, "R7-A", 8L), vendido(25, "R7-C", 9L));

        Map<Integer, String> compradores = SelloRifa.compradores(vendidos);

        assertThat(compradores).containsExactlyInAnyOrderEntriesOf(
                Map.of(3, "C1", 12, "C1", 25, "C2", 40, "C2", 77, "C2"));
    }

    @Test
    void conUnSoloVendidoSeCierraAManoComoSiempre() {
        String hash = SelloRifa.lista(List.of(vendido(8, "R7-4F2K9Q", 8L)), SelloRifa.VERSION_ACTUAL);

        assertThat(hash).isEqualTo(SelloTorneo.sha256("8;R7-4F2K9Q;C1"));
    }

    @Test
    void enLaVersion1CadaLineaEsElNumeroYSuTicketDeMenorAMayor() {
        List<Numero> vendidos = List.of(vendido(12, "R7-B", 9L), vendido(5, "R7-A", 8L));

        assertThat(SelloRifa.textoLista(vendidos, 1)).isEqualTo("5;R7-A\n12;R7-B");
    }

    @Test
    void enLaVersion2CadaLineaLlevaElCompradorAnonimo() {
        List<Numero> vendidos = List.of(vendido(12, "R7-B", 8L), vendido(5, "R7-A", 9L));

        assertThat(SelloRifa.textoLista(vendidos, 2)).isEqualTo("5;R7-A;C1\n12;R7-B;C2");
    }

    @Test
    void sinVendidosElTextoEsVacio() {
        assertThat(SelloRifa.lista(List.of(), 2)).isEqualTo(SelloTorneo.sha256(""));
    }

    @Test
    void elCompromisoEsElHashDeLaListaConLaFechaDelSorteo() {
        String compromiso = SelloRifa.compromiso("abc", Instant.parse("2026-10-31T15:00:00Z"));

        assertThat(compromiso).isEqualTo(SelloTorneo.sha256("abc:2026-10-31T15:00:00Z"));
    }

    private static Rifa rifa() {
        Rifa rifa = new Rifa();
        ReflectionTestUtils.setField(rifa, "id", 7L);
        return rifa;
    }

    private Numero vendido(int numero, String codigo, Long compradorId) {
        Usuario comprador = new Usuario();
        ReflectionTestUtils.setField(comprador, "id", compradorId);
        Ticket ticket = new Ticket();
        ticket.setCodigo(codigo);
        ticket.setComprador(comprador);
        return Numero.vendido(rifa, numero, ticket);
    }
}
