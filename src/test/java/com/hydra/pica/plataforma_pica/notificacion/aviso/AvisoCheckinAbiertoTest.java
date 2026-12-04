package com.hydra.pica.plataforma_pica.notificacion.aviso;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import com.hydra.pica.plataforma_pica.partido.repository.JuegaRepository;
import com.hydra.pica.plataforma_pica.partido.repository.PartidoRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.support.TransactionTemplate;

/** La revisión programada de la notificación de check-in a los dos lados (HU-808): qué busca y cuándo no corre. */
@ExtendWith(MockitoExtension.class)
class AvisoCheckinAbiertoTest {

    private static final Instant AHORA = Instant.parse("2031-03-10T18:00:00Z");
    private static final Clock RELOJ = Clock.fixed(AHORA, ZoneOffset.UTC);

    @Mock private PartidoRepository partidoRepository;
    @Mock private JuegaRepository juegaRepository;
    @Mock private AvisosDePartido avisos;
    @Mock private TransactionTemplate transaccion;

    /** Las abiertas a la hora del reloj, sin importar cuándo abrieron (PICA-501). */
    @Test
    void buscaLasVentanasAbiertasALaHoraDelReloj() {
        aviso(true).programada();

        verify(partidoRepository).conCheckinPorNotificar(AHORA);
    }

    @Test
    void desactivadoNoBuscaNada() {
        aviso(false).programada();

        verifyNoInteractions(partidoRepository, avisos);
    }

    private AvisoCheckinAbierto aviso(boolean activo) {
        return new AvisoCheckinAbierto(partidoRepository, juegaRepository, avisos, transaccion, activo, RELOJ);
    }
}
