package com.hydra.pica.plataforma_pica.inscripcion.service;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import com.hydra.pica.plataforma_pica.common.error.ConflictoException;
import com.hydra.pica.plataforma_pica.common.error.NoEncontradoException;
import com.hydra.pica.plataforma_pica.common.error.ProhibidoException;
import com.hydra.pica.plataforma_pica.control.service.BloqueoService;
import com.hydra.pica.plataforma_pica.equipo.domain.Equipo;
import com.hydra.pica.plataforma_pica.equipo.domain.Nomina;
import com.hydra.pica.plataforma_pica.equipo.domain.UsuarioEquipo;
import com.hydra.pica.plataforma_pica.equipo.domain.UsuarioEquipoId;
import com.hydra.pica.plataforma_pica.equipo.repository.NominaRepository;
import com.hydra.pica.plataforma_pica.equipo.repository.UsuarioEquipoRepository;
import com.hydra.pica.plataforma_pica.inscripcion.domain.EstadoInscripcion;
import com.hydra.pica.plataforma_pica.inscripcion.domain.Inscripcion;
import com.hydra.pica.plataforma_pica.inscripcion.domain.MotivoCierre;
import com.hydra.pica.plataforma_pica.inscripcion.dto.InscripcionDetalle;
import com.hydra.pica.plataforma_pica.inscripcion.dto.RepartoIntegrante;
import com.hydra.pica.plataforma_pica.inscripcion.repository.InscripcionRepository;
import com.hydra.pica.plataforma_pica.inscripcion.repository.ReemplazoRepository;
import com.hydra.pica.plataforma_pica.torneo.domain.EstadoTorneo;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;
import com.hydra.pica.plataforma_pica.torneo.repository.ReprogramacionRepository;
import com.hydra.pica.plataforma_pica.torneo.repository.TorneoRepository;
import com.hydra.pica.plataforma_pica.user.domain.EstadoUsuario;
import com.hydra.pica.plataforma_pica.user.domain.Usuario;
import com.hydra.pica.plataforma_pica.user.dto.UsuarioPublico;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Lo que comparten {@link InscripcionService}, {@link PagoInscripcionService} y {@link ReemplazoInscripcionService}:
 * cargar la inscripción, saber de quién es, las validaciones del usuario y del torneo, el bloqueo de la fila del
 * torneo, el cupo y el detalle que devuelven.
 */
@Component
@RequiredArgsConstructor
class InscripcionComun {

    /** Las que ocupan al usuario en el torneo: no puede tener otra. */
    static final List<EstadoInscripcion> ACTIVAS =
            List.of(EstadoInscripcion.PENDIENTE_PAGO, EstadoInscripcion.CONFIRMADA);

    private final InscripcionRepository inscripcionRepository;
    private final TorneoRepository torneoRepository;
    private final NominaRepository nominaRepository;
    private final UsuarioEquipoRepository usuarioEquipoRepository;
    private final CierreInscripcion cierreInscripcion;
    private final BloqueoService bloqueoService;
    private final ReprogramacionRepository reprogramacionRepository;
    private final ReemplazoRepository reemplazoRepository;
    private final Clock clock;

    Inscripcion buscar(Long id) {
        return inscripcionRepository.findById(id).orElseThrow(() -> noEncontrada(id));
    }

    boolean figuraEnLaNomina(Inscripcion inscripcion, Long usuarioId) {
        return inscripcion.esDeEquipo()
                && nominaRepository.existsByIdInscripcionIdAndIdUsuarioId(inscripcion.getId(), usuarioId);
    }

    /** El capitán le propuso entrar a la inscripción por un reemplazo y todavía no respondió: la puede ver. */
    boolean tieneReemplazoPendiente(Inscripcion inscripcion, Long usuarioId) {
        return inscripcion.esDeEquipo() && reemplazoRepository
                .findByInscripcionIdAndEntraIdAndAceptadoEnIsNull(inscripcion.getId(), usuarioId).isPresent();
    }

    // el dueño: el participante de la individual, o el capitán del equipo de la de equipo
    boolean esDe(Inscripcion inscripcion, Long usuarioId) {
        Usuario titular = inscripcion.titular();
        return titular != null && titular.getId().equals(usuarioId);
    }

    NoEncontradoException noEncontrada(Long id) {
        return new NoEncontradoException(CodigoError.INSCRIPCION_NO_ENCONTRADA, "No existe la inscripción " + id);
    }

