package com.hydra.pica.plataforma_pica.inscripcion.service;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.List;

import com.hydra.pica.plataforma_pica.common.error.ApiException;
import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import com.hydra.pica.plataforma_pica.common.error.ConflictoException;
import com.hydra.pica.plataforma_pica.common.error.NoEncontradoException;
import com.hydra.pica.plataforma_pica.equipo.domain.Equipo;
import com.hydra.pica.plataforma_pica.equipo.domain.Nomina;
import com.hydra.pica.plataforma_pica.equipo.domain.NominaId;
import com.hydra.pica.plataforma_pica.equipo.repository.NominaRepository;
import com.hydra.pica.plataforma_pica.inscripcion.domain.EstadoInscripcion;
import com.hydra.pica.plataforma_pica.inscripcion.domain.Inscripcion;
import com.hydra.pica.plataforma_pica.inscripcion.domain.Reemplazo;
import com.hydra.pica.plataforma_pica.inscripcion.dto.InscripcionDetalle;
import com.hydra.pica.plataforma_pica.inscripcion.dto.ReemplazoDetalle;
import com.hydra.pica.plataforma_pica.inscripcion.dto.ReemplazoRequest;
import com.hydra.pica.plataforma_pica.inscripcion.event.JugadoresInvitados;
import com.hydra.pica.plataforma_pica.inscripcion.repository.InscripcionRepository;
import com.hydra.pica.plataforma_pica.inscripcion.repository.ReemplazoRepository;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;
import com.hydra.pica.plataforma_pica.user.domain.Usuario;
import com.hydra.pica.plataforma_pica.user.dto.UsuarioPublico;
import com.hydra.pica.plataforma_pica.user.repository.UsuarioRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Los reemplazos en la nómina de un equipo ya confirmado: el capitán cambia un jugador por otro mientras la
 * inscripción del torneo siga abierta, y quedan registrados. El cambio se hace recién cuando el que entra acepta
 * ({@link InvitacionInscripcionService}); hasta entonces el reemplazo queda pendiente.
 */
@Service
@RequiredArgsConstructor
public class ReemplazoInscripcionService {

    private final InscripcionRepository inscripcionRepository;
    private final UsuarioRepository usuarioRepository;
    private final NominaRepository nominaRepository;
    private final ReemplazoRepository reemplazoRepository;
    private final InscripcionComun comun;
    private final ApplicationEventPublisher eventos;
    private final Clock clock;

