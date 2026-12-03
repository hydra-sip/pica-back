package com.hydra.pica.plataforma_pica.billetera.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

/** El control de balance cero (RNF-CON-02) con una lista vacía no consulta: no hay nada que no cierre. */
class ControlDeBalanceTest {

    private final NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
    private final ControlDeBalance control = new ControlDeBalance(jdbc);

    @Test
    void sinBilleterasNoHayDiferencias() {
        assertThat(control.billeteras(List.of())).isEmpty();

        verifyNoInteractions(jdbc);
    }

    @Test
    void sinCustodiasNoHayDiferencias() {
        assertThat(control.custodias(List.of())).isEmpty();

        verifyNoInteractions(jdbc);
    }
}
