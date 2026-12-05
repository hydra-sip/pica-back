package com.hydra.pica.plataforma_pica.partido.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.hydra.pica.plataforma_pica.EscenarioTorneo;
import com.hydra.pica.plataforma_pica.TestcontainersConfiguration;
import com.hydra.pica.plataforma_pica.common.email.EmailService;
import com.hydra.pica.plataforma_pica.common.error.ApiException;
import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import com.hydra.pica.plataforma_pica.common.error.ErrorCampo;
import com.hydra.pica.plataforma_pica.partido.domain.EstadoPartido;
import com.hydra.pica.plataforma_pica.partido.domain.Lado;
import com.hydra.pica.plataforma_pica.partido.dto.CheckinPartido.EstadoVentana;
import com.hydra.pica.plataforma_pica.partido.dto.CheckinPartido.LadoCheckin;
import com.hydra.pica.plataforma_pica.partido.dto.CheckinPartido.VentanaCheckin;
import com.hydra.pica.plataforma_pica.partido.dto.CheckinPartido;
import com.hydra.pica.plataforma_pica.partido.dto.EventoPartido;
import com.hydra.pica.plataforma_pica.partido.dto.ObjecionRequest;
import com.hydra.pica.plataforma_pica.partido.dto.PartidoDetalle;
import com.hydra.pica.plataforma_pica.partido.dto.ResultadoRequest;
import com.hydra.pica.plataforma_pica.torneo.domain.CriterioSinPresentes;
import com.hydra.pica.plataforma_pica.torneo.dto.CheckinTorneoRequest;
import com.hydra.pica.plataforma_pica.torneo.dto.TorneoInformacion;
import com.hydra.pica.plataforma_pica.torneo.service.TorneoService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;

/**
 * Programar los partidos y la ventana de check-in (HU-308, PICA-250) contra Postgres: la fecha del partido, la
 * configuración del torneo y el check-in de cada capitán. La tolerancia de la ventana y quién puede programar o hacer
 * check-in están en {@link VentanasCheckinTest}, {@link ProgramacionServiceTest} y {@link CheckinServiceTest}. Un
 * torneo individual de 4 en curso; las ventanas se arman con fechas relativas a ahora. Cada test hace rollback al
 * terminar.
 */
@SpringBootTest
@ActiveProfiles("dev")
@Import({TestcontainersConfiguration.class, EscenarioTorneo.class})
@Transactional
class CheckinIntegracionTest {

