package com.hydra.pica.plataforma_pica.billetera.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.Arrays;

import com.hydra.pica.plataforma_pica.billetera.domain.TipoMovimiento;
import com.hydra.pica.plataforma_pica.billetera.repository.MovimientoRepository;
import com.hydra.pica.plataforma_pica.billetera.service.LiquidacionService.Retenido;
import org.junit.jupiter.api.Test;

/**
 * Lo que entró a una custodia, como lo cuenta la liquidación (HU-606). El reparto se prueba contra Postgres en
 * LiquidacionIntegracionTest: necesita once colaboradores.
 */
class LiquidacionServiceTest {

    private final MovimientoRepository movimientoRepository = mock(MovimientoRepository.class);

    @Test
    void separaLoRecaudadoLoVendidoLosGastosYLosHonorarios() {
        conTotales(fila(TipoMovimiento.INSCRIPCION, "4000.00"), fila(TipoMovimiento.COMPRA_NUMERO, "1500.00"),
                fila(TipoMovimiento.COMISION, "550.00"), fila(TipoMovimiento.PAGO_SERVICIO, "300.00"));

        Retenido retenido = LiquidacionService.retenido(movimientoRepository, 4L);

        assertThat(retenido).isEqualTo(new Retenido(new BigDecimal("6350.00"), new BigDecimal("4000.00"),
                new BigDecimal("1500.00"), new BigDecimal("550.00"), new BigDecimal("300.00")));
    }

    @Test
    void loQueLaLiquidacionNoSabeRepartirQuedaSoloEnElTotal() {
        conTotales(fila(TipoMovimiento.INSCRIPCION, "1000.00"), fila(TipoMovimiento.REINTEGRO, "10.00"));

        Retenido retenido = LiquidacionService.retenido(movimientoRepository, 4L);

        assertThat(retenido.total()).isEqualByComparingTo("1010.00");
        assertThat(retenido.recaudado()).isEqualByComparingTo("1000.00");
    }

    @Test
    void sinMovimientosTodoEsCero() {
        conTotales();

        assertThat(LiquidacionService.retenido(movimientoRepository, 4L)).isEqualTo(new Retenido(BigDecimal.ZERO,
                BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO));
    }

    private void conTotales(Object[]... filas) {
        when(movimientoRepository.totalesDeLaCustodia(4L)).thenReturn(Arrays.asList(filas));
    }

    private static Object[] fila(TipoMovimiento tipo, String suma) {
        return new Object[] {tipo, new BigDecimal(suma), 1L};
    }
}
