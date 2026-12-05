package com.hydra.pica.plataforma_pica.realtime.listener;

import java.math.BigDecimal;

import com.hydra.pica.plataforma_pica.partido.dto.BracketTorneo;
import com.hydra.pica.plataforma_pica.inscripcion.event.InscripcionPagada;
import com.hydra.pica.plataforma_pica.partido.event.CheckinHecho;
import com.hydra.pica.plataforma_pica.partido.event.PartidoSinPresentes;
import com.hydra.pica.plataforma_pica.partido.event.ResultadoCargado;
import com.hydra.pica.plataforma_pica.partido.event.ResultadoConfirmado;
import com.hydra.pica.plataforma_pica.partido.event.ResultadoObjetado;
import com.hydra.pica.plataforma_pica.partido.service.BracketService;
import com.hydra.pica.plataforma_pica.realtime.dto.EventoRifaMessage;
import com.hydra.pica.plataforma_pica.realtime.dto.EventoTorneoMessage;
import com.hydra.pica.plataforma_pica.realtime.service.RealtimeNotifier;
import com.hydra.pica.plataforma_pica.rifa.domain.EstadoNumero;
import com.hydra.pica.plataforma_pica.rifa.domain.EstadoRifa;
import com.hydra.pica.plataforma_pica.rifa.domain.RepartoRifa;
import com.hydra.pica.plataforma_pica.rifa.domain.Rifa;
import com.hydra.pica.plataforma_pica.rifa.event.NumerosVendidos;
import com.hydra.pica.plataforma_pica.rifa.event.FondosReclamoLiberados;
import com.hydra.pica.plataforma_pica.rifa.event.ReclamoRifaRegistrado;
import com.hydra.pica.plataforma_pica.rifa.event.ReclamoRifaResuelto;
import com.hydra.pica.plataforma_pica.rifa.event.ReservaRifaCambiada;
import com.hydra.pica.plataforma_pica.rifa.event.RifaCancelada;
import com.hydra.pica.plataforma_pica.rifa.event.RifaSorteada;
import com.hydra.pica.plataforma_pica.rifa.event.VentaRifaCerrada;
import com.hydra.pica.plataforma_pica.rifa.repository.NumeroRepository;
import com.hydra.pica.plataforma_pica.rifa.repository.RifaRepository;
import com.hydra.pica.plataforma_pica.torneo.domain.EstadoTorneo;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;

