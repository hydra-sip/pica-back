package com.hydra.pica.plataforma_pica.billetera.dto;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Instant;

import com.hydra.pica.plataforma_pica.billetera.domain.Billetera;
import com.hydra.pica.plataforma_pica.billetera.domain.CargaCripto;
import com.hydra.pica.plataforma_pica.billetera.domain.EstadoBilletera;
import com.hydra.pica.plataforma_pica.billetera.domain.EstadoRetiroCripto;
import com.hydra.pica.plataforma_pica.billetera.domain.Movimiento;
import com.hydra.pica.plataforma_pica.billetera.domain.RetiroCripto;
import com.hydra.pica.plataforma_pica.billetera.domain.TipoMovimiento;
import com.hydra.pica.plataforma_pica.inscripcion.domain.Inscripcion;
import com.hydra.pica.plataforma_pica.rifa.domain.Rifa;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;

/** Cómo se arman las respuestas de la billetera (HU-602, HU-609, HU-610) a partir de lo guardado. */
class RespuestasBilleteraTest {

    private static final String EXPLORADOR = "https://sepolia.basescan.org";
    private static final String HASH = "0x" + "1f".repeat(32);

    @Test
    void laBilleteraMuestraSusSaldosMonedaYEstado() {
        Billetera billetera = new Billetera();
        billetera.setSaldoDisponible(new BigDecimal("18500.00"));
        billetera.setSaldoRetenido(new BigDecimal("2500.00"));
        billetera.setGananciaAcumulada(new BigDecimal("5000.00"));
        billetera.setEstado(EstadoBilletera.BLOQUEADA);

        BilleteraResponse respuesta = BilleteraResponse.de(billetera);

        assertThat(respuesta).isEqualTo(new BilleteraResponse(new BigDecimal("18500.00"), new BigDecimal("2500.00"),
                new BigDecimal("5000.00"), "ARS", EstadoBilletera.BLOQUEADA));
    }

    @Test
    void unMovimientoDelTorneoLoMuestraConSuNombreYSuSlug() {
        Movimiento premio = movimiento(TipoMovimiento.PREMIO, "liq-t5-premio-9");
        premio.setTorneo(torneo(5L, "Copa PICA", "copa-pica"));

        MovimientoBilleteraResponse respuesta = MovimientoBilleteraResponse.de(premio, null, EXPLORADOR);

        assertThat(respuesta.torneo()).isEqualTo(new TorneoMovimiento(5L, "Copa PICA", "Copa PICA", "copa-pica"));
        assertThat(respuesta.rifa()).isNull();
        assertThat(respuesta.enlaceExplorador()).isNull();
    }

    @Test
    void unPagoDeInscripcionTomaElTorneoDeSuInscripcion() {
        Inscripcion inscripcion = new Inscripcion();
        inscripcion.setTorneo(torneo(8L, "Liga", "liga"));
        Movimiento pago = movimiento(TipoMovimiento.INSCRIPCION, "pago-inscripcion-3");
        pago.setInscripcion(inscripcion);

        assertThat(MovimientoBilleteraResponse.de(pago, null, EXPLORADOR).torneo().slug()).isEqualTo("liga");
    }

    @Test
    void unaCompraDeNumerosMuestraLaRifaYElTorneoDeLaRifa() {
        Rifa rifa = new Rifa();
        ReflectionTestUtils.setField(rifa, "id", 3L);
        rifa.setTitulo("Gran Rifa Anual");
        rifa.setTorneo(torneo(4L, "Torneo con rifa", "con-rifa"));

        MovimientoBilleteraResponse respuesta =
                MovimientoBilleteraResponse.de(movimiento(TipoMovimiento.COMPRA_NUMERO, "pago-ticket-1"), rifa, EXPLORADOR);

        assertThat(respuesta.rifa()).isEqualTo(new RifaMovimiento(3L, "Gran Rifa Anual"));
        assertThat(respuesta.torneo().id()).isEqualTo(4L);
    }

    @Test
    void elEnlaceAlExploradorApareceSoloEnLasCargasConCripto() {
        Movimiento conCripto = movimiento(TipoMovimiento.CARGA, HASH);

        assertThat(MovimientoBilleteraResponse.de(conCripto, null, EXPLORADOR + "/").enlaceExplorador())
                .isEqualTo("https://sepolia.basescan.org/tx/" + HASH);
    }

    @ParameterizedTest
    @ValueSource(strings = {"sim-carga-123", "0x1234", "0X1F1F1F1F1F1F1F1F1F1F1F1F1F1F1F1F1F1F1F1F1F1F1F1F1F1F1F1F1F1F1F1F"})
    void unaReferenciaQueNoEsUnHashNoTieneEnlace(String referencia) {
        Movimiento carga = movimiento(TipoMovimiento.CARGA, referencia);

        assertThat(MovimientoBilleteraResponse.de(carga, null, EXPLORADOR).enlaceExplorador()).isNull();
    }

    @Test
    void elRetiroAUnaWalletTieneEnlaceRecienCuandoSeCobra() {
        RetiroCripto retiro = new RetiroCripto();
        retiro.setReferencia("0x" + "ab".repeat(32));
        retiro.setDestino("0x262dfbfa37436e5b99a53377e633509d1a9b301a");
        retiro.setMontoPesos(new BigDecimal("1000.00"));
        retiro.setMontoWei(new BigInteger("10000000000000"));
        retiro.setVenceEn(Instant.ofEpochSecond(1_800_000_000L));

        RetiroCriptoResponse pendiente = RetiroCriptoResponse.de(retiro, "0xca5a5", 84532, EXPLORADOR + "//");
        retiro.setEstado(EstadoRetiroCripto.COBRADO);
        retiro.setHash(HASH);
        RetiroCriptoResponse cobrado = RetiroCriptoResponse.de(retiro, "0xca5a5", 84532, EXPLORADOR + "//");

        assertThat(pendiente.enlaceExplorador()).isNull();
        assertThat(pendiente.montoWei()).isEqualTo("10000000000000");
        assertThat(pendiente.vence()).isEqualTo(1_800_000_000L);
        assertThat(cobrado.enlaceExplorador()).isEqualTo("https://sepolia.basescan.org/tx/" + HASH);
    }

    @Test
    void laCargaConCriptoDaLosWeiComoTexto() {
        CargaCripto carga = new CargaCripto();
        carga.setReferencia("0x" + "cd".repeat(32));
        carga.setMontoPesos(new BigDecimal("10000.00"));
        carga.setMontoWei(new BigInteger("100000000000000"));

        CargaCriptoResponse respuesta = CargaCriptoResponse.de(carga, "0xcontrato", 84532);

        assertThat(respuesta).isEqualTo(new CargaCriptoResponse("0x" + "cd".repeat(32), "0xcontrato", 84532,
                "100000000000000", new BigDecimal("10000.00")));
    }

    private static Movimiento movimiento(TipoMovimiento tipo, String referencia) {
        Movimiento movimiento = new Movimiento();
        movimiento.setTipo(tipo);
        movimiento.setMonto(new BigDecimal("100.00"));
        movimiento.setReferenciaExterna(referencia);
        return movimiento;
    }

    private static Torneo torneo(Long id, String nombre, String slug) {
        Torneo torneo = new Torneo();
        ReflectionTestUtils.setField(torneo, "id", id);
        torneo.setNombre(nombre);
        torneo.setSlug(slug);
        return torneo;
    }
}
