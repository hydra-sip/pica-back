package com.hydra.pica.plataforma_pica.partido.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.assertj.core.api.Assertions.within;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import com.hydra.pica.plataforma_pica.EscenarioTorneo;
import com.hydra.pica.plataforma_pica.TestcontainersConfiguration;
import com.hydra.pica.plataforma_pica.common.email.EmailService;
import com.hydra.pica.plataforma_pica.common.error.ApiException;
import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import com.hydra.pica.plataforma_pica.common.error.ErrorCampo;
import com.hydra.pica.plataforma_pica.partido.domain.Decision;
import com.hydra.pica.plataforma_pica.partido.domain.EstadoPartido;
import com.hydra.pica.plataforma_pica.partido.domain.Lado;
import com.hydra.pica.plataforma_pica.partido.dto.EvidenciaDetalle;
import com.hydra.pica.plataforma_pica.partido.dto.LaudoRequest;
import com.hydra.pica.plataforma_pica.partido.dto.ObjecionDetalle;
import com.hydra.pica.plataforma_pica.partido.dto.ObjecionRequest;
import com.hydra.pica.plataforma_pica.partido.dto.PartidoDetalle;
import com.hydra.pica.plataforma_pica.partido.dto.ResultadoRequest;
import com.hydra.pica.plataforma_pica.partido.event.ResultadoCargado;
import com.hydra.pica.plataforma_pica.partido.event.ResultadoConfirmado;
import com.hydra.pica.plataforma_pica.partido.event.ResultadoObjetado;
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
 * Cargar el resultado y la evidencia (HU-301, PICA-241) contra Postgres, más penales y el próximo cruce. Aceptarlo, la
 * confirmación al vencer el plazo y el avance de la llave hasta la final (PICA-242). Objetarlo (PICA-244) y el laudo
 * (PICA-248). Quién puede hacer cada cosa y cuándo está en los unitarios ({@link ResultadoServiceTest},
 * {@link EvidenciaServiceTest}, {@link LaudoServiceTest}, {@link PartidosTest}). Un torneo individual de 4 con el
 * bracket generado; cada test hace rollback al terminar.
 */
@SpringBootTest
@ActiveProfiles("dev")
@Import({TestcontainersConfiguration.class, EscenarioTorneo.class})
@Transactional
@RecordApplicationEvents
class ResultadoServiceIntegracionTest {

