package com.hydra.pica.plataforma_pica.partido.service;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.hydra.pica.plataforma_pica.common.config.TorneoConfig.TorneoProperties;
import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import com.hydra.pica.plataforma_pica.common.error.ConflictoException;
import com.hydra.pica.plataforma_pica.common.error.ErrorCampo;
import com.hydra.pica.plataforma_pica.common.error.NoEncontradoException;
import com.hydra.pica.plataforma_pica.partido.domain.EstadoPartido;
import com.hydra.pica.plataforma_pica.partido.domain.Partido;
import com.hydra.pica.plataforma_pica.partido.dto.CheckinPartido.EstadoVentana;
import com.hydra.pica.plataforma_pica.partido.dto.PartidoDetalle;
import com.hydra.pica.plataforma_pica.torneo.domain.EstadoTorneo;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;
import com.hydra.pica.plataforma_pica.torneo.repository.TorneoRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Programar un partido (HU-308, PICA-250): su organizador le pone fecha y hora, de la que sale la ventana de check-in.
 * Solo PROGRAMADO: con un check-in hecho el partido pasa a CHECK_IN y la fecha queda fija.
 */
@Service
@RequiredArgsConstructor
public class ProgramacionService {

    private static final String CAMPO = "fechaProgramada";

    private final Partidos partidos;
    private final PartidoService partidoService;
    private final ResultadoService resultadoService;
    private final TorneoProperties torneoProperties;
    private final TorneoRepository torneoRepository;
    private final VentanasCheckin ventanas;
    private final Clock clock;

    @Transactional
    public PartidoDetalle programar(Long usuarioId, Long partidoId, Instant fechaProgramada) {
        Partido partido = partidos.buscarBloqueado(partidoId);
        if (!partido.getTorneo().getOrganizador().getId().equals(usuarioId)) {
            // como el resto de la consola: un torneo ajeno no existe
            throw new NoEncontradoException(CodigoError.PARTIDO_NO_ENCONTRADO, "No existe el partido " + partidoId);
        }
        EstadoTorneo torneo = partido.getTorneo().getEstado();
        if (partido.getEstado() != EstadoPartido.PROGRAMADO
                || (torneo != EstadoTorneo.INSCRIPCION_CERRADA && torneo != EstadoTorneo.EN_CURSO)) {
            throw new ConflictoException(CodigoError.PARTIDO_NO_PROGRAMABLE, "El partido " + partidoId + " está "
                    + partido.getEstado() + " en un torneo " + torneo + ": solo se programa uno PROGRAMADO");
        }
        validar(fechaProgramada, partido.getTorneo(), torneoProperties.sinValidarFechas());
        partido.setFechaProgramada(fechaProgramada);
        torneoRepository.subirVersionBracket(partido.getTorneo().getId());

        Map<String, Object> detalle = new LinkedHashMap<>();
        detalle.put("resultado", "PROGRAMADO");
        detalle.put("fechaProgramada", fechaProgramada.toString());
        resultadoService.auditar(partido, usuarioId, detalle);
        return partidoService.detalle(partido, usuarioId);
    }

    /**
     * Futura, dentro de las fechas del torneo y con tiempo para hacer el check-in: si con esa fecha la ventana ya
     * cerró, nadie podría hacerlo y en menos de un minuto el partido se resolvería por ausencia (PICA-537). Sin fecha
     * no se programa (no se desprograma). Con {@code app.torneos.sin-validar-fechas} (PICA-448), cualquier fecha.
     */
    private void validar(Instant fecha, Torneo torneo, boolean sinValidarFechas) {
        List<ErrorCampo> errores = new ArrayList<>();
        if (fecha == null) {
            errores.add(new ErrorCampo(CAMPO, ErrorCampo.Codigo.REQUERIDO, "Falta la fecha del partido"));
        } else if (sinValidarFechas) {
            return;
        } else if (fecha.isBefore(Instant.now(clock))) {
            errores.add(new ErrorCampo(CAMPO, ErrorCampo.Codigo.RANGO_INVALIDO, "No puede ser pasada"));
        } else if (torneo.getFechaInicio() != null && fecha.isBefore(torneo.getFechaInicio())) {
            errores.add(new ErrorCampo(CAMPO, ErrorCampo.Codigo.RANGO_INVALIDO,
                    "No puede ser anterior al inicio del torneo"));
        } else if (torneo.getFechaFin() != null && fecha.isAfter(torneo.getFechaFin())) {
            errores.add(new ErrorCampo(CAMPO, ErrorCampo.Codigo.RANGO_INVALIDO,
                    "No puede ser posterior al fin del torneo"));
        } else if (ventanas.estado(VentanasCheckin.para(torneo, fecha), Instant.now(clock)) == EstadoVentana.CERRADA) {
            errores.add(new ErrorCampo(CAMPO, ErrorCampo.Codigo.RANGO_INVALIDO, "Con el check-in "
                    + torneo.getCheckinMinAntes() + " minutos antes, la ventana ya habría cerrado: no daría tiempo a"
                    + " presentarse"));
        }
        ResultadoService.lanzarSiHay(errores);
    }
}