    /** Después del inicio del torneo, que el escenario pone dentro de dos semanas. */
    private static final byte[] JPG = Arrays.copyOf(new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0},
            2048);
    private static final Instant FECHA = Instant.now().plus(20, ChronoUnit.DAYS).truncatedTo(ChronoUnit.MINUTES);

    @Autowired private ProgramacionService programacionService;
    @Autowired private CheckinService checkinService;
    @Autowired private PartidoService partidoService;
    @Autowired private ResultadoService resultadoService;
    @Autowired private TorneoService torneoService;
    @Autowired private EvidenciaService evidenciaService;
    @Autowired private ObjecionService objecionService;
    @MockitoBean private EmailService emailService;
    @Autowired private EscenarioTorneo escenario;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private EntityManager entityManager;

    private Long organizador;
    private Long arbitro;
    private Long torneo;
    private Long partido;

    @BeforeEach
    void enCurso() {
        organizador = escenario.usuario("org_checkin", "ORGANIZADOR").getId();
        arbitro = escenario.usuario("juez_checkin", "ARBITRO").getId();
        torneo = escenario.individualEnCurso(organizador, arbitro, "Copa Check-in", "jugador_checkin_", 4);
        partido = escenario.partido(torneo, 1, 1);
    }

    // --- programar el partido -------------------------------------------------

    @Test
    void elOrganizadorLePoneFechaAlPartidoYQuedaEnLaAuditoria() {
        Instant fecha = Instant.parse("2031-03-10T18:00:00Z");

        PartidoDetalle programado = programacionService.programar(organizador, partido, fecha);

        assertThat(programado.fechaProgramada()).isEqualTo(fecha);
        entityManager.flush();
        assertThat(jdbc.queryForMap("""
                SELECT usuario_id, detalle ->> 'resultado' AS resultado, detalle ->> 'fechaProgramada' AS fecha
                FROM auditoria WHERE accion = 'MODIFICACION' AND entidad = 'PARTIDO' AND entidad_id = ?""",
                String.valueOf(partido)))
                .isEqualTo(Map.of("usuario_id", organizador, "resultado", "PROGRAMADO",
                        "fecha", "2031-03-10T18:00:00Z"));
    }

    @Test
    void laProgramacionApareceEnElHistorialDelPartido() {
        programacionService.programar(organizador, partido, FECHA);
        Long local = escenario.jugador(partido, "LOCAL");
        Long visitante = escenario.jugador(partido, "VISITANTE");
        resultadoService.cargar(local, partido, new ResultadoRequest(2, 0, null, null));
        evidenciaService.subir(visitante, partido, JPG, "http://localhost/api/v1/partidos/1/evidencias");
        resultadoService.objetar(visitante, partido, new ObjecionRequest("No fue así", 0, 1, null, null));
        entityManager.flush();
        entityManager.clear();

        List<EventoPartido> historial = objecionService.comparar(organizador, partido).historial();

        assertThat(historial).extracting(EventoPartido::evento).containsExactly("PROGRAMADO", "CARGADO", "OBJETADO");
        assertThat(historial.getFirst())
                .extracting(EventoPartido::usuario, EventoPartido::lado, EventoPartido::fechaProgramada)
                .containsExactly("org_checkin Test", null, FECHA);
        assertThat(historial.get(1).fechaProgramada()).isNull();
    }

    // --- configurar la ventana del torneo -----------------------------------------

    @Test
    void elOrganizadorConfiguraLaVentanaYQuedaEnElTorneoYEnLaAuditoria() {
        TorneoInformacion torneoConVentana =
                torneoService.configurarCheckin(organizador, torneo, new CheckinTorneoRequest(30, 20));

        assertThat(torneoConVentana).extracting(TorneoInformacion::checkinMinAntes, TorneoInformacion::checkinDuracion)
                .containsExactly(30, 20);
        entityManager.flush();
        assertThat(jdbc.queryForMap("""
                SELECT usuario_id, detalle ->> 'minAntes' AS min_antes, detalle ->> 'duracion' AS duracion
                FROM auditoria WHERE accion = 'MODIFICACION' AND entidad = 'TORNEO' AND entidad_id = ?""",
                String.valueOf(torneo)))
                .isEqualTo(Map.of("usuario_id", organizador, "min_antes", "30", "duracion", "20"));
    }

    // --- consultar y hacer check-in ---------------------------------------------

    @Test
    void conElPartidoDentroDe20MinutosLaVentanaEstaAbierta() {
        Instant fecha = programarDentroDe(20);

        CheckinPartido checkin = checkinService.ver(arbitro, partido);

        assertThat(checkin.ventana()).isEqualTo(
                new VentanaCheckin(fecha.minus(30, ChronoUnit.MINUTES), fecha.minus(15, ChronoUnit.MINUTES)));
        assertThat(checkin.estadoVentana()).isEqualTo(EstadoVentana.ABIERTA);
        assertThat(checkin.local()).isEqualTo(new LadoCheckin(nombre("LOCAL"), null));
        assertThat(checkin.miLado()).isNull();
    }

    @Test
    void elPrimerCheckinPasaElPartidoACheckInYElSegundoAEnJuego() {
        programarDentroDe(20);
        Long local = escenario.jugador(partido, "LOCAL");
        Long visitante = escenario.jugador(partido, "VISITANTE");
        Instant antes = Instant.now();

        CheckinPartido delLocal = checkinService.hacer(local, partido);

        assertThat(delLocal.miLado()).isEqualTo(Lado.LOCAL);
        assertThat(delLocal.local().checkinEn()).isBetween(antes, Instant.now());
        assertThat(delLocal.visitante().checkinEn()).isNull();
        assertThat(partidoService.ver(arbitro, partido).estado()).isEqualTo(EstadoPartido.CHECK_IN);

        CheckinPartido delVisitante = checkinService.hacer(visitante, partido);

        assertThat(delVisitante.miLado()).isEqualTo(Lado.VISITANTE);
        assertThat(delVisitante.local().checkinEn()).isEqualTo(delLocal.local().checkinEn());
        assertThat(delVisitante.visitante().checkinEn()).isNotNull();
        assertThat(partidoService.ver(arbitro, partido).estado()).isEqualTo(EstadoPartido.EN_JUEGO);
    }

    @Test
    void conVentanaElResultadoSeCargaRecienConLosDosPresentes() {
        programarDentroDe(20);
        Long local = escenario.jugador(partido, "LOCAL");
        Long visitante = escenario.jugador(partido, "VISITANTE");
        ResultadoRequest dosACero = new ResultadoRequest(2, 0, null, null);

        assertThatThrownBy(() -> resultadoService.cargar(local, partido, dosACero))
                .extracting(e -> ((ApiException) e).getCodigo()).isEqualTo(CodigoError.CHECKIN_PENDIENTE);
        checkinService.hacer(local, partido);
        assertThatThrownBy(() -> resultadoService.cargar(local, partido, dosACero))
                .extracting(e -> ((ApiException) e).getCodigo()).isEqualTo(CodigoError.CHECKIN_PENDIENTE);
        checkinService.hacer(visitante, partido);

        assertThat(resultadoService.cargar(local, partido, dosACero).estado())
                .isEqualTo(EstadoPartido.RESULTADO_CARGADO);
    }

    @Test
    void cadaCheckinQuedaEnLaAuditoriaYEnElHistorialDelPartido() {
        programarDentroDe(20);
        Long local = escenario.jugador(partido, "LOCAL");
        Long visitante = escenario.jugador(partido, "VISITANTE");
        checkinService.hacer(visitante, partido);
        checkinService.hacer(local, partido);
        resultadoService.cargar(local, partido, new ResultadoRequest(2, 0, null, null));
        evidenciaService.subir(visitante, partido, JPG, "http://localhost/api/v1/partidos/1/evidencias");
        resultadoService.objetar(visitante, partido, new ObjecionRequest("No fue así", 0, 1, null, null));
        entityManager.flush();
        entityManager.clear();

        assertThat(jdbc.queryForList("""
                SELECT usuario_id, detalle ->> 'lado' AS lado FROM auditoria
                WHERE accion = 'MODIFICACION' AND entidad = 'PARTIDO' AND entidad_id = ?
                  AND detalle ->> 'resultado' = 'CHECKIN' ORDER BY id""", String.valueOf(partido)))
                .containsExactly(Map.of("usuario_id", visitante, "lado", "VISITANTE"),
                        Map.of("usuario_id", local, "lado", "LOCAL"));
        assertThat(objecionService.comparar(organizador, partido).historial())
                .extracting(EventoPartido::evento, EventoPartido::lado, EventoPartido::equipo)
                .containsExactly(tuple("PROGRAMADO", null, null),
                        tuple("CHECKIN", Lado.VISITANTE, nombre("VISITANTE")),
                        tuple("CHECKIN", Lado.LOCAL, nombre("LOCAL")),
                        tuple("CARGADO", Lado.LOCAL, nombre("LOCAL")),
                        tuple("OBJETADO", Lado.VISITANTE, nombre("VISITANTE")));
    }

    /**
     * Con la ventana de 30 minutos antes y 15 de duración, programa el partido a {@code minutos} de ahora. Para eso
     * el torneo empieza ayer.
     */
    private Instant programarDentroDe(int minutos) {
        escenario.empezadoAyer(torneo);
        torneoService.configurarCheckin(organizador, torneo, new CheckinTorneoRequest(30, 15));
        Instant fecha = Instant.now().plus(minutos, ChronoUnit.MINUTES).truncatedTo(ChronoUnit.SECONDS);
        programacionService.programar(organizador, partido, fecha);
        return fecha;
    }

    /** "{username} Test", como los arma el escenario. */
    private String nombre(String lado) {
        return jdbc.queryForObject("SELECT username FROM usuario WHERE id = ?", String.class,
                escenario.jugador(partido, lado)) + " Test";
    }

}
