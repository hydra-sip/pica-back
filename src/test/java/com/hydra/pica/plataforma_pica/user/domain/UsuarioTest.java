package com.hydra.pica.plataforma_pica.user.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;

/** {@link Usuario#identidadVerificada()}: lo que se pide para arbitrar torneos con dinero (HU-604). */
class UsuarioTest {

    @Test
    void conEmailVerificadoDocumentoYFechaDeNacimientoTieneLaIdentidadVerificada() {
        Usuario usuario = completo();

        boolean verificada = usuario.identidadVerificada();

        assertThat(verificada).isTrue();
    }

    @ParameterizedTest(name = "sin {0}")
    @ValueSource(strings = {"email verificado", "persona", "tipo de documento", "número de documento",
            "número de documento en blanco", "fecha de nacimiento"})
    void sinUnoDeLosDatosNoTieneLaIdentidadVerificada(String falta) {
        Usuario usuario = completo();
        switch (falta) {
            case "email verificado" -> usuario.setEmailVerificado(false);
            case "persona" -> usuario.setPersona(null);
            case "tipo de documento" -> usuario.getPersona().setTipoDoc(null);
            case "número de documento" -> usuario.getPersona().setNroDoc(null);
            case "número de documento en blanco" -> usuario.getPersona().setNroDoc("   ");
            default -> usuario.getPersona().setFechaNacimiento(null);
        }

        boolean verificada = usuario.identidadVerificada();

        assertThat(verificada).isFalse();
    }

    private static Usuario completo() {
        Persona persona = new Persona();
        persona.setTipoDoc("DNI");
        persona.setNroDoc("30123456");
        persona.setFechaNacimiento(LocalDate.of(1990, 5, 17));
        Usuario usuario = new Usuario();
        usuario.setEmailVerificado(true);
        usuario.setPersona(persona);
        return usuario;
    }
}
