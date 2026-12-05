package com.hydra.pica.plataforma_pica.inscripcion.service;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import com.hydra.pica.plataforma_pica.common.error.ConflictoException;
import com.hydra.pica.plataforma_pica.common.error.NoEncontradoException;
import com.hydra.pica.plataforma_pica.equipo.domain.Nomina;
import com.hydra.pica.plataforma_pica.equipo.repository.NominaRepository;
import com.hydra.pica.plataforma_pica.inscripcion.domain.EstadoInscripcion;
import com.hydra.pica.plataforma_pica.inscripcion.domain.Inscripcion;
import com.hydra.pica.plataforma_pica.inscripcion.domain.Reemplazo;
import com.hydra.pica.plataforma_pica.inscripcion.domain.RepartoPremio;
import com.hydra.pica.plataforma_pica.inscripcion.dto.InscripcionDetalle;
import com.hydra.pica.plataforma_pica.inscripcion.event.InvitacionRespondida;
import com.hydra.pica.plataforma_pica.inscripcion.repository.InscripcionRepository;
import com.hydra.pica.plataforma_pica.inscripcion.repository.ReemplazoRepository;
import com.hydra.pica.plataforma_pica.user.domain.Usuario;
import com.hydra.pica.plataforma_pica.user.repository.UsuarioRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * La respuesta del invitado. Nadie entra a una nómina sin aceptar: el capitán invita al armar el borrador y al
 * proponer un reemplazo, y cada invitado acepta o rechaza su lugar. Mientras haya alguien pendiente el borrador no se
 * confirma ({@link InscripcionService#confirmar}) y un reemplazo no cambia la nómina.
 *
 * <p>Sin invitación pendiente en esa inscripción (no existe, nunca lo invitaron o ya respondió) es 404
 * INVITACION_NO_ENCONTRADA, igual para cualquiera: así no se sabe qué inscripciones existen.
 */
@Service
@RequiredArgsConstructor
public class InvitacionInscripcionService {

    private final InscripcionRepository inscripcionRepository;
    private final NominaRepository nominaRepository;
    private final ReemplazoRepository reemplazoRepository;
    private final UsuarioRepository usuarioRepository;
    private final ReemplazoInscripcionService reemplazoService;
    private final InscripcionComun comun;
    private final ApplicationEventPublisher eventos;
    private final Clock clock;

    /**
     * Acepta. En la nómina de un borrador queda aceptado y pasa a ser integrante del equipo; en un reemplazo se hace
     * el cambio en la nómina, con las reglas del reemplazo. Bloquea la fila del torneo, como el resto de los cambios
     * de una inscripción.
     */
    @Transactional
    public InscripcionDetalle aceptar(Long usuarioId, Long id) {
        Inscripcion inscripcion = bloquearConInvitacion(usuarioId, id);
        Optional<Nomina> enNomina = invitacionEnNomina(usuarioId, id);
        if (enNomina.isPresent()) {
            exigirBorrador(inscripcion);
            Usuario jugador = usuarioRepository.findById(usuarioId).orElseThrow(() -> noHay(id));
            comun.validarUsuario(jugador);
            comun.sumarAlEquipo(inscripcion.getEquipo(), List.of(jugador));
            enNomina.get().setAceptadaEn(Instant.now(clock));
            nominaRepository.saveAndFlush(enNomina.get());
            eventos.publishEvent(new InvitacionRespondida(id, usuarioId, true, false));
            return comun.detalleDe(inscripcion, usuarioId);
        }
        Reemplazo reemplazo = reemplazoPendiente(usuarioId, id).orElseThrow(() -> noHay(id));
        reemplazoService.aplicar(inscripcion, reemplazo, inscripcion.getTorneo());
        eventos.publishEvent(new InvitacionRespondida(id, usuarioId, true, true));
        return comun.detalleDe(inscripcion, usuarioId);
    }

    /**
     * Rechaza. De la nómina de un borrador sale y el reparto vuelve a partes iguales entre los que quedan; un
     * reemplazo se descarta y la nómina queda como estaba. En los dos casos deja de ser integrante del equipo si no
     * juega en otra nómina suya.
     */
    @Transactional
    public void rechazar(Long usuarioId, Long id) {
        Inscripcion inscripcion = bloquearConInvitacion(usuarioId, id);
        Optional<Nomina> enNomina = invitacionEnNomina(usuarioId, id);
        if (enNomina.isPresent()) {
            exigirBorrador(inscripcion);
            nominaRepository.delete(enNomina.get());
            nominaRepository.flush();
            repartirEnPartesIguales(inscripcion);
            comun.sacarDelEquipoSiNoJuega(inscripcion.getEquipo(), usuarioId);
            eventos.publishEvent(new InvitacionRespondida(id, usuarioId, false, false));
            return;
        }
        Reemplazo reemplazo = reemplazoPendiente(usuarioId, id).orElseThrow(() -> noHay(id));
        reemplazoRepository.delete(reemplazo);
        reemplazoRepository.flush();
        comun.sacarDelEquipoSiNoJuega(inscripcion.getEquipo(), usuarioId);
        eventos.publishEvent(new InvitacionRespondida(id, usuarioId, false, true));
    }

    // Primero se fija que haya una invitación (si no, 404 sin bloquear nada); después bloquea la fila del torneo y
    // recién ahí carga la inscripción y vuelve a mirar la invitación, porque otro pedido pudo cambiarlas mientras
    // tanto. Es el mismo orden que el resto de los cambios de una inscripción.
    private Inscripcion bloquearConInvitacion(Long usuarioId, Long id) {
        // con exists y no con las entidades: cargadas antes del bloqueo quedarían viejas en el contexto
        if (!nominaRepository.existsByIdInscripcionIdAndIdUsuarioIdAndAceptadaEnIsNull(id, usuarioId)
                && !reemplazoRepository.existsByInscripcionIdAndEntraIdAndAceptadoEnIsNull(id, usuarioId)) {
            throw noHay(id);
        }
        Long torneoId = inscripcionRepository.torneoIdDe(id).orElseThrow(() -> noHay(id));
        comun.torneoBloqueado(torneoId);
        Inscripcion inscripcion = comun.buscar(id);
        if (invitacionEnNomina(usuarioId, id).isEmpty() && reemplazoPendiente(usuarioId, id).isEmpty()) {
            throw noHay(id);
        }
        return inscripcion;
    }

    private Optional<Nomina> invitacionEnNomina(Long usuarioId, Long id) {
        return nominaRepository.findByIdInscripcionIdAndIdUsuarioId(id, usuarioId).filter(fila -> !fila.estaAceptada());
    }

    private Optional<Reemplazo> reemplazoPendiente(Long usuarioId, Long id) {
        return reemplazoRepository.findByInscripcionIdAndEntraIdAndAceptadoEnIsNull(id, usuarioId);
    }

    // la nómina de un borrador: después de confirmar ya no hay pendientes, y una cancelada no se juega
    private void exigirBorrador(Inscripcion inscripcion) {
        if (inscripcion.getEstado() != EstadoInscripcion.BORRADOR) {
            throw new ConflictoException(CodigoError.INSCRIPCION_NO_EDITABLE, "La inscripción " + inscripcion.getId()
                    + " está " + inscripcion.getEstado() + ": la invitación ya no se puede responder");
        }
    }

    // sin uno de la nómina el reparto ya no suma 100: vuelve a partes iguales, como cuando el capitán la edita
    private void repartirEnPartesIguales(Inscripcion inscripcion) {
        List<Nomina> filas = nominaRepository.findAllByIdInscripcionId(inscripcion.getId());
        if (filas.isEmpty() || filas.stream().anyMatch(fila -> fila.getPctPremio() == null)) {
            return;
        }
        Map<Long, BigDecimal> reparto = RepartoPremio.partesIguales(
                filas.stream().map(fila -> fila.getId().getUsuarioId()).toList(),
                inscripcion.getEquipo().getCapitan().getId());
        filas.forEach(fila -> fila.setPctPremio(reparto.get(fila.getId().getUsuarioId())));
        nominaRepository.saveAllAndFlush(filas);
    }

    private static NoEncontradoException noHay(Long id) {
        return new NoEncontradoException(CodigoError.INVITACION_NO_ENCONTRADA,
                "No tenés una invitación pendiente en la inscripción " + id);
    }
}
