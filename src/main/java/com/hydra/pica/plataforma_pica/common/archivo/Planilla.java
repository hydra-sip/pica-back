package com.hydra.pica.plataforma_pica.common.archivo;

import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

import com.lowagie.text.Element;
import com.lowagie.text.Font;
import com.lowagie.text.Phrase;
import com.lowagie.text.pdf.PdfPCell;

/**
 * Lo común de los reportes que se descargan: el CSV va con punto y coma, coma decimal y BOM, para que Excel en
 * castellano lo abra bien; las fechas, en hora de Argentina.
 */
public final class Planilla {

    private static final ZoneId ARGENTINA = ZoneId.of("America/Argentina/Buenos_Aires");
    private static final DateTimeFormatter FECHA_HORA = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");
    private static final DecimalFormatSymbols SIMBOLOS = DecimalFormatSymbols.getInstance(Locale.forLanguageTag("es-AR"));

    private Planilla() {
    }

    /** Un CSV vacío, con el BOM adelante. */
    public static StringBuilder csv() {
        return new StringBuilder("﻿");
    }

    public static void fila(StringBuilder csv, String... campos) {
        csv.append(String.join(";", List.of(campos).stream().map(Planilla::campo).toList())).append("\r\n");
    }

    private static String campo(String valor) {
        return valor.contains(";") || valor.contains("\"") || valor.contains("\n")
                ? "\"" + valor.replace("\"", "\"\"") + "\"" : valor;
    }

    public static PdfPCell celda(String texto, Font fuente, boolean aLaDerecha) {
        PdfPCell celda = new PdfPCell(new Phrase(texto, fuente));
        celda.setPadding(4);
        celda.setHorizontalAlignment(aLaDerecha ? Element.ALIGN_RIGHT : Element.ALIGN_LEFT);
        return celda;
    }

    public static String fechaHora(Instant instante) {
        return instante == null ? "" : FECHA_HORA.format(instante.atZone(ARGENTINA));
    }

    /** $ 4.400,00 */
    public static String pesos(BigDecimal monto) {
        return "$ " + numero(monto, "#,##0.00");
    }

    /** 4400,00: para el CSV, que Excel lo tome como número. */
    public static String decimal(BigDecimal monto) {
        return numero(monto, "0.00");
    }

    private static String numero(BigDecimal monto, String patron) {
        return new DecimalFormat(patron, SIMBOLOS).format(monto);
    }
}
