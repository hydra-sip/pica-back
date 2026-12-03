package com.hydra.pica.plataforma_pica.notificacion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import com.hydra.pica.plataforma_pica.EscenarioTorneo;
import com.hydra.pica.plataforma_pica.TestcontainersConfiguration;
import com.hydra.pica.plataforma_pica.common.email.EmailService;
import com.hydra.pica.plataforma_pica.partido.dto.LaudoRequest;
import com.hydra.pica.plataforma_pica.partido.dto.ObjecionRequest;
import com.hydra.pica.plataforma_pica.partido.dto.ResultadoRequest;
import com.hydra.pica.plataforma_pica.partido.service.EvidenciaService;
import com.hydra.pica.plataforma_pica.partido.service.LaudoService;
import com.hydra.pica.plataforma_pica.partido.service.ResultadoService;
import com.hydra.pica.plataforma_pica.torneo.dto.MiDesignacion;
import com.hydra.pica.plataforma_pica.torneo.service.DesignacionesService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * El aviso de una objeción por el centro de notificaciones (PICA-491), contra Postgres: al organizador y a los
 * árbitros que pueden resolverla les llega a la campana (y por mail) con el enlace a las objeciones del torneo, y Mis
 * designaciones cuenta las que esperan el laudo. Sin {@code @Transactional} a propósito, como
 * AvisosHU808IntegracionTest: el aviso sale AFTER_COMMIT. Las notificaciones se entregan en el hilo del test.
 */
@SpringBootTest
@ActiveProfiles("dev")
@Import({TestcontainersConfiguration.class, EscenarioTorneo.class})
class AvisoObjecionIntegracionTest {

