package com.hydra.pica.plataforma_pica.torneo.dto;

import static org.assertj.core.api.Assertions.assertThat;

import com.hydra.pica.plataforma_pica.user.domain.Persona;
import com.hydra.pica.plataforma_pica.user.domain.Usuario;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/** El organizador que se muestra en la cola de cancelaciones (HU-605). */
class OrganizadorResumenTest {

    @Test
    void sinUsuarioNoHayResumen() {
        assertThat(OrganizadorResumen.de(null)).isNull();
    }

    @Test
    void conPersonaElNombreEsElCompleto() {
        Usuario usuario = usuario();
        Persona persona = new Persona();
        persona.setNombres("Carlos");
        persona.setApellidos("Perez");
        usuario.setPersona(persona);

        assertThat(OrganizadorResumen.de(usuario)).isEqualTo(new OrganizadorResumen(5L, "Carlos Perez", "carlosp"));
    }

    @Test
    void sinPersonaElNombreEsElUsuario() {
        Usuario usuario = usuario();

        assertThat(OrganizadorResumen.de(usuario)).isEqualTo(new OrganizadorResumen(5L, "carlosp", "carlosp"));
    }

    private static Usuario usuario() {
        Usuario usuario = new Usuario();
        ReflectionTestUtils.setField(usuario, "id", 5L);
        usuario.setUsername("carlosp");
        return usuario;
    }
}
