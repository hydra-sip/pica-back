package com.hydra.pica.plataforma_pica.notificacion.aviso;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

import com.hydra.pica.plataforma_pica.partido.repository.JuegaRepository;
import com.hydra.pica.plataforma_pica.partido.repository.PartidoRepository;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.support.TransactionTemplate;

/** Qué ventanas de check-in busca la revisión para notificar a los dos lados (HU-808). */
@ExtendWith(MockitoExtension.class)
class AvisoCheckinAbiertoTest {

    private static final Instant AHORA = Instant.parse("2031-03-10T18:00:00Z");

    @Mock private PartidoRepository partidoRepository;
    @Mock private JuegaRepository juegaRepository;
    @Mock private AvisosDePartido avisos;
    @Mock private TransactionTemplate transaccion;

    /** Las que abrieron en los últimos 10 minutos, o en el intervalo de revisión si es más largo. */
    @ParameterizedTest(name = "revisando cada {0}, desde las {1}")
    @CsvSource({"PT30S, 2031-03-10T17:50:00Z", "PT15M, 2031-03-10T17:45:00Z"})
    void conUnaRevisionLargaNoSePierdeUnaVentana(Duration revision, Instant desde) {
        AvisoCheckinAbierto aviso = new AvisoCheckinAbierto(partidoRepository, juegaRepository, avisos, transaccion,
                revision, true, Clock.systemUTC());

        int notificados = aviso.notificarAbiertas(AHORA);

        assertThat(notificados).isZero();
        verify(partidoRepository).conCheckinPorNotificar(AHORA, desde);
    }
}
