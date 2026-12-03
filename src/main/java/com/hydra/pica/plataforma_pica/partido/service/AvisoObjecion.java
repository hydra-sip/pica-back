package com.hydra.pica.plataforma_pica.partido.service;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import com.hydra.pica.plataforma_pica.notificacion.domain.TipoNotificacion;
import com.hydra.pica.plataforma_pica.notificacion.service.NotificacionService;
import com.hydra.pica.plataforma_pica.partido.domain.Objecion;
import com.hydra.pica.plataforma_pica.partido.domain.Partido;
import com.hydra.pica.plataforma_pica.partido.dto.LadoBracket;
import com.hydra.pica.plataforma_pica.partido.dto.PartidoDetalle;
import com.hydra.pica.plataforma_pica.partido.event.ResultadoObjetado;
import com.hydra.pica.plataforma_pica.partido.repository.ObjecionRepository;
import com.hydra.pica.plataforma_pica.torneo.domain.ArbitroDesignado;
import com.hydra.pica.plataforma_pica.torneo.domain.EstadoDesignacion;
import com.hydra.pica.plataforma_pica.torneo.repository.ArbitroDesignadoRepository;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Avisa de una objeción (HU-302) al organizador y a los árbitros que aceptaron la designación con permiso para
 * resolver objeciones. Va por el centro de notificaciones (PICA-491): queda en la campana, llega en vivo y por mail,
 * con el enlace a las objeciones del torneo, donde se lauda. Va después del commit: si el aviso falla, la objeción
 * queda igual.
 */
@Component
public class AvisoObjecion {

    private final ObjecionRepository objecionRepository;
    private final ArbitroDesignadoRepository arbitroDesignadoRepository;
    private final PartidoService partidoService;
    private final NotificacionService notificacionService;

    public AvisoObjecion(ObjecionRepository objecionRepository,
                         ArbitroDesignadoRepository arbitroDesignadoRepository,
                         PartidoService partidoService,
                         NotificacionService notificacionService) {
        this.objecionRepository = objecionRepository;
        this.arbitroDesignadoRepository = arbitroDesignadoRepository;
        this.partidoService = partidoService;
        this.notificacionService = notificacionService;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public void alObjetar(ResultadoObjetado evento) {
        avisar(evento);
    }

    /** Sin transacción propia: los tests lo pueden llamar dentro de la suya. */
    void avisar(ResultadoObjetado evento) {
        Objecion objecion = objecionRepository.findById(evento.partidoId()).orElse(null);
        if (objecion == null) {
            return;
        }
        Partido partido = objecion.getPartido();
        Set<Long> destinatarios = new LinkedHashSet<>();
        destinatarios.add(partido.getTorneo().getOrganizador().getId());
        arbitroDesignadoRepository.delTorneo(evento.torneoId()).stream()
                .filter(a -> a.getEstado() == EstadoDesignacion.ACEPTADO && a.isResuelveObjeciones())
                .map(a -> a.getUsuario().getId())
                .forEach(destinatarios::add);

        PartidoDetalle detalle = partidoService.detalle(partido, null);
        String partidoTexto = nombre(detalle.local()) + " vs " + nombre(detalle.visitante());
        String titulo = "Objetaron " + partidoTexto + " en " + detalle.torneo();
        String cuerpo = """
                Objetaron el resultado de %s (%s) en %s.

                Motivo: %s

                Queda en suspenso hasta que lo resuelva un árbitro.""".formatted(detalle.nombreRonda(),
                partidoTexto, detalle.torneo(), objecion.getMotivo());
        Map<String, Object> datos = new LinkedHashMap<>();
        datos.put("torneoId", evento.torneoId());
        datos.put("partidoId", partido.getId());
        String enlace = "/torneos/" + evento.torneoId() + "/objeciones";
        destinatarios.forEach(usuarioId -> notificacionService.notificar(usuarioId,
                TipoNotificacion.RESULTADO_OBJETADO, titulo, cuerpo, enlace, datos));
    }

    private static String nombre(LadoBracket lado) {
        return lado == null ? "a definir" : lado.nombre();
    }
}
