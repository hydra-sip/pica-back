package com.hydra.pica.plataforma_pica.control.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.Optional;

import com.hydra.pica.plataforma_pica.control.domain.ClaveParametro;
import com.hydra.pica.plataforma_pica.control.domain.ParametroPlataforma;
import com.hydra.pica.plataforma_pica.control.repository.ParametroPlataformaRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

/** La lectura tipada de los parámetros. Los valores de las migraciones y los CHECK están en la de integración. */
@ExtendWith(MockitoExtension.class)
class ParametrosPlataformaTest {

    @Mock private ParametroPlataformaRepository parametroPlataformaRepository;

    @InjectMocks
    private ParametrosPlataforma parametrosPlataforma;

    @Test
    void losPuntosSoloSeLeenDeUnParametroEnPuntos() {
        assertThatThrownBy(() -> parametrosPlataforma.puntos(ClaveParametro.GASTOS_ADMINISTRATIVOS))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> parametrosPlataforma.cantidad(ClaveParametro.FAIR_PLAY_INICIAL))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> parametrosPlataforma.minutos(ClaveParametro.FRAUDE_RIFA_NUMEROS_MAX))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(parametroPlataformaRepository);
    }

    @Test
    void sinElParametroFallaDiciendoCualFalta() {
        when(parametroPlataformaRepository.findById("GASTOS_ADMINISTRATIVOS")).thenReturn(Optional.empty());

        assertThatThrownBy(parametrosPlataforma::gastosAdministrativos)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("GASTOS_ADMINISTRATIVOS");
    }

    @Test
    void cadaUnidadSeLeeConSuTipo() {
        existe("FAIR_PLAY_SANCION_GRAVE", "30");
        existe("FRAUDE_RIFA_NUMEROS_MAX", "10");
        existe("FRAUDE_RIFA_VENTANA_MIN", "30");
        existe("CHECKIN_DURACION_MAX_MIN", "60");

        int puntos = parametrosPlataforma.puntos(ClaveParametro.FAIR_PLAY_SANCION_GRAVE);
        int cantidad = parametrosPlataforma.cantidad(ClaveParametro.FRAUDE_RIFA_NUMEROS_MAX);
        Duration ventana = parametrosPlataforma.minutos(ClaveParametro.FRAUDE_RIFA_VENTANA_MIN);
        Duration checkin = parametrosPlataforma.checkinDuracionMaxima();

        assertThat(puntos).isEqualTo(30);
        assertThat(cantidad).isEqualTo(10);
        assertThat(ventana).isEqualTo(Duration.ofMinutes(30));
        assertThat(checkin).isEqualTo(Duration.ofHours(1));
    }

    private void existe(String clave, String valor) {
        ParametroPlataforma parametro = new ParametroPlataforma();
        ReflectionTestUtils.setField(parametro, "clave", clave);
        ReflectionTestUtils.setField(parametro, "valor", new BigDecimal(valor));
        when(parametroPlataformaRepository.findById(clave)).thenReturn(Optional.of(parametro));
    }
}
