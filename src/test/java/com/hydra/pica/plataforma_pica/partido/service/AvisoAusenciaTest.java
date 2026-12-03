package com.hydra.pica.plataforma_pica.partido.service;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;

import com.hydra.pica.plataforma_pica.common.email.EmailService;
import com.hydra.pica.plataforma_pica.partido.domain.EstadoPartido;
import com.hydra.pica.plataforma_pica.partido.domain.Juega;
import com.hydra.pica.plataforma_pica.partido.domain.Lado;
import com.hydra.pica.plataforma_pica.partido.domain.Partido;
import com.hydra.pica.plataforma_pica.partido.event.PartidoSinPresentes;
import com.hydra.pica.plataforma_pica.partido.event.PaseDirecto;
import com.hydra.pica.plataforma_pica.partido.event.ResultadoConfirmado;
import com.hydra.pica.plataforma_pica.partido.repository.JuegaRepository;
import com.hydra.pica.plataforma_pica.partido.repository.PartidoRepository;
import com.hydra.pica.plataforma_pica.torneo.domain.EstadoTorneo;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/** Los mails de la ausencia (HU-309): a quién le llegan y qué dicen. */
@ExtendWith(MockitoExtension.class)
class AvisoAusenciaTest {

    private static final String ENLACE = "http://localhost:5173/partidos/10";
    private static final String CRUCE = "Ninguno de los dos hizo check-in a tiempo en local Test vs visitante Test, en "
            + "Copa Test.";

    @Mock private PartidoRepository partidoRepository;
    @Mock private JuegaRepository juegaRepository;
    @Mock private EmailService emailService;

    private AvisoAusencia avisoAusencia;
    private Torneo torneo;
    private Partido partido;
    private List<Juega> lados;

    @BeforeEach
    void sinPresentes() {
        avisoAusencia = new AvisoAusencia(partidoRepository, juegaRepository, emailService, "http://localhost:5173");
        torneo = Entidades.torneo(1L, Entidades.usuario(9L, "org"), EstadoTorneo.EN_CURSO);
        partido = Entidades.partido(10L, torneo, 1, 1);
        lados = List.of(
                Entidades.lado(partido, Entidades.inscripcion(101L, torneo, Entidades.usuario(1L, "local")),
                        Lado.LOCAL),
                Entidades.lado(partido, Entidades.inscripcion(102L, torneo,
                        Entidades.usuario(2L, "visitante")), Lado.VISITANTE));
        when(partidoRepository.findById(10L)).thenReturn(Optional.of(partido));
    }

    @Test
    void unResultadoConfirmadoQueNoEsWalkoverNoSeAvisaComoAusencia() {
        partido.setEstado(EstadoPartido.CONFIRMADO);

        avisoAusencia.avisar(new ResultadoConfirmado(1L, 10L, 101L, false));

        verifyNoInteractions(emailService);
    }

    @Test
    void delPartidoSinPresentesSeAvisaALosCapitanesYAlOrganizadorConElEnlaceParaReprogramar() {
        when(juegaRepository.delPartido(10L)).thenReturn(lados);

        avisoAusencia.avisar(new PartidoSinPresentes(1L, 10L));

        String paraCapitanes = CRUCE + " El partido queda sin fecha: el organizador le va a poner una nueva.\n\n"
                + ENLACE + "\n";
        verify(emailService).enviarAviso("local@example.com", "Partido sin presentes en Copa Test", paraCapitanes);
        verify(emailService).enviarAviso("visitante@example.com", "Partido sin presentes en Copa Test", paraCapitanes);
        verify(emailService).enviarAviso("org@example.com", "Partido sin presentes en Copa Test",
                CRUCE + " El partido queda sin fecha: entrá para ponerle una fecha nueva: " + ENLACE + "\n");
        verifyNoMoreInteractions(emailService);
    }

    @Test
    void delDescalificarALosDosSeAvisaALosCapitanesYAlOrganizador() {
        partido.setEstado(EstadoPartido.WALKOVER);
        when(juegaRepository.delPartido(10L)).thenReturn(lados);

        avisoAusencia.avisar(new PartidoSinPresentes(1L, 10L));

        String texto = CRUCE + " Quedan descalificados los dos: ninguno pasa de ronda.\n\n" + ENLACE + "\n";
        for (String email : List.of("local@example.com", "visitante@example.com", "org@example.com")) {
            verify(emailService).enviarAviso(email, "Partido sin presentes en Copa Test", texto);
        }
        verifyNoMoreInteractions(emailService);
    }

    @Test
    void delPaseDirectoSeAvisaAlQuePasaYAlOrganizador() {
        when(juegaRepository.delPartido(10L)).thenReturn(lados);

        avisoAusencia.avisar(new PaseDirecto(1L, 10L, 102L));

        String texto = "visitante Test pasa de ronda sin jugar en Copa Test: descalificaron a los dos del otro cruce, "
                + "porque ninguno hizo check-in a tiempo.\n\n" + ENLACE + "\n";
        verify(emailService).enviarAviso("visitante@example.com", "Pase directo en Copa Test", texto);
        verify(emailService).enviarAviso("org@example.com", "Pase directo en Copa Test", texto);
        verifyNoMoreInteractions(emailService);
    }
}
