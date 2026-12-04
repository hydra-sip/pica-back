package com.hydra.pica.plataforma_pica.rifa.service;

import java.time.Clock;
import java.time.Instant;

import com.hydra.pica.plataforma_pica.rifa.repository.RifaRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Cierra la venta de las rifas cuyo {@code ventaHasta} ya pasó y sella su lista (HU-407, PICA-261). Corre cada
 * {@code app.rifas.revision-cierres}; se apaga con {@code app.rifas.cierre-automatico=false} (los tests la llaman a
 * mano). Cada rifa va en su propia transacción, con la fila bloqueada: si una falla, las demás se cierran igual, y si
 * corre en varias réplicas a la vez, cada rifa se cierra una sola vez. Mientras no pasa, reservar y comprar ya
 * rechazan por la fecha (409 VENTA_CERRADA). Las que vencen sin ningún número vendido se cancelan en vez de cerrarse
 * (PICA-445) y no cuentan como cerradas.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class CierreAutomaticoRifa {

    private final CierreVentaService cierreVentaService;
    private final RifaRepository rifaRepository;
    private final Clock clock;

    @Value("${app.rifas.cierre-automatico:true}")
    private boolean activo = true;

    @Scheduled(fixedDelayString = "${app.rifas.revision-cierres:60s}")

    @SchedulerLock(name = "cierre-automatico-rifa", lockAtLeastFor = "PT5S")
    void programado() {
        if (activo) {
            cerrarVencidas();
        }
    }

    /** @return cuántas cerró */
    public int cerrarVencidas() {
        Instant ahora = Instant.now(clock);
        int cerradas = 0;
        for (Long id : rifaRepository.conVentaVencida(ahora)) {
            try {
                if (cierreVentaService.cerrarSiVencio(id, ahora)) {
                    cerradas++;
                }
            } catch (RuntimeException e) {
                log.error("No se pudo cerrar la venta de la rifa {}", id, e);
            }
        }
        return cerradas;
    }
}
