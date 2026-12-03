package com.hydra.pica.plataforma_pica.rifa.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;

import com.hydra.pica.plataforma_pica.user.domain.Usuario;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.test.util.ReflectionTestUtils;

/** Un número de la rifa: la reserva dura 10 minutos desde que se eligió y, vendido, queda con su ticket. */
class NumeroTest {

    private static final Instant RESERVADO_EN = Instant.parse("2026-12-01T12:00:00Z");
    private static final Duration RESERVA = Duration.ofMinutes(10);

    private final Rifa rifa = rifa();
    private final Usuario comprador = new Usuario();

    @ParameterizedTest
    @CsvSource({"9, false", "10, true", "11, true"})
    void unaReservaVencidaCuentaComoLibre(int minutosDespues, boolean vencida) {
        Numero reservado = Numero.reservado(rifa, 42, comprador);
        ReflectionTestUtils.setField(reservado, "creadoEn", RESERVADO_EN);

        assertThat(reservado.reservaVencida(RESERVADO_EN.plus(Duration.ofMinutes(minutosDespues)), RESERVA))
                .isEqualTo(vencida);
    }

    @Test
    void unNumeroVendidoNuncaVence() {
        Numero vendido = Numero.vendido(rifa, 42, new Ticket());
        ReflectionTestUtils.setField(vendido, "creadoEn", RESERVADO_EN);

        assertThat(vendido.reservaVencida(RESERVADO_EN.plus(Duration.ofDays(1)), RESERVA)).isFalse();
    }

    @Test
    void alVenderseQuedaConSuTicketYSinReserva() {
        Numero numero = Numero.reservado(rifa, 42, comprador);
        Ticket ticket = new Ticket();

        numero.vender(ticket);

        assertThat(numero.getEstado()).isEqualTo(EstadoNumero.VENDIDO);
        assertThat(numero.getTicket()).isSameAs(ticket);
        assertThat(numero.getReservadoPor()).isNull();
        assertThat(numero.getId().getNumero()).isEqualTo(42);
    }

    @Test
    void esNuevoHastaQueSeGuarda() {
        Numero numero = Numero.reservado(rifa, 42, comprador);
        assertThat(numero.isNew()).isTrue();

        numero.marcarGuardado();

        assertThat(numero.isNew()).isFalse();
    }

    private static Rifa rifa() {
        Rifa rifa = new Rifa();
        ReflectionTestUtils.setField(rifa, "id", 7L);
        return rifa;
    }
}
