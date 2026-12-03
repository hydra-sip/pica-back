package com.hydra.pica.plataforma_pica.rifa.dto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import com.hydra.pica.plataforma_pica.rifa.domain.EstadoRifa;
import com.hydra.pica.plataforma_pica.rifa.domain.PremioRifa;
import com.hydra.pica.plataforma_pica.rifa.domain.Rifa;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/** La rifa como la ve quien compra (HU-403): los premios, la fecha del sorteo, el torneo y el reparto de lo vendido. */
class RifaPublicaDetalleTest {

    private static final Instant SORTEO = Instant.parse("2026-12-10T21:00:00Z");

    @Test
    void elDetalleTraeLosPremiosYLaFechaDelSorteo() {
        Rifa rifa = rifa();

        RifaPublicaDetalle detalle = RifaPublicaDetalle.de(rifa, List.of(premio(rifa, 1, 60), premio(rifa, 2, 40)), 0,
                false);

        assertThat(detalle.titulo()).isEqualTo("Rifa del club");
        assertThat(detalle.torneo()).isNull();
        assertThat(detalle.pctDestinadoTorneo()).isZero();
        assertThat(detalle.fechaSorteo()).isEqualTo(SORTEO);
        assertThat(detalle.premios()).extracting(PremioRifaDetalle::puesto, PremioRifaDetalle::pct)
                .containsExactly(tuple(1, 60), tuple(2, 40));
    }

    @Test
    void conTorneoMuestraSuNombreYSlugYLoQueLeAportaLoVendido() {
        Rifa rifa = rifa();
        Torneo torneo = new Torneo();
        ReflectionTestUtils.setField(torneo, "id", 20L);
        torneo.setNombre("Copa PICA");
        torneo.setSlug("copa-pica");
        rifa.setTorneo(torneo);
        rifa.setPctDestinadoTorneo(30);

        RifaPublicaDetalle detalle = RifaPublicaDetalle.de(rifa, List.of(), 4, true);

        assertThat(detalle.torneo()).isEqualTo(new RifaPublicaDetalle.TorneoDeRifa(20L, "Copa PICA", "copa-pica"));
        assertThat(detalle.reparto().alPozoTorneo()).isEqualByComparingTo("600.00");
        assertThat(detalle.ventaSuspendida()).isTrue();
    }

    private static Rifa rifa() {
        Rifa rifa = new Rifa();
        ReflectionTestUtils.setField(rifa, "id", 10L);
        rifa.setTitulo("Rifa del club");
        rifa.setEstado(EstadoRifa.EN_VENTA);
        rifa.setNumeroDesde(1);
        rifa.setNumeroHasta(100);
        rifa.setPrecioNumero(new BigDecimal("500"));
        rifa.setSorteadaEn(SORTEO);
        return rifa;
    }

    private static PremioRifa premio(Rifa rifa, int puesto, int pct) {
        PremioRifa premio = new PremioRifa(rifa, puesto);
        premio.setPct(pct);
        return premio;
    }
}