import com.hydra.pica.plataforma_pica.torneo.event.DesignacionRespondida;
import com.hydra.pica.plataforma_pica.torneo.event.ReprogramacionRechazada;
import com.hydra.pica.plataforma_pica.torneo.event.TorneoEstadoCambiado;
import com.hydra.pica.plataforma_pica.torneo.event.TorneoReprogramado;
import com.hydra.pica.plataforma_pica.torneo.repository.TorneoRepository;
import com.hydra.pica.plataforma_pica.torneo.service.PozoTorneoService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Escucha eventos de dominio y publica actualizaciones por WebSocket a /topic/torneos/{id}
 * y /topic/rifas/{id} (HU-305, T305-1).
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class RealtimeEventListener {

    private final RealtimeNotifier realtimeNotifier;
    private final BracketService bracketService;
    private final TorneoRepository torneoRepository;
    private final PozoTorneoService pozoTorneoService;
    private final RifaRepository rifaRepository;
    private final NumeroRepository numeroRepository;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onResultadoConfirmado(ResultadoConfirmado evento) {
        log.info("Resultado confirmado para partido {} en torneo {}. Finalizado: {}",
                evento.partidoId(), evento.torneoId(), evento.torneoFinalizado());

        BracketTorneo bracket = obtenerBracket(evento.torneoId());
        EstadoTorneo estado = evento.torneoFinalizado() ? EstadoTorneo.FINALIZADO : obtenerEstadoTorneo(evento.torneoId());
        BigDecimal pozo = pozoTorneoService.calcularPozo(evento.torneoId());

        EventoTorneoMessage mensaje = new EventoTorneoMessage(
                "RESULTADO_CONFIRMADO",
                evento.torneoId(),
                estado,
                evento.partidoId(),
                evento.ganadorId(),
                evento.torneoFinalizado(),
                bracket,
                pozo
        );

        realtimeNotifier.publicarTorneo(evento.torneoId(), mensaje);
    }

    /** Se cargó un resultado: el rival lo ve para aceptarlo u objetarlo sin recargar la página. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onResultadoCargado(ResultadoCargado evento) {
        publicarDelPartido("RESULTADO_CARGADO", evento.torneoId(), evento.partidoId());
    }

    /** Un lado hizo check-in: el rival lo ve y, con los dos presentes, puede cargar el resultado. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onCheckinHecho(CheckinHecho evento) {
        publicarDelPartido("CHECKIN_HECHO", evento.torneoId(), evento.partidoId());
    }

    private void publicarDelPartido(String tipo, Long torneoId, Long partidoId) {
        log.info("{} en el partido {} del torneo {}", tipo, partidoId, torneoId);
        realtimeNotifier.publicarTorneo(torneoId, new EventoTorneoMessage(tipo, torneoId,
                obtenerEstadoTorneo(torneoId), partidoId, null, false, obtenerBracket(torneoId),
                pozoTorneoService.calcularPozo(torneoId)));
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onResultadoObjetado(ResultadoObjetado evento) {
        log.info("Resultado objetado para partido {} en torneo {}", evento.partidoId(), evento.torneoId());

        BracketTorneo bracket = obtenerBracket(evento.torneoId());
        EstadoTorneo estado = obtenerEstadoTorneo(evento.torneoId());
        BigDecimal pozo = pozoTorneoService.calcularPozo(evento.torneoId());

        EventoTorneoMessage mensaje = new EventoTorneoMessage(
                "RESULTADO_OBJETADO",
                evento.torneoId(),
                estado,
                evento.partidoId(),
                null,
                false,
                bracket,
                pozo
        );

        realtimeNotifier.publicarTorneo(evento.torneoId(), mensaje);
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onPartidoSinPresentes(PartidoSinPresentes evento) {
        log.info("Partido {} sin presentes en torneo {}", evento.partidoId(), evento.torneoId());

        EventoTorneoMessage mensaje = new EventoTorneoMessage(
                "PARTIDO_SIN_PRESENTES",
                evento.torneoId(),
                obtenerEstadoTorneo(evento.torneoId()),
                evento.partidoId(),
                null,
                false,
                obtenerBracket(evento.torneoId()),
                pozoTorneoService.calcularPozo(evento.torneoId())
        );

        realtimeNotifier.publicarTorneo(evento.torneoId(), mensaje);
    }

    /**
     * Alguien se bajó por la nueva fecha (CR-01-3): se liberó un lugar y bajó el pozo. La ficha y la consola vuelven a
     * pedir el torneo, las inscripciones y el historial.
     */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onReprogramacionRechazada(ReprogramacionRechazada evento) {
        log.info("Inscripción {} reintegrada por la reprogramación del torneo {}", evento.inscripcionId(),
                evento.torneoId());

        EventoTorneoMessage mensaje = new EventoTorneoMessage(
                "INSCRIPCION_REINTEGRADA",
                evento.torneoId(),
                obtenerEstadoTorneo(evento.torneoId()),
                null,
                null,
                false,
                null,
                pozoTorneoService.calcularPozo(evento.torneoId())
        );

        realtimeNotifier.publicarTorneo(evento.torneoId(), mensaje);
    }

    /** Cambiaron las fechas (CR-01-4): la ficha y la consola vuelven a pedir el torneo y el historial. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onTorneoReprogramado(TorneoReprogramado evento) {
        log.info("Torneo {} reprogramado", evento.torneoId());

        EventoTorneoMessage mensaje = new EventoTorneoMessage(
                "TORNEO_REPROGRAMADO",
                evento.torneoId(),
                obtenerEstadoTorneo(evento.torneoId()),
                null,
                null,
                false,
                obtenerBracket(evento.torneoId()),
                pozoTorneoService.calcularPozo(evento.torneoId())
        );

        realtimeNotifier.publicarTorneo(evento.torneoId(), mensaje);
    }

    /**
     * El árbitro aceptó o rechazó la designación (PICA-490): la consola vuelve a pedir los árbitros, así el organizador
     * ve si ya puede sortear sin recargar. No dice quién ni qué respondió: eso lo trae {@code GET /torneos/{id}/arbitros}.
     */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onDesignacionRespondida(DesignacionRespondida evento) {
        log.info("El árbitro {} respondió la designación del torneo {}: {}", evento.usuarioId(), evento.torneoId(),
                evento.estado());

        EventoTorneoMessage mensaje = new EventoTorneoMessage(
                "DESIGNACION_RESPONDIDA",
                evento.torneoId(),
                obtenerEstadoTorneo(evento.torneoId()),
                null,
                null,
                false,
                null,
                null
        );

        realtimeNotifier.publicarTorneo(evento.torneoId(), mensaje);
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onTorneoEstadoCambiado(TorneoEstadoCambiado evento) {
        log.info("Estado del torneo {} cambió a {}", evento.torneoId(), evento.estadoNuevo());

        BracketTorneo bracket = obtenerBracket(evento.torneoId());
        BigDecimal pozo = pozoTorneoService.calcularPozo(evento.torneoId());

        EventoTorneoMessage mensaje = new EventoTorneoMessage(
                "ESTADO_CAMBIADO",
                evento.torneoId(),
                evento.estadoNuevo(),
                null,
                null,
                evento.estadoNuevo() == EstadoTorneo.FINALIZADO,
                bracket,
                pozo
        );

        realtimeNotifier.publicarTorneo(evento.torneoId(), mensaje);
    }

    /** El pozo del torneo se calcula con lo cobrado (PICA-543): cada inscripción pagada lo hace crecer. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onInscripcionPagada(InscripcionPagada evento) {
        EstadoTorneo estado = obtenerEstadoTorneo(evento.torneoId());
        realtimeNotifier.publicarTorneo(evento.torneoId(), new EventoTorneoMessage(
                "POZO_ACTUALIZADO",
                evento.torneoId(),
                estado,
                null,
                null,
                estado == EstadoTorneo.FINALIZADO,
                obtenerBracket(evento.torneoId()),
                pozoTorneoService.calcularPozo(evento.torneoId())));
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onNumerosVendidos(NumerosVendidos evento) {
        log.info("Números vendidos para rifa {}: {}. Nuevo pozo rifa: {}",
                evento.rifaId(), evento.numeros(), evento.pozoRifa());

        Rifa rifa = rifaRepository.findById(evento.rifaId()).orElse(null);
        EstadoRifa estadoRifa = rifa != null ? rifa.getEstado() : EstadoRifa.EN_VENTA;

        int totalVendidos = (int) numeroRepository.countByIdRifaIdAndEstado(evento.rifaId(), EstadoNumero.VENDIDO);

        BigDecimal aporteTorneo = evento.torneoId() != null && rifa != null
                ? RepartoRifa.de(rifa, totalVendidos).alPozoTorneo()
                : BigDecimal.ZERO;

        EventoRifaMessage mensajeRifa = new EventoRifaMessage(
                "NUMEROS_VENDIDOS",
                evento.rifaId(),
                evento.torneoId(),
                estadoRifa,
                evento.numeros(),
                totalVendidos,
                evento.pozoRifa(),
                aporteTorneo
        );
        realtimeNotifier.publicarRifa(evento.rifaId(), mensajeRifa);

        if (evento.torneoId() != null) {
            log.info("Actualizando pozo del torneo {} en tiempo real a {}",
                    evento.torneoId(), evento.pozoTorneo());

            BracketTorneo bracket = obtenerBracket(evento.torneoId());
            EstadoTorneo estadoTorneo = obtenerEstadoTorneo(evento.torneoId());

            EventoTorneoMessage mensajeTorneo = new EventoTorneoMessage(
                    "POZO_ACTUALIZADO",
                    evento.torneoId(),
                    estadoTorneo,
                    null,
                    null,
                    estadoTorneo == EstadoTorneo.FINALIZADO,
                    bracket,
                    evento.pozoTorneo()
            );
            realtimeNotifier.publicarTorneo(evento.torneoId(), mensajeTorneo);
        }
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onReclamoRifaRegistrado(ReclamoRifaRegistrado evento) {
        log.info("Reclamo registrado en rifa {}. Estado pasa a EN_REVISION", evento.rifaId());
        Rifa rifa = rifaRepository.findById(evento.rifaId()).orElse(null);
        if (rifa == null) {
            return;
        }
        int totalVendidos = (int) numeroRepository.countByIdRifaIdAndEstado(evento.rifaId(), EstadoNumero.VENDIDO);
        // lo vendido se reparte entre el pozo del torneo y los premios (HU-405)
        RepartoRifa reparto = RepartoRifa.de(rifa, totalVendidos);
        BigDecimal pozoRifa = reparto.aPremios();
        Long torneoId = rifa.getTorneo() != null ? rifa.getTorneo().getId() : null;
        BigDecimal aporteTorneo = torneoId != null ? reparto.alPozoTorneo() : BigDecimal.ZERO;
        EventoRifaMessage mensajeRifa = new EventoRifaMessage(
                "RECLAMO_REGISTRADO",
                evento.rifaId(),
                torneoId,
                EstadoRifa.EN_REVISION,
                java.util.List.of(),
                totalVendidos,
                pozoRifa,
                aporteTorneo
        );
        realtimeNotifier.publicarRifa(evento.rifaId(), mensajeRifa);
    }

    /** HU-706: si con esta resolución no quedan reclamos pendientes, la rifa vuelve a SORTEADA. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onReclamoRifaResuelto(ReclamoRifaResuelto evento) {
        if (!evento.rifaSalioDeRevision()) {
            return;
        }
        log.info("Todos los reclamos de la rifa {} fueron resueltos. Estado vuelve a SORTEADA", evento.rifaId());
        avisarEstado(evento.rifaId(), evento.torneoId(), EstadoRifa.SORTEADA);
    }

    /** HU-707: tras liberar los fondos del reclamo, la rifa pasa a su estado definitivo (LIQUIDADA o CANCELADA). */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onFondosReclamoLiberados(FondosReclamoLiberados evento) {
        log.info("Fondos liberados para el reclamo {} de la rifa {}. Estado final: {}",
                evento.reclamoId(), evento.rifaId(), evento.rifaEstadoFinal());
        avisarEstado(evento.rifaId(), evento.torneoId(), evento.rifaEstadoFinal());
    }

    /** HU-407: la venta se cerró y la lista quedó sellada; quien mira la rifa la ve pasar a CERRADA. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onVentaRifaCerrada(VentaRifaCerrada evento) {
        log.info("Venta de la rifa {} cerrada y lista sellada", evento.rifaId());
        avisarEstado(evento.rifaId(), evento.torneoId(), EstadoRifa.CERRADA);
    }

    /** HU-504: la rifa se sorteó; quien la mira la ve pasar a SORTEADA y recarga los ganadores. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onRifaSorteada(RifaSorteada evento) {
        log.info("Rifa {} sorteada", evento.rifaId());
        avisarEstado(evento.rifaId(), evento.torneoId(), EstadoRifa.SORTEADA);
    }

    /** PICA-445: la venta terminó sin vendidos y la rifa se canceló sola; quien la mira la ve pasar a CANCELADA. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onRifaCancelada(RifaCancelada evento) {
        log.info("Rifa {} cancelada: terminó la venta sin números vendidos", evento.rifaId());
        avisarEstado(evento.rifaId(), evento.torneoId(), EstadoRifa.CANCELADA);
    }

    /**
     * Alguien reservó o liberó números (PICA-553): la grilla de los demás se vuelve a pedir. Sin quién fue, ni conteo ni
     * pozo, que una reserva no cambia: no consulta la base.
     */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onReservaRifaCambiada(ReservaRifaCambiada evento) {
        realtimeNotifier.publicarRifa(evento.rifaId(), new EventoRifaMessage(
                evento.cancelada() ? "RESERVA_CANCELADA" : "NUMEROS_RESERVADOS", evento.rifaId(), evento.torneoId(),
                evento.estado(), evento.numeros(), null, null, null));
    }

    private void avisarEstado(Long rifaId, Long torneoId, EstadoRifa estado) {
        Rifa rifa = rifaRepository.findById(rifaId).orElse(null);
        if (rifa == null) {
            return;
        }
        int totalVendidos = (int) numeroRepository.countByIdRifaIdAndEstado(rifaId, EstadoNumero.VENDIDO);
        RepartoRifa reparto = RepartoRifa.de(rifa, totalVendidos);
        EventoRifaMessage mensajeRifa = new EventoRifaMessage(
                "ESTADO_CAMBIADO",
                rifaId,
                torneoId,
                estado,
                java.util.List.of(),
                totalVendidos,
                reparto.aPremios(),
                torneoId != null ? reparto.alPozoTorneo() : BigDecimal.ZERO
        );
        realtimeNotifier.publicarRifa(rifaId, mensajeRifa);
    }

    private BracketTorneo obtenerBracket(Long torneoId) {
        try {
            return bracketService.ver(torneoId);
        } catch (Exception e) {
            log.debug("No se pudo obtener el bracket para el torneo {}: {}", torneoId, e.getMessage());
            return null;
        }
    }

    private EstadoTorneo obtenerEstadoTorneo(Long torneoId) {
        return torneoRepository.findById(torneoId)
                .map(Torneo::getEstado)
                .orElse(null);
    }
}
