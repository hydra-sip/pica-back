package com.hydra.pica.plataforma_pica.notificacion.aviso;

import java.time.Instant;

import com.hydra.pica.plataforma_pica.inscripcion.domain.Inscripcion;
import com.hydra.pica.plataforma_pica.partido.domain.Juega;
import com.hydra.pica.plataforma_pica.partido.domain.Lado;
import com.hydra.pica.plataforma_pica.partido.domain.Partido;
import com.hydra.pica.plataforma_pica.torneo.domain.EstadoTorneo;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;
import com.hydra.pica.plataforma_pica.user.domain.Persona;
import com.hydra.pica.plataforma_pica.user.domain.Usuario;
import org.springframework.test.util.ReflectionTestUtils;

/** Entidades armadas a mano para los unitarios de los avisos: con su id y sin base. */
final class Entidades {

    private Entidades() {
    }

    /** Se llama "{nombre} Test". */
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

    /** "Copa Test", de fútbol, con el slug "copa-test". */
    static Torneo torneo(Usuario organizador) {
        Torneo torneo = new Torneo();
        ReflectionTestUtils.setField(torneo, "id", 1L);
        torneo.setNombre("Copa Test");
        torneo.setDisciplina("Fútbol");
        torneo.setSlug("copa-test");
        torneo.setOrganizador(organizador);
        torneo.setEstado(EstadoTorneo.EN_CURSO);
        return torneo;
    }

    static Inscripcion inscripcion(long id, Torneo torneo, Usuario jugador, Instant creadaEn) {
        Inscripcion inscripcion = new Inscripcion();
        ReflectionTestUtils.setField(inscripcion, "id", id);
        ReflectionTestUtils.setField(inscripcion, "creadoEn", creadaEn);
        inscripcion.setTorneo(torneo);
        inscripcion.setUsuario(jugador);
        return inscripcion;
    }

    static Partido partido(long id, Torneo torneo, int ronda, int posicion) {
        Partido partido = new Partido();
        ReflectionTestUtils.setField(partido, "id", id);
        partido.setTorneo(torneo);
        partido.setRonda(ronda);
        partido.setPosicion(posicion);
        return partido;
    }

    static Juega lado(Partido partido, Inscripcion inscripcion, Lado lado) {
        return new Juega(partido, inscripcion, lado);
    }
}
