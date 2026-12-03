package com.hydra.pica.plataforma_pica.inscripcion.service;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;

import com.hydra.pica.plataforma_pica.equipo.domain.Equipo;
import com.hydra.pica.plataforma_pica.inscripcion.domain.EstadoInscripcion;
import com.hydra.pica.plataforma_pica.inscripcion.domain.Inscripcion;
import com.hydra.pica.plataforma_pica.torneo.domain.EstadoTorneo;
import com.hydra.pica.plataforma_pica.torneo.domain.TipoParticipante;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;
import com.hydra.pica.plataforma_pica.user.domain.EstadoUsuario;
import com.hydra.pica.plataforma_pica.user.domain.Persona;
import com.hydra.pica.plataforma_pica.user.domain.Usuario;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.util.ReflectionTestUtils;

/** Las entidades de los unitarios de inscripción, armadas a mano y con el id que no tiene setter. */
final class Entidades {

    static final Instant AHORA = Instant.parse("2026-12-01T12:00:00Z");

    static final long ORGANIZADOR_ID = 1;
    static final long JUGADOR_ID = 2;
    static final long CAPITAN_ID = 3;
    static final long TORNEO_ID = 7;
    static final long INSCRIPCION_ID = 20;
    static final long EQUIPO_ID = 30;

    private Entidades() {
    }

    /** Activo, con persona: {@code usuario<id>}, {@code Nombre<id>} y {@code Apellido<id>}. */
    static Usuario usuario(long id) {
        Persona persona = new Persona();
        persona.setNombres("Nombre" + id);
        persona.setApellidos("Apellido" + id);
        Usuario usuario = new Usuario();
        ReflectionTestUtils.setField(usuario, "id", id);
        usuario.setUsername("usuario" + id);
        usuario.setEstado(EstadoUsuario.ACTIVO);
        usuario.setPersona(persona);
        return usuario;
    }

    /** La Copa: inscripción abierta hasta mañana, 8 lugares, $1000 y sin gastos; por equipos, nóminas de 2 a 3. */
    static Torneo torneo(TipoParticipante tipo) {
        Torneo torneo = new Torneo();
        ReflectionTestUtils.setField(torneo, "id", TORNEO_ID);
        torneo.setNombre("Copa");
        torneo.setOrganizador(usuario(ORGANIZADOR_ID));
        torneo.setTipoParticipante(tipo);
        torneo.setEstado(EstadoTorneo.INSCRIPCION_ABIERTA);
        torneo.setCierreInscripcionEn(AHORA.plus(Duration.ofDays(1)));
        torneo.setCupoMaximo(8);
        torneo.setValorInscripcion(new BigDecimal("1000"));
        if (tipo == TipoParticipante.EQUIPO) {
            torneo.setTamanioEquipo(2);
            torneo.setNominaMaxima(3);
        }
        return torneo;
    }

    static Equipo equipo(long id, Usuario capitan) {
        Equipo equipo = new Equipo();
        ReflectionTestUtils.setField(equipo, "id", id);
        equipo.setCapitan(capitan);
        equipo.setNombre("Los Halcones");
        return equipo;
    }

    static Inscripcion individual(long id, Torneo torneo, Usuario usuario, EstadoInscripcion estado) {
        Inscripcion inscripcion = inscripcion(id, torneo, estado);
        inscripcion.setUsuario(usuario);
        return inscripcion;
    }

    static Inscripcion deEquipo(long id, Torneo torneo, Equipo equipo, EstadoInscripcion estado) {
        Inscripcion inscripcion = inscripcion(id, torneo, estado);
        inscripcion.setEquipo(equipo);
        return inscripcion;
    }

    /** Lo que tira Spring cuando la base rechaza el insert o el update por esa constraint. */
    static DataIntegrityViolationException violacionDe(String constraint) {
        return new DataIntegrityViolationException("violación",
                new ConstraintViolationException("violación", new SQLException(), constraint));
    }

    static <T> T conId(T entidad, long id) {
        ReflectionTestUtils.setField(entidad, "id", id);
        return entidad;
    }

    private static Inscripcion inscripcion(long id, Torneo torneo, EstadoInscripcion estado) {
        Inscripcion inscripcion = new Inscripcion();
        ReflectionTestUtils.setField(inscripcion, "id", id);
        inscripcion.setTorneo(torneo);
        inscripcion.setEstado(estado);
        return inscripcion;
    }
}
