package com.hydra.pica.plataforma_pica.rifa.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;

import com.hydra.pica.plataforma_pica.common.archivo.FormatoArchivo;
import com.hydra.pica.plataforma_pica.rifa.domain.EstadoNumero;
import com.hydra.pica.plataforma_pica.rifa.dto.VentaRifa;
import com.lowagie.text.pdf.PdfReader;
import com.lowagie.text.pdf.parser.PdfTextExtractor;
import org.junit.jupiter.api.Test;

class ArchivoVentasRifaTest {

    private static final Instant COMPRADO = Instant.parse("2026-11-20T15:00:00Z");

    private static final List<VentaRifa> VENTAS = List.of(
            venta("Rifa del club", 3, "Juan Pérez", "juanp", "DNI 30123456", EstadoNumero.VENDIDO),
            venta("Rifa del club", 7, "Ana Gómez", "anag", null, EstadoNumero.VENDIDO),
            venta("Rifa del club", 9, "Ana Gómez", "anag", null, EstadoNumero.REINTEGRADO));

    @Test
    void elDelOrganizadorLlevaAlCompradorSinDocumento() {
        String csv = csv(ArchivoVentasRifa.deLaRifa("Rifa del club", VENTAS, FormatoArchivo.CSV));

        assertThat(csv).startsWith("\uFEFFVentas de la rifa: Rifa del club\r\n")
                .contains("Número;Ticket;Comprador;Comprado el;Precio;Estado\r\n")
                .contains("3;R-3;Juan Pérez (@juanp);20/11/2026 12:00;500,00;Vendido\r\n")
                .doesNotContain("30123456")
                .doesNotContain("Organizador");
    }

    @Test
    void elDelBackofficeLlevaRifaOrganizadorYDocumento() {
        String csv = csv(ArchivoVentasRifa.delBackoffice(VENTAS, FormatoArchivo.CSV));

        assertThat(csv).startsWith("\uFEFFVentas de rifas\r\n")
                .contains("Rifa;Organizador;Número;Ticket;Comprador;Documento;Comprado el;Precio;Estado\r\n")
                .contains("Rifa del club;Laura Fernández (@lfernandez);3;R-3;Juan Pérez (@juanp);DNI 30123456;")
                // sin documento, la columna queda vacía
                .contains(";Ana Gómez (@anag);;");
    }

    @Test
    void losReintegradosSeListanPeroNoSuman() {
        String csv = csv(ArchivoVentasRifa.delBackoffice(VENTAS, FormatoArchivo.CSV));

        assertThat(csv).contains(";Reintegrado\r\n")
                .endsWith("Números vendidos;2\r\nRecaudado;1000,00\r\n");
    }

    @Test
    void unTituloConPuntoYComaNoRompeLasColumnas() {
        List<VentaRifa> ventas = List.of(venta("Rifa; la del club", 1, "Juan Pérez", "juanp", null,
                EstadoNumero.VENDIDO));

        assertThat(csv(ArchivoVentasRifa.delBackoffice(ventas, FormatoArchivo.CSV)))
                .contains("\r\n\"Rifa; la del club\";Laura Fernández");
    }

    @Test
    void elPdfTraeLasFilasYLosTotalesEnPesos() throws Exception {
        byte[] pdf = ArchivoVentasRifa.deLaRifa("Rifa del club", VENTAS, FormatoArchivo.PDF);

        String texto = new PdfTextExtractor(new PdfReader(pdf)).getTextFromPage(1);
        assertThat(texto).contains("Ventas de la rifa: Rifa del club")
                .contains("Juan Pérez (@juanp)")
                .contains("$ 500,00")
                .contains("Números vendidos: 2 · Recaudado: $ 1.000,00");
    }

    private static String csv(byte[] archivo) {
        return new String(archivo, StandardCharsets.UTF_8);
    }

    private static VentaRifa venta(String rifa, int numero, String comprador, String username, String documento,
            EstadoNumero estado) {
        return new VentaRifa(7L, rifa, "Laura Fernández", "lfernandez", numero, "R-" + numero, comprador, username,
                documento, COMPRADO, new BigDecimal("500"), "ARS", estado);
    }
}
