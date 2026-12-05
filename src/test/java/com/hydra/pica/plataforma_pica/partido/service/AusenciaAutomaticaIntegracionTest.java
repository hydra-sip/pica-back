package com.hydra.pica.plataforma_pica.partido.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import com.hydra.pica.plataforma_pica.EscenarioTorneo;
import com.hydra.pica.plataforma_pica.TestcontainersConfiguration;
import com.hydra.pica.plataforma_pica.common.email.EmailService;
import com.hydra.pica.plataforma_pica.partido.domain.EstadoPartido;
import com.hydra.pica.plataforma_pica.partido.domain.Lado;
import com.hydra.pica.plataforma_pica.partido.dto.EventoPartido;
import com.hydra.pica.plataforma_pica.partido.dto.LadoBracket;
import com.hydra.pica.plataforma_pica.partido.dto.ObjecionRequest;
import com.hydra.pica.plataforma_pica.partido.dto.PartidoDetalle;
import com.hydra.pica.plataforma_pica.partido.dto.PronosticoRequest;
import com.hydra.pica.plataforma_pica.partido.dto.ResultadoRequest;
import com.hydra.pica.plataforma_pica.partido.event.PartidoSinPresentes;
import com.hydra.pica.plataforma_pica.partido.event.PaseDirecto;
import com.hydra.pica.plataforma_pica.partido.event.ResultadoConfirmado;
import com.hydra.pica.plataforma_pica.torneo.dto.CheckinTorneoRequest;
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
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.transaction.annotation.Transactional;

/**
 * La victoria por ausencia al vencer la ventana de check-in (HU-309, PICA-252) contra Postgres, llamando a mano a
 * {@link AusenciaAutomatica#declararVencidas()}. Un torneo individual de 4 en curso que empezó ayer; las ventanas se
 * arman con fechas relativas a ahora. Cada test hace rollback al terminar. Los criterios sin presentes, la final y el
 * partido hermano están en {@link AusenciaServiceTest}; el texto de los mails, en {@link AvisoAusenciaTest}.
 */
@SpringBootTest
@ActiveProfiles("dev")
@Import({TestcontainersConfiguration.class, EscenarioTorneo.class})
@Transactional
@RecordApplicationEvents
class AusenciaAutomaticaIntegracionTest {