    private static final byte[] JPG = foto(new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0}, 2048);
    private static final String URL = "http://localhost/api/v1/partidos/1/evidencias";

    @Autowired private ResultadoService resultadoService;
    @Autowired private PartidoService partidoService;
    @Autowired private EvidenciaService evidenciaService;
    @Autowired private ConfirmacionAutomatica confirmacionAutomatica;
    @Autowired private LaudoService laudoService;
    @MockitoBean private EmailService emailService;
    @Autowired private ApplicationEvents eventos;
    @Autowired private EscenarioTorneo escenario;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private EntityManager entityManager;

    private Long organizador;
    private Long arbitro;
    private Long torneo;
    /** El primer partido de la primera ronda y los usuarios de cada lado. */
    private Long partido;
    private Long local;
    private Long visitante;

    @BeforeEach
    void enCurso() {
        organizador = escenario.usuario("org_resultado", "ORGANIZADOR").getId();
        arbitro = escenario.usuario("juez_resultado", "ARBITRO").getId();
        torneo = escenario.individualEnCurso(organizador, arbitro, "Copa Ajedrez", "jugador_resultado_", 4);

        partido = escenario.partido(torneo, 1, 1);
        local = escenario.jugador(partido, "LOCAL");
        visitante = escenario.jugador(partido, "VISITANTE");
    }

    // --- criterios de aceptación ----------------------------------------------

    @Test
    void unResultadoValidoDejaElPartidoPendienteDeConfirmacionSinEvidencia() {
        PartidoDetalle cargado = resultadoService.cargar(visitante, partido, resultado(2, 1));

        assertThat(cargado.estado()).isEqualTo(EstadoPartido.RESULTADO_CARGADO);
        assertThat(cargado.cargadoPor()).isEqualTo(Lado.VISITANTE);
        assertThat(cargado.miLado()).isEqualTo(Lado.VISITANTE);
        assertThat(cargado.local().puntaje()).isEqualTo(2);
        assertThat(cargado.local().ganador()).isTrue();
        assertThat(cargado.visitante().ganador()).isFalse();
        assertThat(Duration.between(cargado.resultadoCargadoEn(), cargado.objecionVenceEn()))
                .isEqualTo(Duration.ofMinutes(15));
        assertThat(cargado.resultadoCargadoEn()).isCloseTo(Instant.now(), within(1, ChronoUnit.MINUTES));
        entityManager.flush();
        assertThat(jdbc.queryForMap("""
                SELECT detalle ->> 'resultado' AS resultado, detalle ->> 'lado' AS lado FROM auditoria
                WHERE accion = 'MODIFICACION' AND entidad = 'PARTIDO' AND entidad_id = ?""",
                String.valueOf(partido))).isEqualTo(Map.of("resultado", "CARGADO", "lado", "VISITANTE"));
        assertThat(evidenciaService.listar(local, partido)).isEmpty();
        assertThat(eventos.stream(ResultadoCargado.class)).containsExactly(new ResultadoCargado(torneo, partido));
    }

    @Test
    void unaEvidenciaValidaQuedaAsociadaAlLadoDeQuienLaSubio() {
        resultadoService.cargar(local, partido, resultado(3, 1));
        byte[] video = foto(new byte[] {0, 0, 0, 0x18, 'f', 't', 'y', 'p', 'm', 'p', '4', '2'}, 10 * 1024 * 1024);

        EvidenciaDetalle foto = evidenciaService.subir(local, partido, JPG, URL);
        evidenciaService.subir(local, partido, video, URL);

        assertThat(foto.url()).isEqualTo(URL + "/" + foto.id() + "/archivo");
        assertThat(foto.hash()).hasSize(64);
        assertThat(evidenciaService.listar(visitante, partido))
                .extracting(EvidenciaDetalle::lado, EvidenciaDetalle::tipoContenido)
                .containsExactly(tuple(Lado.LOCAL, "image/jpeg"),
                        tuple(Lado.LOCAL, "video/mp4"));
        assertThat(evidenciaService.archivo(arbitro, partido, foto.id()).contenido()).isEqualTo(JPG);
    }

    // --- penales --------------------------------------------------------------

    @Test
    void unEmpateSeDefinePorPenalesYSinEmpateNoHayPenales() {
        assertThatThrownBy(() -> resultadoService.cargar(local, partido, resultado(1, 1)))
                .satisfies(e -> assertThat(campos(e)).containsExactly("penalesLocal", "penalesVisitante"));
        assertThatThrownBy(() -> resultadoService.cargar(local, partido, new ResultadoRequest(1, 1, 4, 4)))
                .satisfies(e -> assertThat(campos(e)).containsExactly("penalesVisitante"));
        assertThatThrownBy(() -> resultadoService.cargar(local, partido, new ResultadoRequest(2, 1, 4, null)))
                .satisfies(e -> assertThat(campos(e)).containsExactly("penalesLocal"));

        PartidoDetalle cargado = resultadoService.cargar(local, partido, new ResultadoRequest(1, 1, 3, 4));
        assertThat(cargado.visitante().ganador()).isTrue();
        assertThat(cargado.visitante().penales()).isEqualTo(4);
    }

    // --- próximo cruce y acceso ---------------------------------------------

    @Test
    void miProximoEsElPrimeroSinCerrarYSinJugarNoHay() {
        assertThat(partidoService.miProximo(local, torneo)).get()
                .extracting(PartidoDetalle::id, PartidoDetalle::nombreRonda, PartidoDetalle::miLado)
                .containsExactly(partido, "Semifinal", Lado.LOCAL);
        assertThat(partidoService.miProximo(organizador, torneo)).isEmpty();

        jdbc.update("UPDATE partido SET estado = 'CONFIRMADO' WHERE id = ?", partido);
        entityManager.clear();
        assertThat(partidoService.miProximo(local, torneo)).isEmpty();
    }

    // --- aceptar y avanzar (PICA-242) ------------------------------------------

    @Test
    void elRivalLoAceptaYElGanadorPasaALaRondaSiguiente() {
        Long ganador = inscripcionDe(partido, "VISITANTE");
        resultadoService.cargar(local, partido, resultado(0, 2));

        PartidoDetalle aceptado = resultadoService.aceptar(visitante, partido);

        assertThat(aceptado.estado()).isEqualTo(EstadoPartido.CONFIRMADO);
        entityManager.flush();
        assertThat(jdbc.queryForMap("""
                SELECT j.inscripcion_id, j.lado FROM juega j JOIN partido p ON p.id = j.partido_id
                WHERE p.torneo_id = ? AND p.ronda = 2 AND p.posicion = 1""", torneo))
                .isEqualTo(Map.of("inscripcion_id", ganador, "lado", "LOCAL"));
        assertThat(eventos.stream(ResultadoConfirmado.class))
                .containsExactly(new ResultadoConfirmado(torneo, partido, ganador, false));
        assertThat(partidoService.miProximo(visitante, torneo)).get()
                .extracting(PartidoDetalle::nombreRonda).isEqualTo("Final");
        assertThat(partidoService.miProximo(local, torneo)).isEmpty();
    }

    @Test
    void alVencerElPlazoSeConfirmaSoloYAntesNo() {
        resultadoService.cargar(local, partido, resultado(2, 0));
        entityManager.flush();
        assertThat(confirmacionAutomatica.confirmarVencidos()).isZero();

        jdbc.update("UPDATE partido SET objecion_vence_en = now() - interval '1 second' WHERE id = ?", partido);
        entityManager.clear();

        assertThat(confirmacionAutomatica.confirmarVencidos()).isEqualTo(1);
        entityManager.flush();
        assertThat(jdbc.queryForObject("SELECT estado FROM partido WHERE id = ?", String.class, partido))
                .isEqualTo("CONFIRMADO");
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM auditoria WHERE entidad = 'PARTIDO' AND entidad_id = ? AND usuario_id IS NULL
                  AND detalle ->> 'resultado' = 'CONFIRMADO_POR_PLAZO'""", Integer.class, String.valueOf(partido)))
                .isEqualTo(1);
        assertThat(eventos.stream(ResultadoConfirmado.class)).hasSize(1);
    }

    @Test
    void alConfirmarseLaFinalElTorneoTerminaConLasPosiciones() {
        Long otraSemi = jdbc.queryForObject(
                "SELECT id FROM partido WHERE torneo_id = ? AND ronda = 1 AND posicion = 2", Long.class, torneo);
        Long campeon = inscripcionDe(partido, "LOCAL");
        Long finalista = inscripcionDe(otraSemi, "VISITANTE");
        jugar(partido, 3, 1);
        jugar(otraSemi, 0, 1);
        Long finalId = jdbc.queryForObject("SELECT id FROM partido WHERE torneo_id = ? AND ronda = 2", Long.class,
                torneo);

        jugar(finalId, 2, 1);

        assertThat(jdbc.queryForObject("SELECT estado FROM torneo WHERE id = ?", String.class, torneo))
                .isEqualTo("FINALIZADO");
        assertThat(jdbc.queryForList("SELECT posicion FROM inscripcion WHERE torneo_id = ? ORDER BY posicion",
                Integer.class, torneo)).containsExactly(1, 2, 3, 3);
        assertThat(jdbc.queryForObject("SELECT posicion FROM inscripcion WHERE id = ?", Integer.class, campeon))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT posicion FROM inscripcion WHERE id = ?", Integer.class, finalista))
                .isEqualTo(2);
        assertThat(eventos.stream(ResultadoConfirmado.class).toList()).last()
                .isEqualTo(new ResultadoConfirmado(torneo, finalId, campeon, true));
    }

    // --- objetar (PICA-244) ---------------------------------------------------

    @Test
    void sinEvidenciaPropiaNoSeObjetaYElResultadoSigueLasReglasDeLaCarga() {
        resultadoService.cargar(local, partido, resultado(2, 0));
        evidenciaService.subir(local, partido, JPG, URL);

        assertThatThrownBy(() -> resultadoService.objetar(visitante, partido, objecion(1, 1, null, null)))
                .satisfies(e -> assertThat(campos(e))
                        .containsExactly("penalesLocal", "penalesVisitante", "evidencia"));
    }

    @Test
    void noSeObjetaConElMismoResultadoQueSeCargo() {
        resultadoService.cargar(local, partido, new ResultadoRequest(1, 1, 4, 2));
        evidenciaService.subir(visitante, partido, JPG, URL);

        assertThatThrownBy(() -> resultadoService.objetar(visitante, partido, objecion(1, 1, 4, 2)))
                .extracting(e -> ((ApiException) e).getCodigo()).isEqualTo(CodigoError.OBJECION_MISMO_RESULTADO);
        assertThat(resultadoService.objetar(visitante, partido, objecion(1, 1, 2, 4)).estado())
                .isEqualTo(EstadoPartido.OBJETADO);
    }

    @Test
    void conMotivoYEvidenciaElPartidoQuedaObjetadoYNoAvanza() {
        resultadoService.cargar(local, partido, resultado(2, 0));
        evidenciaService.subir(visitante, partido, JPG, URL);

        PartidoDetalle objetado = resultadoService.objetar(visitante, partido, objecion(1, 1, 4, 2));

        assertThat(objetado.estado()).isEqualTo(EstadoPartido.OBJETADO);
        assertThat(objetado.objecion()).extracting(ObjecionDetalle::lado, ObjecionDetalle::motivo,
                        ObjecionDetalle::puntajeLocal, ObjecionDetalle::penalesLocal)
                .containsExactly(Lado.VISITANTE, "Terminó 1-1 y se definió por penales", 1, 4);
        assertThat(eventos.stream(ResultadoObjetado.class))
                .containsExactly(new ResultadoObjetado(torneo, partido));
        assertThat(partidoService.ver(local, partido).objecion().lado()).isEqualTo(Lado.VISITANTE);
        entityManager.flush();
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM auditoria WHERE entidad = 'PARTIDO' AND entidad_id = ?
                  AND detalle ->> 'resultado' = 'OBJETADO' AND detalle ->> 'lado' = 'VISITANTE'""",
                Integer.class, String.valueOf(partido))).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM juega WHERE partido_id IN (SELECT id FROM partido"
                + " WHERE torneo_id = ? AND ronda = 2)", Integer.class, torneo)).isZero();
    }

    // el aviso de la objeción (al organizador y a los árbitros) está en AvisoObjecionIntegracionTest (PICA-491)

    // --- laudo (PICA-248) -------------------------------------------------------

    @Test
    void elLaudoCitaUnaEvidenciaDelPartidoYSigueLasReglasDelMarcador() {
        objetado();
        Long otroPartido = jdbc.queryForObject(
                "SELECT id FROM partido WHERE torneo_id = ? AND ronda = 1 AND posicion = 2", Long.class, torneo);
        Long ajena = evidenciaService.subir(escenario.jugador(otroPartido, "LOCAL"), otroPartido, JPG, URL).id();

        assertThatThrownBy(() -> laudoService.laudar(organizador, partido,
                new LaudoRequest(1, 1, null, null, "Planilla", ajena)))
                .satisfies(e -> assertThat(campos(e))
                        .containsExactly("penalesLocal", "penalesVisitante", "evidenciaId"));
    }

    @Test
    void unLaudoQueCorrigeDejaElResultadoOficialYAvanzaElGanador() {
        Long evidencia = objetado();
        escenario.habilitarArbitro(torneo);
        Long ganador = inscripcionDe(partido, "VISITANTE");

        PartidoDetalle laudado = laudoService.laudar(arbitro, partido, laudo(0, 1, evidencia));

        assertThat(laudado.estado()).isEqualTo(EstadoPartido.CORREGIDO);
        assertThat(laudado.visitante().ganador()).isTrue();
        assertThat(laudado.puedoResolver()).isFalse();
        String hashEvidencia = jdbc.queryForObject("SELECT hash FROM evidencia WHERE id = ?", String.class,
                evidencia);
        String sello = LaudoService.sello(partido, 0, 1, null, null, hashEvidencia, "La planilla dice 0-1");
        assertThat(laudado.objecion()).extracting(ObjecionDetalle::decision, ObjecionDetalle::justificacion,
                        ObjecionDetalle::resueltaPor, ObjecionDetalle::evidenciaId, ObjecionDetalle::laudoHash)
                .containsExactly(Decision.CORREGIDO, "La planilla dice 0-1", "juez_resultado Test", evidencia, sello);
        entityManager.flush();
        assertThat(jdbc.queryForMap("""
                SELECT usuario_id, detalle ->> 'evidenciaId' AS evidencia, detalle ->> 'evidenciaHash' AS hash,
                       detalle ->> 'laudoHash' AS sello, creado_en IS NOT NULL AS con_fecha
                FROM auditoria WHERE accion = 'LAUDO' AND entidad = 'PARTIDO' AND entidad_id = ?""",
                String.valueOf(partido))).isEqualTo(Map.of("usuario_id", arbitro, "evidencia",
                String.valueOf(evidencia), "hash", hashEvidencia, "sello", sello, "con_fecha", true));
        assertThat(jdbc.queryForObject("""
                SELECT j.inscripcion_id FROM juega j JOIN partido p ON p.id = j.partido_id
                WHERE p.torneo_id = ? AND p.ronda = 2""", Long.class, torneo)).isEqualTo(ganador);
        assertThat(eventos.stream(ResultadoConfirmado.class))
                .containsExactly(new ResultadoConfirmado(torneo, partido, ganador, false));
    }

    @Test
    void unLaudoQueMantieneElResultadoCargadoLoDejaConfirmado() {
        Long evidencia = objetado();
        assertThat(partidoService.ver(organizador, partido).puedoResolver()).isTrue();
        assertThat(partidoService.ver(local, partido).puedoResolver()).isFalse();

        PartidoDetalle laudado = laudoService.laudar(organizador, partido, laudo(2, 0, evidencia));

        assertThat(laudado.estado()).isEqualTo(EstadoPartido.CONFIRMADO);
        assertThat(laudado.objecion().decision()).isEqualTo(Decision.CONFIRMADO);
        assertThat(laudado.local().ganador()).isTrue();
    }

    // --- helpers --------------------------------------------------------------

    /** El local carga 2-0 y el visitante lo objeta con una foto: devuelve la foto. */
    private Long objetado() {
        resultadoService.cargar(local, partido, resultado(2, 0));
        Long evidencia = evidenciaService.subir(visitante, partido, JPG, URL).id();
        resultadoService.objetar(visitante, partido, objecion(0, 1, null, null));
        entityManager.flush();
        return evidencia;
    }

    private static LaudoRequest laudo(int local, int visitante, Long evidenciaId) {
        return new LaudoRequest(local, visitante, null, null, "  La planilla dice 0-1 ", evidenciaId);
    }

    /** Carga el resultado desde el local y lo acepta el visitante. */
    private void jugar(Long partidoId, int golesLocal, int golesVisitante) {
        resultadoService.cargar(escenario.jugador(partidoId, "LOCAL"), partidoId,
                resultado(golesLocal, golesVisitante));
        resultadoService.aceptar(escenario.jugador(partidoId, "VISITANTE"), partidoId);
        entityManager.flush();
    }

    private Long inscripcionDe(Long partidoId, String lado) {
        return jdbc.queryForObject("SELECT inscripcion_id FROM juega WHERE partido_id = ? AND lado = ?", Long.class,
                partidoId, lado);
    }

    private static ResultadoRequest resultado(int local, int visitante) {
        return new ResultadoRequest(local, visitante, null, null);
    }

    private static ObjecionRequest objecion(int local, int visitante, Integer penalesLocal, Integer penalesVisitante) {
        return new ObjecionRequest("Terminó 1-1 y se definió por penales", local, visitante, penalesLocal,
                penalesVisitante);
    }

    /** La firma y después ceros hasta el tamaño pedido. */
    private static byte[] foto(byte[] firma, int tamanio) {
        return Arrays.copyOf(firma, tamanio);
    }

    @SuppressWarnings("unchecked")
    private static List<ErrorCampo> errores(Throwable e) {
        return (List<ErrorCampo>) ((ApiException) e).getPropiedades().get("errores");
    }

    private static List<String> campos(Throwable e) {
        return errores(e).stream().map(ErrorCampo::campo).toList();
    }
}
