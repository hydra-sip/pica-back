package com.hydra.pica.plataforma_pica.billetera.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;

import com.hydra.pica.plataforma_pica.billetera.dto.RepartoLiquidacion;
import com.hydra.pica.plataforma_pica.billetera.dto.RepartoLiquidacion.Linea;
import com.hydra.pica.plataforma_pica.billetera.dto.RepartoLiquidacion.Origen;
import com.hydra.pica.plataforma_pica.billetera.service.Acreditacion.Rol;
import com.hydra.pica.plataforma_pica.billetera.service.PanelFinancieroService.LiquidacionFinal;
import com.lowagie.text.pdf.PdfReader;
import com.lowagie.text.pdf.parser.PdfTextExtractor;
import org.junit.jupiter.api.Test;

/**
 * La liquidación final para descargar (HU-608). El escenario: 4 inscriptos a $1000 más 10 %, $500 de gastos y 70/30 al
 * 1.º y al 2.º. Se liquidó el 30/11 a las 17:00 de Argentina.
 */
class ArchivoLiquidacionTest {

    private static final Instant LIQUIDADO_EN = Instant.parse("2026-11-30T20:00:00Z");
    private static final String FECHA = "30/11/2026 17:00";

    @Test
    void elCsvTieneCadaConceptoYElTotalCierraConLoRepartido() {
        LiquidacionFinal liquidacion = liquidacion("Copa Panel", new BigDecimal("500.00"),
                linea(Rol.PREMIO, Origen.TORNEO, 1, "Jug", "jug0", null, "2450.00"),
                linea(Rol.PREMIO, Origen.TORNEO, 2, "Jugo", "jug1", null, "1050.00"),
                linea(Rol.ORGANIZADOR, Origen.TORNEO, null, "Org Panel", "org", null, "500.00"),
                linea(Rol.PLATAFORMA, Origen.TORNEO, null, null, null, null, "400.00"));

        String csv = new String(ArchivoLiquidacion.csv(liquidacion), StandardCharsets.UTF_8);

        assertThat(csv).isEqualTo("﻿Liquidación final;Copa Panel\r\n"
                + "Liquidado el;" + FECHA + "\r\n"
                + "Moneda;ARS\r\n"
                + "\r\n"
                + "Concepto;Beneficiario;Acreditado;Monto\r\n"
                + "Premio del 1º puesto;Jug (@jug0);" + FECHA + ";2450,00\r\n"
                + "Premio del 2º puesto;Jugo (@jug1);" + FECHA + ";1050,00\r\n"
                + "Reintegro de gastos al organizador;Org Panel (@org);" + FECHA + ";500,00\r\n"
                + "Gastos administrativos (plataforma);Plataforma;" + FECHA + ";400,00\r\n"
                + "Total repartido;;;4400,00\r\n");
    }

    @Test
    void sinGanadoresLoQueCobroElOrganizadorSeSeparaEnReintegroYPozo() {
        LiquidacionFinal liquidacion = liquidacion("Copa Panel", new BigDecimal("500.00"),
                linea(Rol.ORGANIZADOR, Origen.TORNEO, null, "Org Panel", "org", null, "4000.00"));

        String csv = new String(ArchivoLiquidacion.csv(liquidacion), StandardCharsets.UTF_8);

        assertThat(csv).contains("Reintegro de gastos al organizador;Org Panel (@org);" + FECHA + ";500,00\r\n")
                .contains("Pozo sin ganadores, al organizador;Org Panel (@org);" + FECHA + ";3500,00\r\n")
                .doesNotContain("Premio del");
    }

    @Test
    void sinGastosNiGanadoresElArchivoNoMuestraUnReintegroEnCero() {
        LiquidacionFinal liquidacion = liquidacion("Copa Panel", BigDecimal.ZERO,
                linea(Rol.ORGANIZADOR, Origen.TORNEO, null, "Org Panel", "org", null, "4000.00"));

        String csv = new String(ArchivoLiquidacion.csv(liquidacion), StandardCharsets.UTF_8);

        assertThat(csv).doesNotContain("Reintegro de gastos")
                .contains("Pozo sin ganadores, al organizador;Org Panel (@org);" + FECHA + ";4000,00\r\n");
    }

