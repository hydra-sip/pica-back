package com.hydra.pica.plataforma_pica.billetera.dto;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.Set;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Lo que la billetera rechaza antes de llegar al servicio (Bean Validation): el monto de una carga, también con cripto
 * (HU-602, HU-609), el hash de una transacción y la wallet de un retiro (HU-610).
 */
class PedidosBilleteraValidacionTest {

    private static final String WALLET = "0x262dfbfa37436e5b99a53377e633509d1a9b301a";
    private static final String HASH = "0x" + "1f".repeat(32);

    private static ValidatorFactory fabrica;
    private static Validator validador;

    @BeforeAll
    static void crearValidador() {
        fabrica = Validation.buildDefaultValidatorFactory();
        validador = fabrica.getValidator();
    }

    @AfterAll
    static void cerrarValidador() {
        fabrica.close();
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-500", "1000000.01", "10.001"})
    void elMontoDeUnaCargaVaDeUnCentavoAUnMillonConDosDecimales(String monto) {
        assertThat(errores(new CargaRequest(new BigDecimal(monto)))).hasSize(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0.01", "1000000", "1234.56"})
    void unaCargaDentroDeLosLimitesEsValida(String monto) {
        assertThat(errores(new CargaRequest(new BigDecimal(monto)))).isEmpty();
    }

    @Test
    void unaCargaSinMontoEsInvalida() {
        assertThat(errores(new CargaRequest(null))).hasSize(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "0x123", "2f27d3c26ea9b5b2dd0a441a17a70ea3dc2830757e2f2cf564f0cf6d9479e9eb0x",
            "0xgggggggggggggggggggggggggggggggggggggggggggggggggggggggggggggggg"})
    void unHashQueNoTieneElFormatoDeUnaTransaccionEsInvalido(String hash) {
        assertThat(errores(new ConfirmarCargaCriptoRequest(hash))).hasSize(1);
        assertThat(errores(new ConfirmarRetiroCriptoRequest(hash))).hasSize(1);
    }

    @Test
    void unHashDeTransaccionEnMayusculasOMinusculasEsValido() {
        assertThat(errores(new ConfirmarCargaCriptoRequest(HASH))).isEmpty();
        assertThat(errores(new ConfirmarRetiroCriptoRequest("0x" + "1F".repeat(32)))).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"0x123", "262dfbfa37436e5b99a53377e633509d1a9b301a",
            "0x262dfbfa37436e5b99a53377e633509d1a9b301g", "0x0000000000000000000000000000000000000000"})
    void unaWalletQueNoEsUnaDireccionSeRechaza(String wallet) {
        assertThat(errores(new SolicitarRetiroCriptoRequest(new BigDecimal("1000"), wallet))).hasSize(1);
    }

    @Test
    void unaWalletConMayusculasDeChecksumEsValida() {
        assertThat(errores(new SolicitarRetiroCriptoRequest(new BigDecimal("1000"),
                "0x262DFbfA37436e5B99A53377e633509D1a9B301A"))).isEmpty();
    }

    @Test
    void unRetiroAWalletSinMontoPositivoSeRechaza() {
        assertThat(errores(new SolicitarRetiroCriptoRequest(BigDecimal.ZERO, WALLET))).hasSize(1);
        assertThat(errores(new SolicitarRetiroCriptoRequest(null, null))).hasSize(2);
    }

    private static Set<ConstraintViolation<Object>> errores(Object pedido) {
        return validador.validate(pedido);
    }
}