    private static final AtomicInteger SECUENCIA = new AtomicInteger();
    private static final byte[] JPG = Arrays.copyOf(new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0},
            2048);
    private static final String URL = "http://localhost/api/v1/partidos/1/evidencias";
    private static final String MOTIVO = "Terminó 1-2: está en la planilla firmada";

    @Autowired private EscenarioTorneo escenario;
    @Autowired private TransactionTemplate transaccion;
    @Autowired private ResultadoService resultadoService;
    @Autowired private EvidenciaService evidenciaService;
    @Autowired private LaudoService laudoService;
    @Autowired private DesignacionesService designacionesService;
    @Autowired private JdbcTemplate jdbc;

    @MockitoBean private EmailService emailService;

    /** {@code local} y {@code visitante}: los nombres de los jugadores de la final. */
    private record Escenario(Long torneo, String nombre, Long organizador, Long arbitro, Long partido, String local,
                             String visitante) {
    }

    @Test
    @DisplayName("al objetar, el organizador y el árbitro que la puede resolver la reciben en la campana y por mail")
    void laObjecionLlegaALaCampanaDelArbitroYDelOrganizador() {
        Escenario e = torneo(true);

        Long evidencia = objetar(e);

        for (Long usuario : List.of(e.arbitro(), e.organizador())) {
            assertThat(notificaciones(usuario)).singleElement().satisfies(n -> {
                assertThat(n.get("tipo")).isEqualTo("RESULTADO_OBJETADO");
                assertThat(n.get("titulo")).isEqualTo("Objetaron " + e.local() + " vs " + e.visitante() + " en "
                        + e.nombre());
                assertThat((String) n.get("cuerpo")).contains("Motivo: " + MOTIVO,
                        "Queda en suspenso hasta que lo resuelva un árbitro.");
                assertThat(n.get("enlace")).isEqualTo("/torneos/" + e.torneo() + "/objeciones");
            });
            verify(emailService).enviarAviso(eq(email(usuario)), startsWith("Objetaron "),
                    contains("/torneos/" + e.torneo() + "/objeciones"));
        }
        // los jugadores no: el que objetó ya sabe, y al otro le llega el laudo
        assertThat(notificaciones(jugador(e, "LOCAL"))).extracting(n -> n.get("tipo"))
                .doesNotContain("RESULTADO_OBJETADO");
        assertThat(notificaciones(jugador(e, "VISITANTE"))).extracting(n -> n.get("tipo"))
                .doesNotContain("RESULTADO_OBJETADO");
        assertThat(evidencia).isNotNull();
    }

    @Test
    @DisplayName("un árbitro que solo carga resultados no la recibe: no la puede resolver")
    void sinPermisoParaResolverNoLaRecibe() {
        Escenario e = torneo(false);

        objetar(e);

        assertThat(notificaciones(e.arbitro())).isEmpty();
        verify(emailService, never()).enviarAviso(eq(email(e.arbitro())), startsWith("Objetaron "),
                contains("/objeciones"));
        assertThat(notificaciones(e.organizador())).extracting(n -> n.get("tipo"))
                .containsExactly("RESULTADO_OBJETADO");
    }

    @Test
    @DisplayName("Mis designaciones cuenta las objeciones que esperan el laudo, y después del laudo ninguna")
    void misDesignacionesCuentaLasObjecionesPendientes() {
        Escenario e = torneo(true);
        assertThat(pendientes(e)).isZero();

        Long evidencia = objetar(e);
        assertThat(pendientes(e)).isEqualTo(1);

        laudoService.laudar(e.arbitro(), e.partido(),
                new LaudoRequest(1, 2, null, null, "La planilla firmada dice 1-2", evidencia));
        assertThat(pendientes(e)).isZero();
    }

    @Test
    @DisplayName("sin permiso para resolverlas, Mis designaciones no cuenta las objeciones")
    void sinPermisoNoCuenta() {
        Escenario e = torneo(false);

        objetar(e);

        assertThat(pendientes(e)).isZero();
    }

    // --- ayudas -------------------------------------------------------------------------------------

    /** Un torneo de dos en curso: la final sin jugar; el árbitro aceptó, con o sin permiso para resolver. */
    private Escenario torneo(boolean resuelveObjeciones) {
        String sufijo = "obj_" + SECUENCIA.incrementAndGet() + "_" + System.nanoTime();
        String nombre = "Copa " + sufijo;
        return transaccion.execute(estado -> {
            Long organizador = escenario.usuario("org_" + sufijo, "ORGANIZADOR").getId();
            Long arbitro = escenario.usuario("arb_" + sufijo, "ARBITRO").getId();
            Long torneo = escenario.individualEnCurso(organizador, arbitro, nombre, "j_" + sufijo + "_", 2);
            if (resuelveObjeciones) {
                escenario.habilitarArbitro(torneo);
            }
            Long partido = escenario.partido(torneo, 1, 1);
            return new Escenario(torneo, nombre, organizador, arbitro, partido,
                    nombre(escenario.jugador(partido, "LOCAL")), nombre(escenario.jugador(partido, "VISITANTE")));
        });
    }

    /** El local carga 2-1 y el visitante lo objeta con una foto; devuelve la evidencia. */
    private Long objetar(Escenario e) {
        Long local = jugador(e, "LOCAL");
        Long visitante = jugador(e, "VISITANTE");
        resultadoService.cargar(local, e.partido(), new ResultadoRequest(2, 1, null, null));
        Long evidencia = evidenciaService.subir(visitante, e.partido(), JPG, URL).id();
        resultadoService.objetar(visitante, e.partido(), new ObjecionRequest(MOTIVO, 1, 2, null, null));
        return evidencia;
    }

    private long pendientes(Escenario e) {
        return designacionesService.mias(e.arbitro()).stream()
                .filter(d -> d.torneoId().equals(e.torneo()))
                .mapToLong(MiDesignacion::objecionesPendientes)
                .sum();
    }

    private Long jugador(Escenario e, String lado) {
        return escenario.jugador(e.partido(), lado);
    }

    private String nombre(Long usuario) {
        return jdbc.queryForObject("""
                SELECT p.nombres || ' ' || p.apellidos FROM usuario u JOIN persona p ON p.id = u.persona_id
                WHERE u.id = ?""", String.class, usuario);
    }

    private String email(Long usuario) {
        return jdbc.queryForObject("SELECT email FROM usuario WHERE id = ?", String.class, usuario);
    }

    private List<Map<String, Object>> notificaciones(Long usuario) {
        return jdbc.queryForList("SELECT tipo, titulo, cuerpo, enlace FROM notificacion WHERE usuario_id = ? ORDER BY id",
                usuario);
    }
}