    void validarUsuario(Usuario usuario) {
        // la baja deja el estado como estaba (PICA-503); en una nómina llega por un join, que no lo filtra
        if (usuario.getEliminadoEn() != null) {
            throw new ConflictoException(CodigoError.USUARIO_NO_ACTIVO,
                    "El usuario " + usuario.getId() + " está dado de baja");
        }
        if (usuario.getEstado() == EstadoUsuario.ACTIVO) {
            return;
        }
        if (usuario.getEstado() == EstadoUsuario.BLOQUEADO) {
            throw new ProhibidoException(CodigoError.USUARIO_BLOQUEADO,
                    "El usuario " + usuario.getId() + " está bloqueado");
        }
        // pendiente de verificación, o cualquier estado que se agregue después
        throw new ConflictoException(CodigoError.USUARIO_NO_ACTIVO,
                "El usuario " + usuario.getId() + " no está activo");
    }

    void validarTorneoAbierto(Torneo torneo) {
        if (torneo.getEliminadoEn() != null) {
            throw new NoEncontradoException(CodigoError.TORNEO_NO_ENCONTRADO, "No existe el torneo " + torneo.getId());
        }
        if (torneo.getEstado() != EstadoTorneo.INSCRIPCION_ABIERTA || !torneo.getCierreInscripcionEn().isAfter(Instant.now(clock))) {
            throw new ConflictoException(CodigoError.INSCRIPCION_NO_ABIERTA,
                    "El torneo " + torneo.getId() + " no tiene la inscripción abierta");
        }
    }

    /**
     * Mientras su organizador está bloqueado, el torneo no suma inscripciones: no se empieza, no se confirma ni se
     * paga ninguna. Las que ya existían quedan como están y no se mueve plata (HU-703).
     */
    void validarOrganizadorNoBloqueado(Torneo torneo) {
        if (bloqueoService.estaBloqueado(torneo.getOrganizador())) {
            throw new ConflictoException(CodigoError.ORGANIZADOR_BLOQUEADO,
                    "El organizador del torneo " + torneo.getId() + " está bloqueado: la inscripción está suspendida");
        }
    }

    Torneo torneoBloqueado(Long torneoId) {
        return torneoRepository.buscarBloqueado(torneoId)
                .orElseThrow(() -> new NoEncontradoException(CodigoError.TORNEO_NO_ENCONTRADO, "No existe el torneo " + torneoId));
    }

    // solo las confirmadas ocupan cupo
    long confirmadas(Long torneoId) {
        return inscripcionRepository.countByTorneoIdAndEstado(torneoId, EstadoInscripcion.CONFIRMADA);
    }

    void validarCupo(Torneo torneo) {
        if (confirmadas(torneo.getId()) >= torneo.getCupoMaximo()) {
            throw new ConflictoException(CodigoError.CUPO_COMPLETO, "El torneo " + torneo.getId() + " ya no tiene cupo");
        }
    }

    void validarQueNoOrganiza(Torneo torneo, Long usuarioId) {
        if (torneo.getOrganizador().getId().equals(usuarioId) || torneoRepository.esArbitro(torneo.getId(), usuarioId)) {
            throw new ProhibidoException(CodigoError.INSCRIPCION_NO_PERMITIDA_EN_TORNEO,
                    "El organizador y los árbitros del torneo no se inscriben en él");
        }
    }

    // los de equipo llevan además el equipo, la nómina, quiénes no aceptaron todavía y la invitación de quien mira;
    // el rol es el de usuarioId
    InscripcionDetalle detalleDe(Inscripcion inscripcion, Long usuarioId) {
        if (!inscripcion.esDeEquipo()) {
            return InscripcionDetalle.de(inscripcion, null, null, usuarioId);
        }
        List<UsuarioPublico> nomina = nominaRepository.jugadoresDe(inscripcion.getId()).stream()
                .map(UsuarioPublico::desde).toList();
        List<Nomina> filas = nominaRepository.findAllByIdInscripcionId(inscripcion.getId());
        Set<Long> sinAceptar = filas.stream().filter(fila -> !fila.estaAceptada())
                .map(fila -> fila.getId().getUsuarioId()).collect(Collectors.toSet());
        List<Long> pendientes = nomina.stream().map(UsuarioPublico::id).filter(sinAceptar::contains).toList();
        return InscripcionDetalle.de(inscripcion, nomina, repartoDe(filas, nomina), pendientes,
                invitacionDe(inscripcion, sinAceptar, usuarioId), usuarioId);
    }