    private static final byte[] JPG = Arrays.copyOf(new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0},
            2048);

    @Autowired private AusenciaAutomatica ausenciaAutomatica;
    @Autowired private CheckinService checkinService;
    @Autowired private ProgramacionService programacionService;
    @Autowired private PartidoService partidoService;
    @Autowired private TorneoService torneoService;
    @Autowired private ResultadoService resultadoService;
    @Autowired private PronosticoService pronosticoService;
    @Autowired private AvisoAusencia avisoAusencia;
    @Autowired private EvidenciaService evidenciaService;
    @Autowired private ObjecionService objecionService;
    @Autowired private ApplicationEvents eventos;
    @MockitoBean private EmailService emailService;
    @Autowired private EscenarioTorneo escenario;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private EntityManager entityManager;

    private Long organizador;
    private Long torneo;
    /** El primer partido de la primera ronda. */
    private Long partido;

    @BeforeEach
    void enCurso() {
        organizador = escenario.usuario("org_ausencia", "ORGANIZADOR").getId();
        Long arbitro = escenario.usuario("juez_ausencia", "ARBITRO").getId();
        torneo = escenario.individualEnCurso(organizador, arbitro, "Copa Ausencia", "jugador_ausencia_", 4);
        escenario.empezadoAyer(torneo);
        partido = escenario.partido(torneo, 1, 1);
    }

    // --- un solo presente ---------------------------------------------------------

    @Test
    void conUnSoloPresenteGanaPorAusenciaYPasaALaRondaSiguiente() {
        Long inscripcionLocal = inscripcion(partido, "LOCAL");
        vencerLaVentana(partido, "LOCAL");

        assertThat(ausenciaAutomatica.declararVencidas()).isEqualTo(1);

        PartidoDetalle walkover = ver(partido);
        assertThat(walkover.estado()).isEqualTo(EstadoPartido.WALKOVER);
        assertThat(walkover.objecionVenceEn()).isNull();
        assertThat(walkover.local()).extracting(LadoBracket::puntaje, LadoBracket::ganador).containsExactly(null, true);
        assertThat(walkover.visitante()).extracting(LadoBracket::puntaje, LadoBracket::ganador)
                .containsExactly(null, false);
        assertThat(ver(escenario.partido(torneo, 2, 1)).local().inscripcionId()).isEqualTo(inscripcionLocal);
    }

    @Test
    void losPronosticosDeUnWalkoverSePuntuanSegunQuienGano() {
        Long acierta = escenario.usuario("acierta_ausencia", "PARTICIPANTE").getId();
        Long falla = escenario.usuario("falla_ausencia", "PARTICIPANTE").getId();
        abrirLaVentana(partido);
        pronosticoService.pronosticar(acierta, partido, new PronosticoRequest("1"));
        pronosticoService.pronosticar(falla, partido, new PronosticoRequest("2"));
        checkinService.hacer(escenario.jugador(partido, "LOCAL"), partido);
        cerrarLaVentana();

        ausenciaAutomatica.declararVencidas();

        assertThat(puntos(acierta, partido)).isEqualTo(3);
        assertThat(puntos(falla, partido)).isZero();
    }

    @Test
    void delWalkoverSeAvisaALosDosCapitanesYAlOrganizadorAunqueUnMailFalle() {
        vencerLaVentana(partido, "LOCAL");
        String ganador = nombre(partido, "LOCAL");
        String perdedor = nombre(partido, "VISITANTE");
        ausenciaAutomatica.declararVencidas();
        doThrow(new IllegalStateException("SMTP caído")).when(emailService)
                .enviarAviso(eq(email(partido, "LOCAL")), any(), any());

        avisoAusencia.avisar(new ResultadoConfirmado(torneo, partido, inscripcion(partido, "LOCAL"), false));

        for (String email : List.of(email(partido, "LOCAL"), email(partido, "VISITANTE"), "org_ausencia@example.com")) {
            verify(emailService).enviarAviso(eq(email), eq("Victoria por ausencia en Copa Ausencia"),
                    contains(ganador + " ganó por ausencia de " + perdedor));
        }
        verifyNoMoreInteractions(emailService);
        assertThat(ver(partido).estado()).isEqualTo(EstadoPartido.WALKOVER);
    }

    // --- sin presentes: reprogramar ----------------------------------------------------

    @Test
    void sinPresentesPorDefectoElPartidoQuedaSinFechaYNoSeVuelveATomar() {
        vencerLaVentana(partido);

        assertThat(ausenciaAutomatica.declararVencidas()).isEqualTo(1);

        PartidoDetalle reprogramar = ver(partido);
        assertThat(reprogramar.estado()).isEqualTo(EstadoPartido.PROGRAMADO);
        assertThat(reprogramar.fechaProgramada()).isNull();
        assertThat(reprogramar.local().ganador()).isNull();
        assertThat(ausenciaAutomatica.declararVencidas()).isZero();
        assertThat(eventos.stream(PartidoSinPresentes.class))
                .containsExactly(new PartidoSinPresentes(torneo, partido));
    }

    @Test
    void sinPresentesQuedaEnLaAuditoriaConElCriterioYEnElHistorialDelPartido() {
        vencerLaVentana(partido);
        ausenciaAutomatica.declararVencidas();
        entityManager.flush();
        entityManager.clear();
        assertThat(jdbc.queryForList("""
                SELECT usuario_id IS NULL AS sistema, detalle ->> 'criterio' AS criterio FROM auditoria
                WHERE accion = 'MODIFICACION' AND entidad = 'PARTIDO' AND entidad_id = ?
                  AND detalle ->> 'resultado' = 'SIN_PRESENTES'""", String.valueOf(partido)))
                .containsExactly(Map.of("sistema", true, "criterio", "REPROGRAMAR"));

        // se juega en la fecha nueva, con los dos presentes, y el rival objeta: el historial muestra que no se
        // presentó nadie la primera vez
        abrirLaVentana(partido, "LOCAL", "VISITANTE");
        Long local = escenario.jugador(partido, "LOCAL");
        Long visitante = escenario.jugador(partido, "VISITANTE");
        resultadoService.cargar(local, partido, new ResultadoRequest(2, 0, null, null));
        evidenciaService.subir(visitante, partido, JPG, "http://localhost/api/v1/partidos/1/evidencias");
        resultadoService.objetar(visitante, partido, new ObjecionRequest("No fue así", 0, 1, null, null));
        entityManager.flush();
        entityManager.clear();

        assertThat(objecionService.comparar(organizador, partido).historial())
                .extracting(EventoPartido::evento, EventoPartido::usuario, EventoPartido::lado)
                .containsExactly(tuple("PROGRAMADO", "org_ausencia Test", null), tuple("SIN_PRESENTES", null, null),
                        tuple("PROGRAMADO", "org_ausencia Test", null),
                        tuple("CHECKIN", nombre(partido, "LOCAL"), Lado.LOCAL),
                        tuple("CHECKIN", nombre(partido, "VISITANTE"), Lado.VISITANTE),
                        tuple("CARGADO", nombre(partido, "LOCAL"), Lado.LOCAL),
                        tuple("OBJETADO", nombre(partido, "VISITANTE"), Lado.VISITANTE));
    }

    // --- sin presentes: descalificar a los dos y pase directo ------------------------------

    @Test
    void conDescalificarAmbosLosDosPierdenNadiePasaYLosPronosticosQuedanSinPuntos() {
        Long espectador = escenario.usuario("espectador_ausencia", "PARTICIPANTE").getId();
        descalificarAmbos();
        abrirLaVentana(partido);
        pronosticoService.pronosticar(espectador, partido, new PronosticoRequest("1"));
        cerrarLaVentana();

        assertThat(ausenciaAutomatica.declararVencidas()).isEqualTo(1);

        PartidoDetalle descalificados = ver(partido);
        assertThat(descalificados.estado()).isEqualTo(EstadoPartido.WALKOVER);
        assertThat(descalificados.local().ganador()).isFalse();
        assertThat(descalificados.visitante().ganador()).isFalse();
        PartidoDetalle laFinal = ver(escenario.partido(torneo, 2, 1));
        assertThat(laFinal.local()).isNull();
        assertThat(laFinal.visitante()).isNull();
        assertThat(puntos(espectador, partido)).isNull();
        assertThat(criterios(partido)).containsExactly("DESCALIFICAR_AMBOS");
        assertThat(eventos.stream(PartidoSinPresentes.class))
                .containsExactly(new PartidoSinPresentes(torneo, partido));
    }

    @Test
    void elGanadorQueLlegaAUnPartidoConElHermanoSinGanadorPasaDirectoYSigueAvanzando() {
        Long ocho = escenario.individualEnCurso(organizador, escenario.usuario("juez_ocho", "ARBITRO").getId(),
                "Copa Ocho", "jugador_ocho_", 8);
        escenario.empezadoAyer(ocho);
        torneo = ocho;
        descalificarAmbos();
        Long primero = escenario.partido(ocho, 1, 1);
        vencerLaVentana(primero);
        ausenciaAutomatica.declararVencidas();
        Long segundo = escenario.partido(ocho, 1, 2);
        Long ganador = inscripcion(segundo, "VISITANTE");

        resultadoService.cargar(escenario.jugador(segundo, "LOCAL"), segundo, new ResultadoRequest(0, 2, null, null));
        resultadoService.aceptar(escenario.jugador(segundo, "VISITANTE"), segundo);

        Long semifinal = escenario.partido(ocho, 2, 1);
        assertThat(ver(semifinal).estado()).isEqualTo(EstadoPartido.CONFIRMADO);
        assertThat(ver(semifinal).visitante()).extracting(LadoBracket::inscripcionId, LadoBracket::ganador)
                .containsExactly(ganador, true);
        assertThat(ver(escenario.partido(ocho, 3, 1)).local().inscripcionId()).isEqualTo(ganador);
        assertThat(eventos.stream(PaseDirecto.class)).containsExactly(new PaseDirecto(ocho, semifinal, ganador));
        entityManager.flush();
        assertThat(jdbc.queryForList("""
                SELECT usuario_id IS NULL AS sistema, detalle ->> 'lado' AS lado,
                       (detalle ->> 'inscripcionId')::bigint AS inscripcion
                FROM auditoria WHERE accion = 'MODIFICACION' AND entidad = 'PARTIDO' AND entidad_id = ?
                  AND detalle ->> 'resultado' = 'PASE_DIRECTO'""", String.valueOf(semifinal)))
                .containsExactly(Map.of("sistema", true, "lado", "VISITANTE", "inscripcion", ganador));
    }

    // --- lo que la tarea saltea ------------------------------------------------------

    @Test
    void salteaLosDosPresentesElResultadoCargadoSinFechaSinRivalYDentroDeLaTolerancia() {
        abrirLaVentana(partido, "LOCAL", "VISITANTE"); // EN_JUEGO: estuvieron los dos
        Long conResultado = escenario.partido(torneo, 1, 2);
        programacionService.programar(organizador, conResultado, Instant.now().plus(5, ChronoUnit.MINUTES));
        checkinService.hacer(escenario.jugador(conResultado, "LOCAL"), conResultado);
        checkinService.hacer(escenario.jugador(conResultado, "VISITANTE"), conResultado);
        resultadoService.cargar(escenario.jugador(conResultado, "LOCAL"), conResultado,
                new ResultadoRequest(1, 0, null, null));
        Long sinRival = escenario.partido(torneo, 2, 1);
        // se programan con la ventana abierta (con ella cerrada ya no se puede, PICA-537) y después vence
        programacionService.programar(organizador, sinRival, Instant.now().plus(5, ChronoUnit.MINUTES));
        cerrarLaVentana();

        assertThat(ausenciaAutomatica.declararVencidas()).isZero();

        assertThat(ver(partido).estado()).isEqualTo(EstadoPartido.EN_JUEGO);
        assertThat(ver(conResultado).estado()).isEqualTo(EstadoPartido.RESULTADO_CARGADO);
        assertThat(ver(sinRival).estado()).isEqualTo(EstadoPartido.PROGRAMADO);
    }

    private void descalificarAmbos() {
        torneoService.configurarCheckin(organizador, torneo, new CheckinTorneoRequest(30, 20, "DESCALIFICAR_AMBOS"));
    }

    /** Los criterios que la auditoría dice que se aplicaron al partido sin presentes. */
    private List<String> criterios(Long partido) {
        entityManager.flush();
        return jdbc.queryForList("""
                SELECT detalle ->> 'criterio' FROM auditoria
                WHERE entidad = 'PARTIDO' AND entidad_id = ? AND detalle ->> 'resultado' = 'SIN_PRESENTES'""",
                String.class, String.valueOf(partido));
    }

    /** Con la ventana abierta y los {@code presentes} con check-in, la cierra: ver {@link #cerrarLaVentana()}. */
    private void vencerLaVentana(Long partido, String... presentes) {
        abrirLaVentana(partido, presentes);
        cerrarLaVentana();
    }

    /** Programa el partido dentro de 5 minutos con una ventana de 30 y 30, abierta, y hacen check-in los presentes. */
    private void abrirLaVentana(Long partido, String... presentes) {
        torneoService.configurarCheckin(organizador, torneo, new CheckinTorneoRequest(30, 30));
        programacionService.programar(organizador, partido, Instant.now().plus(5, ChronoUnit.MINUTES));
        for (String lado : presentes) {
            checkinService.hacer(escenario.jugador(partido, lado), partido);
        }
    }

    /** La ventana se achica a 30 y 20: la de un partido dentro de 5 minutos cerró hace 5, 3 más allá de la tolerancia. */
    private void cerrarLaVentana() {
        torneoService.configurarCheckin(organizador, torneo, new CheckinTorneoRequest(30, 20));
        entityManager.flush();
        entityManager.clear();
    }

    private PartidoDetalle ver(Long partido) {
        entityManager.flush();
        entityManager.clear();
        return partidoService.ver(organizador, partido);
    }

    /** "{username} Test", como los arma el escenario. */
    private String nombre(Long partido, String lado) {
        return jdbc.queryForObject("SELECT username FROM usuario WHERE id = ?", String.class,
                escenario.jugador(partido, lado)) + " Test";
    }

    private String email(Long partido, String lado) {
        return jdbc.queryForObject("SELECT email FROM usuario WHERE id = ?", String.class,
                escenario.jugador(partido, lado));
    }

    private Integer puntos(Long usuario, Long partido) {
        entityManager.flush();
        return jdbc.queryForObject("SELECT puntos FROM pronostico WHERE usuario_id = ? AND partido_id = ?",
                Integer.class, usuario, partido);
    }

    private Long inscripcion(Long partido, String lado) {
        return jdbc.queryForObject("SELECT inscripcion_id FROM juega WHERE partido_id = ? AND lado = ?", Long.class,
                partido, lado);
    }
}
