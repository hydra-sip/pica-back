package com.hydra.pica.plataforma_pica.common.archivo;

import java.nio.charset.StandardCharsets;
import java.util.Locale;

import com.hydra.pica.plataforma_pica.common.error.ApiException;
import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

/** Los formatos en que se descarga un reporte (la liquidación del torneo, las ventas de rifas). */
public enum FormatoArchivo {

    CSV(new MediaType("text", "csv", StandardCharsets.UTF_8)),
    PDF(MediaType.APPLICATION_PDF);

    private final MediaType tipo;

    FormatoArchivo(MediaType tipo) {
        this.tipo = tipo;
    }

    /** El {@code ?formato=} del pedido, sin importar mayúsculas; 400 si no es csv ni pdf. */
    public static FormatoArchivo de(String formato) {
        return switch (formato.trim().toLowerCase(Locale.ROOT)) {
            case "csv" -> CSV;
            case "pdf" -> PDF;
            default -> throw new ApiException(HttpStatus.BAD_REQUEST, CodigoError.VALIDACION,
                    "El formato tiene que ser csv o pdf");
        };
    }

    /** El archivo como adjunto: {@code nombre} va sin la extensión. */
    public ResponseEntity<byte[]> adjunto(String nombre, byte[] contenido) {
        return ResponseEntity.ok()
                .contentType(tipo)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(nombre + "." + name().toLowerCase(Locale.ROOT)).build().toString())
                .body(contenido);
    }
}