    @Transactional
    public InscripcionDetalle reemplazar(Long usuarioId, Long id, ReemplazoRequest request) {
        if (request == null || request.saleUsuarioId() == null || request.entraUsuarioId() == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, CodigoError.VALIDACION, "Hay que indicar quién sale y quién entra");
        }
        if (request.saleUsuarioId().equals(request.entraUsuarioId())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, CodigoError.VALIDACION,
                    "El usuario que sale y el que entra tienen que ser distintos");
        }

        Long torneoId = inscripcionRepository.torneoIdDeInscripcionPropia(id, usuarioId)
                .orElseThrow(() -> comun.noEncontrada(id));
        Torneo torneo = comun.torneoBloqueado(torneoId);
        Inscripcion inscripcion = comun.buscar(id);
        if (!inscripcion.esDeEquipo()) {
            throw new ConflictoException(CodigoError.REEMPLAZO_INVALIDO,
                    "Una inscripción individual no tiene nómina para reemplazar");
        }
        if (inscripcion.getEstado() != EstadoInscripcion.CONFIRMADA) {
            throw new ConflictoException(CodigoError.INSCRIPCION_NO_EDITABLE,
                    "La inscripción " + id + " está " + inscripcion.getEstado() + ": solo se reemplaza en CONFIRMADA");
        }
        comun.validarTorneoAbierto(torneo);
        Usuario entra = usuarioRepository.findById(request.entraUsuarioId())
                .orElseThrow(() -> new NoEncontradoException(CodigoError.USUARIO_NO_ENCONTRADO,
                        "No existe el usuario " + request.entraUsuarioId()));
        Usuario sale = validarCambio(inscripcion, torneo, request.saleUsuarioId(), entra);

        // nadie entra sin aceptar: el reemplazo queda pendiente y la nómina no cambia hasta que el que entra acepta.
        // Uno nuevo para el mismo que sale (o para el mismo que entra) descarta al pendiente anterior.
        Equipo equipo = inscripcion.getEquipo();
        for (Reemplazo anterior : reemplazoRepository.findAllByInscripcionIdAndAceptadoEnIsNull(id)) {
            if (anterior.getSale().getId().equals(sale.getId()) || anterior.getEntra().getId().equals(entra.getId())) {
                Long descartado = anterior.getEntra().getId();
                reemplazoRepository.delete(anterior);
                reemplazoRepository.flush();
                if (!descartado.equals(entra.getId())) {
                    comun.sacarDelEquipoSiNoJuega(equipo, descartado);
                }
            }
        }
        comun.invitarAlEquipo(equipo, entra);
        reemplazoRepository.saveAndFlush(new Reemplazo(inscripcion, equipo, sale, entra, inscripcion.titular()));
        eventos.publishEvent(new JugadoresInvitados(id, List.of(entra.getId()), true));
        return comun.detalleDe(inscripcion, usuarioId);
    }

    /**
     * El que entra aceptó: se hace el cambio, con las mismas reglas que al proponerlo porque pudo pasar tiempo (la
     * inscripción del torneo pudo cerrar, el que entra pudo anotarse en otro equipo). El torneo ya está bloqueado.
     */
    void aplicar(Inscripcion inscripcion, Reemplazo reemplazo, Torneo torneo) {
        if (inscripcion.getEstado() != EstadoInscripcion.CONFIRMADA) {
            throw new ConflictoException(CodigoError.INSCRIPCION_NO_EDITABLE, "La inscripción " + inscripcion.getId()
                    + " está " + inscripcion.getEstado() + ": solo se reemplaza en CONFIRMADA");
        }
        comun.validarTorneoAbierto(torneo);
        Usuario entra = reemplazo.getEntra();
        Usuario sale = validarCambio(inscripcion, torneo, reemplazo.getSale().getId(), entra);
        Long id = inscripcion.getId();
        Equipo equipo = inscripcion.getEquipo();
        comun.sumarAlEquipo(equipo, List.of(entra));
        // el que entra hereda el % del que sale (CR-05); si no había reparto, tampoco lo hay
        BigDecimal pctDelQueSale = nominaRepository.findById(new NominaId(sale.getId(), equipo.getId(), id))
                .map(Nomina::getPctPremio).orElse(null);
        nominaRepository.deleteById(new NominaId(sale.getId(), equipo.getId(), id));
        nominaRepository.flush();
        Nomina nueva = new Nomina(entra.getId(), equipo.getId(), id, pctDelQueSale);
        nueva.setAceptadaEn(Instant.now(clock));
        nominaRepository.saveAndFlush(nueva);
        reemplazo.setAceptadoEn(Instant.now(clock));
        reemplazoRepository.saveAndFlush(reemplazo);
    }

    // el que sale está en la nómina y no es el capitán; el que entra no está, sigue activo, no organiza ni arbitra
    // y no figura en otra inscripción activa del torneo
    private Usuario validarCambio(Inscripcion inscripcion, Torneo torneo, Long saleUsuarioId, Usuario entra) {
        Long id = inscripcion.getId();
        Long capitanId = inscripcion.titular().getId();
        if (saleUsuarioId.equals(capitanId)
                || !nominaRepository.existsByIdInscripcionIdAndIdUsuarioId(id, saleUsuarioId)
                || nominaRepository.existsByIdInscripcionIdAndIdUsuarioId(id, entra.getId())) {
            throw new ConflictoException(CodigoError.REEMPLAZO_INVALIDO,
                    "El jugador no se puede reemplazar en la nómina de la inscripción " + id);
        }
        Usuario sale = usuarioRepository.findById(saleUsuarioId)
                .orElseThrow(() -> new NoEncontradoException(CodigoError.USUARIO_NO_ENCONTRADO,
                        "No existe el usuario " + saleUsuarioId));
        comun.validarUsuario(entra);
        comun.validarQueNoOrganiza(torneo, entra.getId());
        if (nominaRepository.figuraEnOtraInscripcion(torneo.getId(), entra.getId(), InscripcionComun.ACTIVAS, id)) {
            throw new ConflictoException(CodigoError.JUGADOR_YA_INSCRIPTO,
                    "El jugador " + entra.getId() + " ya figura en otra inscripción activa del torneo " + torneo.getId())
                    .con("jugador", UsuarioPublico.desde(entra));
        }
        return sale;
    }

    @Transactional(readOnly = true)
    public List<ReemplazoDetalle> reemplazos(Long usuarioId, Long id) {
        Inscripcion inscripcion = comun.buscar(id);
        boolean organiza = inscripcion.getTorneo().getOrganizador().getId().equals(usuarioId);
        if (!organiza && !comun.esDe(inscripcion, usuarioId) && !comun.figuraEnLaNomina(inscripcion, usuarioId)
                && !comun.tieneReemplazoPendiente(inscripcion, usuarioId)) {
            throw comun.noEncontrada(id);
        }
        return reemplazoRepository.findAllByInscripcionIdOrderByCreadoEnAscIdAsc(id).stream()
                .map(ReemplazoDetalle::de)
                .toList();
    }
}
