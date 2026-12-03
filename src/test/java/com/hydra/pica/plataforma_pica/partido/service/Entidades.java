package com.hydra.pica.plataforma_pica.partido.service;

import com.hydra.pica.plataforma_pica.equipo.domain.Equipo;
import com.hydra.pica.plataforma_pica.inscripcion.domain.Inscripcion;
import com.hydra.pica.plataforma_pica.partido.domain.Grupo;
import com.hydra.pica.plataforma_pica.partido.domain.Juega;
import com.hydra.pica.plataforma_pica.partido.domain.Lado;
import com.hydra.pica.plataforma_pica.partido.domain.Partido;
import com.hydra.pica.plataforma_pica.torneo.domain.EstadoTorneo;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;
import com.hydra.pica.plataforma_pica.user.domain.Persona;
import com.hydra.pica.plataforma_pica.user.domain.Usuario;
import org.springframework.test.util.ReflectionTestUtils;

/** Entidades armadas a mano para los unitarios de partido: con su id y sin base. */
final class Entidades {

    private Entidades() {
    }

    /** Se llama "{nombre} Test" y su mail es "{nombre}@example.com". */
    static Usuario usuario(long id, String nombre) {
        Persona persona = new Persona();
        persona.setNombres(nombre);
        persona.setApellidos("Test");
        Usuario usuario = new Usuario();
        ReflectionTestUtils.setField(usuario, "id", id);
        usuario.setUsername(nombre);
        usuario.setEmail(nombre + "@example.com");
        usuario.setPersona(persona);
        return usuario;
    }

    /** Un torneo de fútbol llamado "Copa Test". */
    static Torneo torneo(long id, Usuario organizador, EstadoTorneo estado) {
        Torneo torneo = new Torneo();
        ReflectionTestUtils.setField(torneo, "id", id);
        torneo.setNombre("Copa Test");
        torneo.setDisciplina("Fútbol");
        torneo.setOrganizador(organizador);
        torneo.setEstado(estado);
        return torneo;
    }

    static Inscripcion inscripcion(long id, Torneo torneo, Usuario jugador) {
        Inscripcion inscripcion = new Inscripcion();
        ReflectionTestUtils.setField(inscripcion, "id", id);
        inscripcion.setTorneo(torneo);
        inscripcion.setUsuario(jugador);
        return inscripcion;
    }

    static Inscripcion deEquipo(long id, Torneo torneo, String nombre, Usuario capitan) {
        Equipo equipo = new Equipo();
        equipo.setNombre(nombre);
        equipo.setCapitan(capitan);
        Inscripcion inscripcion = new Inscripcion();
        ReflectionTestUtils.setField(inscripcion, "id", id);
        inscripcion.setTorneo(torneo);
        inscripcion.setEquipo(equipo);
        return inscripcion;
    }

    /** De la llave, PROGRAMADO y sin fecha. */
    static Partido partido(long id, Torneo torneo, int ronda, int posicion) {
        Partido partido = new Partido();
        ReflectionTestUtils.setField(partido, "id", id);
        partido.setTorneo(torneo);
        partido.setRonda(ronda);
        partido.setPosicion(posicion);
        return partido;
    }

    static Grupo grupo(long id, Torneo torneo, String letra) {
        Grupo grupo = new Grupo(torneo, letra);
        ReflectionTestUtils.setField(grupo, "id", id);
        return grupo;
    }

    static Juega lado(Partido partido, Inscripcion inscripcion, Lado lado) {
        return new Juega(partido, inscripcion, lado);
    }
}
