package com.hydra.pica.plataforma_pica.torneo.dto;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import com.hydra.pica.plataforma_pica.user.domain.Persona;
import com.hydra.pica.plataforma_pica.user.domain.Usuario;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/** El buscador de árbitros dice quién puede arbitrar torneos con dinero (HU-604). */
class ArbitroBuscadoTest {

    @Test
    void conLaIdentidadVerificadaLoDice() {
        Usuario usuario = usuario();
        usuario.setEmailVerificado(true);
        usuario.getPersona().setTipoDoc("DNI");
        usuario.getPersona().setNroDoc("30000000");
        usuario.getPersona().setFechaNacimiento(LocalDate.of(1990, 1, 1));

        assertThat(ArbitroBuscado.desde(usuario)).isEqualTo(new ArbitroBuscado(7L, "juez_ok", "Juan", "Gómez", true));
    }

    @Test
    void sinVerificarLaIdentidadTambienLoDice() {
        Usuario usuario = usuario();

        assertThat(ArbitroBuscado.desde(usuario).identidadVerificada()).isFalse();
    }

    private static Usuario usuario() {
        Persona persona = new Persona();
        persona.setNombres("Juan");
        persona.setApellidos("Gómez");
        Usuario usuario = new Usuario();
        ReflectionTestUtils.setField(usuario, "id", 7L);
        usuario.setUsername("juez_ok");
        usuario.setPersona(persona);
        return usuario;
    }
}
