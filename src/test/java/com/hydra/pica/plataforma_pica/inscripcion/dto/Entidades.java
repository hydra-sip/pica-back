package com.hydra.pica.plataforma_pica.inscripcion.dto;

import java.math.BigDecimal;
import java.time.Instant;

import com.hydra.pica.plataforma_pica.equipo.domain.Equipo;
import com.hydra.pica.plataforma_pica.inscripcion.domain.EstadoInscripcion;
import com.hydra.pica.plataforma_pica.inscripcion.domain.Inscripcion;
import com.hydra.pica.plataforma_pica.torneo.domain.EstadoTorneo;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;
import com.hydra.pica.plataforma_pica.user.domain.Persona;
import com.hydra.pica.plataforma_pica.user.domain.Usuario;
import org.springframework.test.util.ReflectionTestUtils;

/** Las entidades de los tests de los DTO de inscripción, armadas a mano y con el id que no tiene setter. */
final class Entidades {

    static final Instant CIERRE = Instant.parse("2026-12-02T12:00:00Z");

    private Entidades() {
    }

    /** Con persona: {@code usuario<id>}, {@code Nombre<id>} y {@code Apellido<id>}. */
    static Usuario usuario(long id) {
        Persona persona = new Persona();
        persona.setNombres("Nombre" + id);
        persona.setApellidos("Apellido" + id);
        Usuario usuario = new Usuario();
        ReflectionTestUtils.setField(usuario, "id", id);
        usuario.setUsername("usuario" + id);
        usuario.setPersona(persona);
        return usuario;
    }

    /** La Copa (id 7, slug copa), del organizador 1: inscripción abierta, 8 lugares y $1000. */
    static Torneo torneo() {
        Torneo torneo = new Torneo();
        ReflectionTestUtils.setField(torneo, "id", 7L);
        torneo.setNombre("Copa");
        torneo.setSlug("copa");
        torneo.setOrganizador(usuario(1));
        torneo.setEstado(EstadoTorneo.INSCRIPCION_ABIERTA);
        torneo.setCupoMaximo(8);
        torneo.setValorInscripcion(new BigDecimal("1000"));
        torneo.setCierreInscripcionEn(CIERRE);
        return torneo;
    }

    /** Los Halcones (id 30), del capitán 3. */
    static Equipo equipo() {
        Equipo equipo = new Equipo();
        ReflectionTestUtils.setField(equipo, "id", 30L);
        equipo.setCapitan(usuario(3));
        equipo.setNombre("Los Halcones");
        return equipo;
    }

    /** La 20, del usuario 2. */
    static Inscripcion individual(Torneo torneo, EstadoInscripcion estado) {
        Inscripcion inscripcion = inscripcion(torneo, estado);
        inscripcion.setUsuario(usuario(2));
        return inscripcion;
    }

    /** La 20, de Los Halcones. */
    static Inscripcion deEquipo(Torneo torneo, EstadoInscripcion estado) {
        Inscripcion inscripcion = inscripcion(torneo, estado);
        inscripcion.setEquipo(equipo());
        return inscripcion;
    }

    private static Inscripcion inscripcion(Torneo torneo, EstadoInscripcion estado) {
        Inscripcion inscripcion = new Inscripcion();
        ReflectionTestUtils.setField(inscripcion, "id", 20L);
        inscripcion.setTorneo(torneo);
        inscripcion.setEstado(estado);
        return inscripcion;
    }
}
