package com.hydra.pica.plataforma_pica.partido.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;

import com.hydra.pica.plataforma_pica.EscenarioTorneo;
import com.hydra.pica.plataforma_pica.TestcontainersConfiguration;
import com.hydra.pica.plataforma_pica.common.email.EmailService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * El mail de la ausencia (HU-309) sale después del commit: si la transacción que declaró al partido sin presentes se
 * deshace, no sale. Sin {@code @Transactional} a propósito, como AvisoObjecionIntegracionTest: cada test arma su
 * torneo con nombres únicos, y la ventana vencida se arma dentro de la transacción que se prueba, así lo que se deshace
 * no queda en la base para las tareas de los otros tests.
 */
@SpringBootTest
@ActiveProfiles("dev")
@Import({TestcontainersConfiguration.class, EscenarioTorneo.class})
class AvisoAusenciaDespuesDelCommitIntegracionTest {

    private static final AtomicInteger SECUENCIA = new AtomicInteger();

    @Autowired private AusenciaService ausenciaService;
    @Autowired private EscenarioTorneo escenario;
    @Autowired private TransactionTemplate transaccion;
    @Autowired private JdbcTemplate jdbc;

    @MockitoBean private EmailService emailService;

    private Long torneo;
    private Long partido;
    private String organizador;

    /** Un torneo de 2 en curso, ya confirmado en la base; los avisos de su llave no cuentan. */
    @BeforeEach
    void enCurso() {
        String sufijo = "aus_" + SECUENCIA.incrementAndGet() + "_" + System.nanoTime();
        organizador = "org_" + sufijo;
        transaccion.executeWithoutResult(estado -> {
            Long org = escenario.usuario(organizador, "ORGANIZADOR").getId();
            Long arbitro = escenario.usuario("arb_" + sufijo, "ARBITRO").getId();
            torneo = escenario.individualEnCurso(org, arbitro, "Copa " + sufijo, "j_" + sufijo + "_", 2);
            partido = escenario.partido(torneo, 1, 1);
        });
        clearInvocations(emailService);
    }

    @Test
    void conElCommitLeLlegaElAvisoDelPartidoSinPresentesAlOrganizador() {
        transaccion.executeWithoutResult(estado -> declararSinPresentes());

        verify(emailService).enviarAviso(startsWith(organizador), startsWith("Partido sin presentes"),
                contains("entrá para ponerle una fecha nueva"));
    }

    @Test
    void siLaTransaccionSeDeshaceNoSaleElAvisoDeLaAusencia() {
        transaccion.executeWithoutResult(estado -> {
            declararSinPresentes();
            estado.setRollbackOnly();
        });

        verify(emailService, never()).enviarAviso(anyString(), startsWith("Partido sin presentes"), anyString());
    }

    /** Con la ventana de check-in vencida hace una hora y nadie presente: queda sin fecha. */
    private void declararSinPresentes() {
        jdbc.update("UPDATE torneo SET checkin_min_antes = 30, checkin_duracion_min = 20 WHERE id = ?", torneo);
        jdbc.update("UPDATE partido SET fecha_programada = now() - interval '1 hour' WHERE id = ?", partido);

        assertThat(ausenciaService.declararSiVencio(partido, Instant.now())).isTrue();
    }
}
