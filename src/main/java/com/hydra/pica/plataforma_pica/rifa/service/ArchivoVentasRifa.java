package com.hydra.pica.plataforma_pica.rifa.service;

import static com.hydra.pica.plataforma_pica.common.archivo.Planilla.celda;
import static com.hydra.pica.plataforma_pica.common.archivo.Planilla.fechaHora;
import static com.hydra.pica.plataforma_pica.common.archivo.Planilla.fila;

import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.function.Function;

import com.hydra.pica.plataforma_pica.common.archivo.FormatoArchivo;
import com.hydra.pica.plataforma_pica.common.archivo.Planilla;
import com.hydra.pica.plataforma_pica.rifa.domain.EstadoNumero;
import com.hydra.pica.plataforma_pica.rifa.dto.VentaRifa;
import com.lowagie.text.Document;
import com.lowagie.text.Font;
import com.lowagie.text.FontFactory;
import com.lowagie.text.PageSize;
import com.lowagie.text.Paragraph;
import com.lowagie.text.pdf.PdfPCell;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfWriter;

/**
 * Las ventas de rifas para descargar: una fila por número y, al final, cuántos siguen vendidos y lo recaudado con
 * ellos (los reintegrados se listan pero no suman). El formato del CSV es el de {@link Planilla}.
 */
public final class ArchivoVentasRifa {

    /** Una columna: su título, su ancho relativo en el PDF y qué muestra; un monto va en pesos en el PDF. */
    private record Columna(String titulo, float ancho, Function<VentaRifa, Object> valor) {

        String csv(VentaRifa venta) {
            Object valor = valor().apply(venta);
            return valor instanceof BigDecimal monto ? Planilla.decimal(monto) : String.valueOf(valor);
        }

        PdfPCell pdf(VentaRifa venta, Font fuente) {
            Object valor = valor().apply(venta);
            return valor instanceof BigDecimal monto
                    ? celda(Planilla.pesos(monto), fuente, true) : celda(String.valueOf(valor), fuente, false);
        }
    }

    private static final Columna NUMERO = new Columna("Número", 1, VentaRifa::numero);
    private static final Columna TICKET = new Columna("Ticket", 1.6f, VentaRifa::ticketCodigo);
    private static final Columna COMPRADOR = new Columna("Comprador", 3.2f,
            v -> v.compradorNombre() + " (@" + v.compradorUsername() + ")");
    private static final Columna COMPRADO_EL = new Columna("Comprado el", 1.8f, v -> fechaHora(v.compradoEn()));
    private static final Columna PRECIO = new Columna("Precio", 1.4f, VentaRifa::precio);
    private static final Columna ESTADO = new Columna("Estado", 1.3f,
            v -> v.estado() == EstadoNumero.REINTEGRADO ? "Reintegrado" : "Vendido");

    private static final List<Columna> BACKOFFICE = List.of(
            new Columna("Rifa", 2.6f, VentaRifa::rifaTitulo),
            new Columna("Organizador", 2.6f, v -> v.organizadorNombre() + " (@" + v.organizadorUsername() + ")"),
            NUMERO, TICKET, COMPRADOR,
            new Columna("Documento", 1.6f, v -> v.compradorDocumento() == null ? "" : v.compradorDocumento()),
            COMPRADO_EL, PRECIO, ESTADO);

    private static final List<Columna> ORGANIZADOR = List.of(NUMERO, TICKET, COMPRADOR, COMPRADO_EL, PRECIO, ESTADO);

    private ArchivoVentasRifa() {
    }

    /** Las ventas filtradas en el backoffice, de cualquier rifa. */
    public static byte[] delBackoffice(List<VentaRifa> ventas, FormatoArchivo formato) {
        return generar("Ventas de rifas", BACKOFFICE, ventas, formato);
    }

    /** Las ventas de una rifa, para su organizador. */
    public static byte[] deLaRifa(String titulo, List<VentaRifa> ventas, FormatoArchivo formato) {
        return generar("Ventas de la rifa: " + titulo, ORGANIZADOR, ventas, formato);
    }

    private static byte[] generar(String titulo, List<Columna> columnas, List<VentaRifa> ventas,
            FormatoArchivo formato) {
        return formato == FormatoArchivo.PDF ? pdf(titulo, columnas, ventas) : csv(titulo, columnas, ventas);
    }

    private static byte[] csv(String titulo, List<Columna> columnas, List<VentaRifa> ventas) {
        StringBuilder csv = Planilla.csv();
        fila(csv, titulo);
        fila(csv, "Generado el", fechaHora(Instant.now()));
        csv.append("\r\n");
        fila(csv, columnas.stream().map(Columna::titulo).toArray(String[]::new));
        for (VentaRifa venta : ventas) {
            fila(csv, columnas.stream().map(c -> c.csv(venta)).toArray(String[]::new));
        }
        csv.append("\r\n");
        fila(csv, "Números vendidos", String.valueOf(vendidos(ventas).size()));
        fila(csv, "Recaudado", Planilla.decimal(recaudado(ventas)));
        return csv.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] pdf(String titulo, List<Columna> columnas, List<VentaRifa> ventas) {
        ByteArrayOutputStream salida = new ByteArrayOutputStream();
        // con muchas columnas, apaisado
        Document documento = new Document(columnas.size() > 6 ? PageSize.A4.rotate() : PageSize.A4, 36, 36, 48, 48);
        PdfWriter.getInstance(documento, salida);
        documento.open();

        documento.add(new Paragraph(titulo, FontFactory.getFont(FontFactory.HELVETICA_BOLD, 16)));
        documento.add(new Paragraph("Generado el " + fechaHora(Instant.now()),
                FontFactory.getFont(FontFactory.HELVETICA, 10)));
        documento.add(new Paragraph(" "));

        Font normal = FontFactory.getFont(FontFactory.HELVETICA, 9);
        Font negrita = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 9);
        float[] anchos = new float[columnas.size()];
        for (int i = 0; i < anchos.length; i++) {
            anchos[i] = columnas.get(i).ancho();
        }
        PdfPTable tabla = new PdfPTable(anchos);
        tabla.setWidthPercentage(100);
        tabla.setHeaderRows(1);
        for (Columna columna : columnas) {
            tabla.addCell(celda(columna.titulo(), negrita, columna == PRECIO));
        }
        for (VentaRifa venta : ventas) {
            for (Columna columna : columnas) {
                tabla.addCell(columna.pdf(venta, normal));
            }
        }
        documento.add(tabla);
        documento.add(new Paragraph("Números vendidos: " + vendidos(ventas).size() + " · Recaudado: "
                + Planilla.pesos(recaudado(ventas)), negrita));

        documento.close();
        return salida.toByteArray();
    }

    private static List<VentaRifa> vendidos(List<VentaRifa> ventas) {
        return ventas.stream().filter(v -> v.estado() == EstadoNumero.VENDIDO).toList();
    }

    private static BigDecimal recaudado(List<VentaRifa> ventas) {
        return vendidos(ventas).stream().map(VentaRifa::precio).reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
