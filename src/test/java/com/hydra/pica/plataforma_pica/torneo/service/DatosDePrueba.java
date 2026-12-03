package com.hydra.pica.plataforma_pica.torneo.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import com.hydra.pica.plataforma_pica.common.error.ApiException;
import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import com.hydra.pica.plataforma_pica.common.error.ErrorCampo;
import com.hydra.pica.plataforma_pica.torneo.domain.EstadoTorneo;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;
import com.hydra.pica.plataforma_pica.user.domain.Persona;
import com.hydra.pica.plataforma_pica.user.domain.Usuario;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

/** Entidades armadas a mano para los unitarios de torneo: los ids no tienen setter. */
final class DatosDePrueba {

    private DatosDePrueba() {
    }

    static Usuario usuario(Long id, String username) {
        Persona persona = new Persona();
        persona.setNombres(username);
        persona.setApellidos("Test");
        Usuario usuario = new Usuario();
        ReflectionTestUtils.setField(usuario, "id", id);
        usuario.setUsername(username);
        usuario.setEmail(username + "@example.com");
        usuario.setPersona(persona);
        return usuario;
    }

    /** Con el mail verificado, el documento y la fecha de nacimiento: puede arbitrar torneos con dinero (HU-604). */
    static Usuario verificado(Long id, String username) {
        Usuario usuario = usuario(id, username);
        usuario.setEmailVerificado(true);
        usuario.getPersona().setTipoDoc("DNI");
        usuario.getPersona().setNroDoc("30000000");
        usuario.getPersona().setFechaNacimiento(LocalDate.of(1990, 1, 1));
        return usuario;
    }

    static Torneo torneo(Long id, Usuario organizador, EstadoTorneo estado) {
        Torneo torneo = new Torneo();
        ReflectionTestUtils.setField(torneo, "id", id);
        torneo.setOrganizador(organizador);
        torneo.setNombre("Torneo " + id);
        torneo.setDisciplina("Ajedrez");
        torneo.setEstado(estado);
        return torneo;
    }

    static void id(Object entidad, Long id) {
        ReflectionTestUtils.setField(entidad, "id", id);
    }

    /** Para {@code isInstanceOfSatisfying(ApiException.class, error(...))}: el status y el código. */
    static Consumer<ApiException> error(HttpStatus status, CodigoError codigo) {
        return e -> {
            assertThat(e.getStatus()).isEqualTo(status);
            assertThat(e.getCodigo()).isEqualTo(codigo);
        };
    }

    /** Los errores de un 400 VALIDACION, como campo → código (el primero de cada campo). */
    @SuppressWarnings("unchecked")
    static Map<String, ErrorCampo.Codigo> errores(Throwable error) {
        assertThat(error).isInstanceOf(ApiException.class);
        ApiException api = (ApiException) error;
        assertThat(api.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(api.getCodigo()).isEqualTo(CodigoError.VALIDACION);
        Map<String, ErrorCampo.Codigo> porCampo = new LinkedHashMap<>();
        ((List<ErrorCampo>) api.getPropiedades().get("errores")).forEach(e -> porCampo.putIfAbsent(e.campo(), e.codigo()));
        return porCampo;
    }
}
