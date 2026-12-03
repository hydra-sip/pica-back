package com.hydra.pica.plataforma_pica.inscripcion.domain;

import com.hydra.pica.plataforma_pica.equipo.domain.Equipo;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;
import com.hydra.pica.plataforma_pica.user.domain.Usuario;
import org.springframework.test.util.ReflectionTestUtils;

/** Las inscripciones de los tests de dominio: del torneo del organizador 1, individual del 2 o del equipo del capitán 3. */
final class Entidades {

    private Entidades() {
    }

    static Usuario usuario(long id) {
        Usuario usuario = new Usuario();
        ReflectionTestUtils.setField(usuario, "id", id);
        return usuario;
    }

    static Inscripcion individual() {
        Inscripcion inscripcion = inscripcion();
        inscripcion.setUsuario(usuario(2));
        return inscripcion;
    }

    static Inscripcion deEquipo() {
        Equipo equipo = new Equipo();
        ReflectionTestUtils.setField(equipo, "id", 30L);
        equipo.setCapitan(usuario(3));
        Inscripcion inscripcion = inscripcion();
        inscripcion.setEquipo(equipo);
        return inscripcion;
    }

    private static Inscripcion inscripcion() {
        Torneo torneo = new Torneo();
        ReflectionTestUtils.setField(torneo, "id", 7L);
        torneo.setOrganizador(usuario(1));
        Inscripcion inscripcion = new Inscripcion();
        ReflectionTestUtils.setField(inscripcion, "id", 20L);
        inscripcion.setTorneo(torneo);
        return inscripcion;
    }
}
