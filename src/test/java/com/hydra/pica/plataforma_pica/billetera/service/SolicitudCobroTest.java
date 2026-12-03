package com.hydra.pica.plataforma_pica.billetera.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;

import com.hydra.pica.plataforma_pica.billetera.domain.TipoMovimiento;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Lo que necesita un cobro (HU-603): los datos mal armados son un error de quien cobra. */
class SolicitudCobroTest {

    private static final BigDecimal MIL = new BigDecimal("1000.00");

    @ParameterizedTest
    @EnumSource(value = TipoMovimiento.class, names = {"INSCRIPCION", "COMPRA_NUMERO", "COMISION", "PAGO_SERVICIO"},
            mode = EnumSource.Mode.EXCLUDE)
    void soloSeCobranLosTiposDePago(TipoMovimiento tipo) {
        assertThatThrownBy(() -> new SolicitudCobro(1L, tipo, MIL, 3L, null, "c", null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("No es un tipo de pago: " + tipo);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1.00"})
    void elMontoTieneQueSerPositivo(String monto) {
        assertThatThrownBy(() -> new SolicitudCobro(1L, TipoMovimiento.COMPRA_NUMERO, new BigDecimal(monto), null,
                null, "c", null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void unaInscripcionNecesitaSuInscripcion() {
        assertThatThrownBy(() -> new SolicitudCobro(1L, TipoMovimiento.INSCRIPCION, MIL, 3L, null, "c", null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Una INSCRIPCION necesita su inscripción");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " "})
    void laClaveDeIdempotenciaNoPuedeEstarVacia(String clave) {
        assertThatThrownBy(() -> new SolicitudCobro(1L, TipoMovimiento.COMISION, MIL, 3L, null, clave, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("La clave de idempotencia va de 1 a 64 caracteres");
    }

    @Test
    void laClaveDeIdempotenciaTieneHasta64Caracteres() {
        assertThat(new SolicitudCobro(1L, TipoMovimiento.COMISION, MIL, 3L, null, "c".repeat(64), null)
                .claveIdempotencia()).hasSize(64);
        assertThatThrownBy(() -> new SolicitudCobro(1L, TipoMovimiento.COMISION, MIL, 3L, null, "c".repeat(65), null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void sinUsuarioOSinMontoNoHayCobro() {
        assertThatThrownBy(() -> new SolicitudCobro(null, TipoMovimiento.COMISION, MIL, 3L, null, "c", null))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new SolicitudCobro(1L, TipoMovimiento.COMISION, null, 3L, null, "c", null))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void unPagoQueNoEsDeUnaRifaNoTieneRifa() {
        SolicitudCobro pago = new SolicitudCobro(1L, TipoMovimiento.INSCRIPCION, MIL, 3L, 9L, "inscripcion-9", "x");

        assertThat(pago.rifaId()).isNull();
    }
}
