package com.hydra.pica.plataforma_pica.torneo.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

/** El formato del comprobante de un gasto se reconoce por el contenido (HU-605). */
class ComprobanteDeGastoTest {

    @Test
    void unPdfSeReconocePorSuFirma() {
        byte[] pdf = "%PDF-1.7\nfactura".getBytes(StandardCharsets.US_ASCII);

        assertThat(ComprobanteDeGasto.de(pdf)).contains(ComprobanteDeGasto.PDF);
    }

    @Test
    void unJpgSeReconocePorSuFirma() {
        byte[] jpg = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 1, 2};

        assertThat(ComprobanteDeGasto.de(jpg)).contains(ComprobanteDeGasto.JPG);
    }

    @Test
    void unPngSeReconocePorSuFirma() {
        byte[] png = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n', 1};

        assertThat(ComprobanteDeGasto.de(png)).contains(ComprobanteDeGasto.PNG);
    }

    @Test
    void otroContenidoNoEsUnComprobante() {
        byte[] texto = "hola".getBytes(StandardCharsets.US_ASCII);

        assertThat(ComprobanteDeGasto.de(texto)).isEmpty();
    }

    @Test
    void unArchivoMasCortoQueLaFirmaNoEsUnComprobante() {
        byte[] corto = {'%', 'P'};

        assertThat(ComprobanteDeGasto.de(corto)).isEmpty();
    }
}
