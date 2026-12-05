package com.hydra.pica.plataforma_pica.common.archivo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.hydra.pica.plataforma_pica.common.error.ApiException;
import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

class FormatoArchivoTest {

    @Test
    void aceptaCsvYPdfSinImportarMayusculasYArmaElAdjunto() {
        assertThat(FormatoArchivo.de(" CSV ")).isEqualTo(FormatoArchivo.CSV);
        ResponseEntity<byte[]> adjunto = FormatoArchivo.de("Pdf").adjunto("ventas-rifa-7", new byte[] {1});

        assertThat(adjunto.getHeaders().getContentType()).hasToString("application/pdf");
        assertThat(adjunto.getHeaders().getContentDisposition().getFilename()).isEqualTo("ventas-rifa-7.pdf");
    }

    @Test
    void otroFormatoEs400() {
        assertThatThrownBy(() -> FormatoArchivo.de("xlsx")).isInstanceOfSatisfying(ApiException.class, e -> {
            assertThat(e.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
            assertThat(e.getCodigo()).isEqualTo(CodigoError.VALIDACION);
        });
    }
}
