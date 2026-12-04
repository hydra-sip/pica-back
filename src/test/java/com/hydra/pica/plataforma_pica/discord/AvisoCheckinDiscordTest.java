package com.hydra.pica.plataforma_pica.discord;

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

/** La revisión programada del aviso de check-in a Discord (PICA-371): qué busca y cuándo no corre. */
@ExtendWith(MockitoExtension.class)
class AvisoCheckinDiscordTest {

    private static final Instant AHORA = Instant.parse("2031-03-10T18:00:00Z");
    private static final Clock RELOJ = Clock.fixed(AHORA, ZoneOffset.UTC);

    @Mock private PartidoRepository partidoRepository;
    @Mock private JuegaRepository juegaRepository;
    @Mock private CanalDiscord canal;
    @Mock private AvisosDiscord avisos;
    @Mock private TransactionTemplate transaccion;

    /** Las abiertas a la hora del reloj, sin importar cuándo abrieron (PICA-501). */
    @Test
    void buscaLasVentanasAbiertasALaHoraDelReloj() {
        aviso(true).programada();

        verify(partidoRepository).conCheckinPorAvisar(AHORA);
    }

    @Test
    void desactivadoNoBuscaNada() {
        aviso(false).programada();

        verifyNoInteractions(partidoRepository, canal);
    }

    private AvisoCheckinDiscord aviso(boolean activo) {
        return new AvisoCheckinDiscord(partidoRepository, juegaRepository, canal, avisos, transaccion, activo, RELOJ);
    }
}