    @Test
    void unNombreConPuntoYComaVaEntreComillas() {
        LiquidacionFinal liquidacion = liquidacion("Copa \"A\"; final", BigDecimal.ZERO);

        String csv = new String(ArchivoLiquidacion.csv(liquidacion), StandardCharsets.UTF_8);

        assertThat(csv).startsWith("﻿Liquidación final;\"Copa \"\"A\"\"; final\"\r\n");
    }

    @Test
    void elConceptoDiceElPuestoYDeDondeVieneLaPlata() {
        assertThat(ArchivoLiquidacion.concepto(linea(Rol.PREMIO, Origen.RIFA, 2, "A", "a", null, "1")))
                .isEqualTo("Premio del 2º puesto de la rifa");
        assertThat(ArchivoLiquidacion.concepto(linea(Rol.PREMIO, Origen.APORTE_RIFA, 1, "A", "a", null, "1")))
                .isEqualTo("Premio del 1º puesto (aporte de la rifa)");
        assertThat(ArchivoLiquidacion.concepto(linea(Rol.HONORARIO, Origen.TORNEO, null, "A", "a", null, "1")))
                .isEqualTo("Honorario arbitral");
    }

    @Test
    void elIntegranteDeUnEquipoFiguraConSuEquipo() {
        LiquidacionFinal liquidacion = liquidacion("Copa", BigDecimal.ZERO,
                linea(Rol.PREMIO, Origen.TORNEO, 1, "Ana Paz", "ana", "Los Pumas", "500.00"));

        assertThat(new String(ArchivoLiquidacion.csv(liquidacion), StandardCharsets.UTF_8))
                .contains("Premio del 1º puesto;Ana Paz (@ana), Los Pumas;" + FECHA + ";500,00\r\n");
    }

    @Test
    void elPdfEsUnPdfConCadaConceptoYElTotal() throws Exception {
        LiquidacionFinal liquidacion = liquidacion("Copa Panel", new BigDecimal("500.00"),
                linea(Rol.PREMIO, Origen.TORNEO, 1, "Jug", "jug0", null, "2450.00"),
                linea(Rol.ORGANIZADOR, Origen.TORNEO, null, "Org Panel", "org", null, "500.00"),
                linea(Rol.PLATAFORMA, Origen.TORNEO, null, null, null, null, "1450.00"));

        byte[] pdf = ArchivoLiquidacion.pdf(liquidacion);

        assertThat(new String(pdf, 0, 5, StandardCharsets.US_ASCII)).isEqualTo("%PDF-");
        assertThat(new PdfTextExtractor(new PdfReader(pdf)).getTextFromPage(1))
                .contains("Liquidación final: Copa Panel")
                .contains("Premio del 1º puesto")
                .contains("Reintegro de gastos al organizador")
                .contains("Gastos administrativos (plataforma)")
                .contains("Total repartido")
                .contains("$ 4.400,00");
    }

    // --- ayudas -------------------------------------------------------------------------------------

    private static LiquidacionFinal liquidacion(String torneo, BigDecimal reintegro, Linea... lineas) {
        BigDecimal total = List.of(lineas).stream().map(Linea::monto).reduce(BigDecimal.ZERO, BigDecimal::add);
        return new LiquidacionFinal(3L, torneo, new RepartoLiquidacion(true, LIQUIDADO_EN, total, "ARS",
                List.of(lineas)), reintegro);
    }

    private static Linea linea(Rol rol, Origen origen, Integer puesto, String nombre, String username, String equipo,
                               String monto) {
        return new Linea(rol, origen, puesto, nombre, username, equipo, new BigDecimal(monto), LIQUIDADO_EN);
    }
}
