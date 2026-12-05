package com.hydra.pica.plataforma_pica.torneo.service;

import java.math.BigDecimal;

import com.hydra.pica.plataforma_pica.inscripcion.domain.EstadoInscripcion;
import com.hydra.pica.plataforma_pica.inscripcion.repository.InscripcionRepository;
import com.hydra.pica.plataforma_pica.rifa.domain.EstadoNumero;
import com.hydra.pica.plataforma_pica.rifa.domain.RepartoRifa;
import com.hydra.pica.plataforma_pica.rifa.repository.NumeroRepository;
import com.hydra.pica.plataforma_pica.rifa.repository.RifaRepository;
import com.hydra.pica.plataforma_pica.torneo.domain.EstadoTorneo;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;
import com.hydra.pica.plataforma_pica.torneo.repository.GastoRepository;
import com.hydra.pica.plataforma_pica.torneo.repository.TorneoRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Calcula el pozo acumulado/vigente de un torneo (HU-305, HU-601).
 * Suma el pozo neto de las inscripciones más lo que aporta la rifa asociada: el % de lo vendido que la rifa destina al
 * torneo ({@code pctDestinadoTorneo}, HU-401).
 */
@Service
@RequiredArgsConstructor
public class PozoTorneoService {

    private final TorneoRepository torneoRepository;
    private final GastoRepository gastoRepository;
    private final RifaRepository rifaRepository;
    private final NumeroRepository numeroRepository;
    private final InscripcionRepository inscripcionRepository;

    @Transactional(readOnly = true)
    public BigDecimal calcularPozo(Long torneoId) {
        return torneoRepository.findById(torneoId)
                .map(this::calcularPozo)
                .orElse(BigDecimal.ZERO);
    }

    /**
     * Con las inscripciones confirmadas, así se mueve con cada pago, igual que la parte de la rifa con cada número
     * vendido; en BORRADOR, con el cupo completo, como "Mis torneos" (PICA-543). Antes usaba siempre el cupo y
     * mezclaba un pozo proyectado con lo vendido de la rifa. No baja de 0: si los gastos superan lo cobrado, la
     * liquidación le paga al organizador hasta lo recaudado y no queda pozo.
     */
    @Transactional(readOnly = true)
    public BigDecimal calcularPozo(Torneo torneo) {
        BigDecimal gastos = gastoRepository.totalDelTorneo(torneo.getId());
        long participantes = torneo.getEstado() == EstadoTorneo.BORRADOR
                ? (torneo.getCupoMaximo() != null ? torneo.getCupoMaximo() : 0)
                : inscripcionRepository.countByTorneoIdAndEstado(torneo.getId(), EstadoInscripcion.CONFIRMADA);
        CuentasTorneo cuentas = CuentasTorneo.de(torneo, Math.toIntExact(participantes), gastos);
        BigDecimal pozoBase = cuentas.pozoNeto() != null ? cuentas.pozoNeto().max(BigDecimal.ZERO) : BigDecimal.ZERO;

        // la misma cuenta que el desglose de la rifa (HU-405)
        BigDecimal aporteRifas = rifaRepository.findByTorneoIdAndEliminadoEnIsNull(torneo.getId()).stream()
                .map(rifa -> RepartoRifa.de(rifa,
                        numeroRepository.countByIdRifaIdAndEstado(rifa.getId(), EstadoNumero.VENDIDO)).alPozoTorneo())
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        return pozoBase.add(aporteRifas);
    }
}