    private InscripcionDetalle.Invitacion invitacionDe(Inscripcion inscripcion, Set<Long> sinAceptar, Long usuarioId) {
        if (usuarioId == null) {
            return null;
        }
        if (sinAceptar.contains(usuarioId)) {
            return new InscripcionDetalle.Invitacion(InscripcionDetalle.TipoInvitacion.NOMINA, null);
        }
        return reemplazoRepository.findByInscripcionIdAndEntraIdAndAceptadoEnIsNull(inscripcion.getId(), usuarioId)
                .map(reemplazo -> new InscripcionDetalle.Invitacion(InscripcionDetalle.TipoInvitacion.REEMPLAZO,
                        UsuarioPublico.desde(reemplazo.getSale())))
                .orElse(null);
    }

    // el % de cada uno, en el orden de la nómina; nulo si la inscripción se liquida con todo al capitán
    private List<RepartoIntegrante> repartoDe(List<Nomina> filas, List<UsuarioPublico> nomina) {
        Map<Long, BigDecimal> pcts = new HashMap<>();
        for (Nomina fila : filas) {
            if (fila.getPctPremio() == null) {
                return null;
            }
            pcts.put(fila.getId().getUsuarioId(), fila.getPctPremio());
        }
        return nomina.stream().map(u -> new RepartoIntegrante(u.id(), pcts.get(u.id()))).toList();
    }

    // los que todavía no son integrantes se suman; un integrante dado de baja que se vuelve a cargar se reactiva
    void sumarAlEquipo(Equipo equipo, List<Usuario> jugadores) {
        for (Usuario jugador : jugadores) {
            UsuarioEquipoId id = new UsuarioEquipoId(jugador.getId(), equipo.getId());
            usuarioEquipoRepository.findById(id).ifPresentOrElse(
                    integrante -> integrante.setEliminadoEn(null),
                    () -> usuarioEquipoRepository.save(new UsuarioEquipo(jugador, equipo)));
        }
        usuarioEquipoRepository.flush();
    }

    /**
     * Un invitado necesita su fila en usuario_equipo (la piden las FK de la nómina y del reemplazo) pero no es
     * integrante hasta que acepta: si no la tenía, se crea dada de baja. Si ya era integrante, queda como estaba.
     */
    void invitarAlEquipo(Equipo equipo, Usuario jugador) {
        UsuarioEquipoId id = new UsuarioEquipoId(jugador.getId(), equipo.getId());
        if (usuarioEquipoRepository.findById(id).isEmpty()) {
            UsuarioEquipo invitado = new UsuarioEquipo(jugador, equipo);
            invitado.setEliminadoEn(Instant.now(clock));
            usuarioEquipoRepository.save(invitado);
        }
        usuarioEquipoRepository.flush();
    }

    /** Al rechazar: deja de ser integrante si no es el capitán ni figura aceptado en otra nómina del equipo. */
    void sacarDelEquipoSiNoJuega(Equipo equipo, Long usuarioId) {
        if (equipo.getCapitan().getId().equals(usuarioId)
                || nominaRepository.existsByIdUsuarioIdAndIdEquipoIdAndAceptadaEnIsNotNull(usuarioId, equipo.getId())) {
            return;
        }
        usuarioEquipoRepository.findById(new UsuarioEquipoId(usuarioId, equipo.getId()))
                .filter(integrante -> integrante.getEliminadoEn() == null)
                .ifPresent(integrante -> integrante.setEliminadoEn(Instant.now(clock)));
        usuarioEquipoRepository.flush();
    }

    // HU-206: la confirmación que completa el cupo cierra la inscripción en la misma transacción, con el torneo ya
    // bloqueado; así nadie más llega a pagar. El cierre es automático: no lo hace quien paga. Mientras corre el plazo
    // de una reprogramación (CR-01) no se cierra: los que rechacen la nueva fecha todavía pueden liberar lugares, y
    // al vencer el plazo se cierra si el cupo sigue completo
    void cerrarSiSeCompletoElCupo(Torneo torneo) {
        if (confirmadas(torneo.getId()) >= torneo.getCupoMaximo()
                && !reprogramacionRepository.existsByTorneoIdAndPlazoProcesadoEnIsNull(torneo.getId())) {
            cierreInscripcion.cerrar(torneo, MotivoCierre.CUPO, null);
        }
    }
}
