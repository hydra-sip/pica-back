package com.hydra.pica.plataforma_pica.partido.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

/** El pronóstico de un partido: 1, X o 2, y cómo se guarda (HU-307). */
class EleccionTest {

    private final EleccionConverter converter = new EleccionConverter();

    @ParameterizedTest(name = "{0}: {1}")
    @CsvSource({"1, LOCAL", "X, EMPATE", "2, VISITANTE"})
    void cadaCodigoEsUnaEleccion(String codigo, Eleccion eleccion) {
        assertThat(Eleccion.deCodigo(codigo)).isEqualTo(eleccion);
    }

    @Test
    void unCodigoDesconocidoNoEsUnaEleccion() {
        assertThatThrownBy(() -> Eleccion.deCodigo("3"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Elección desconocida: 3");
    }

    @ParameterizedTest(name = "\"{0}\": {1}")
    @CsvSource({"' x ', EMPATE", "1, LOCAL", "local, LOCAL", "Visitante, VISITANTE"})
    void seAceptaElCodigoOElNombreSinImportarMayusculasNiEspacios(String valor, Eleccion eleccion) {
        assertThat(Eleccion.parsear(valor)).isEqualTo(eleccion);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   ", "3", "gana"})
    void loQueNoEsUnaEleccionSeParseaComoNada(String valor) {
        assertThat(Eleccion.parsear(valor)).isNull();
    }

    @ParameterizedTest
    @EnumSource(Eleccion.class)
    void seGuardaConSuCodigoYSeLeeIgual(Eleccion eleccion) {
        String columna = converter.convertToDatabaseColumn(eleccion);

        assertThat(converter.convertToEntityAttribute(columna)).isEqualTo(eleccion);
    }

    @Test
    void sinEleccionLaColumnaQuedaVacia() {
        assertThat(converter.convertToDatabaseColumn(null)).isNull();
        assertThat(converter.convertToEntityAttribute(null)).isNull();
    }
}
