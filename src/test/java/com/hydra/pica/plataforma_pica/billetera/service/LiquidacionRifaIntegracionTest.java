package com.hydra.pica.plataforma_pica.billetera.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;

import com.hydra.pica.plataforma_pica.TestcontainersConfiguration;
import com.hydra.pica.plataforma_pica.billetera.dto.PanelFinanciero;
import com.hydra.pica.plataforma_pica.billetera.dto.RepartoLiquidacion;
import com.hydra.pica.plataforma_pica.billetera.service.LiquidacionRifaService.LiquidacionRifa;
import com.hydra.pica.plataforma_pica.common.error.ApiException;
import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import com.hydra.pica.plataforma_pica.inscripcion.dto.InscripcionEquipoRequest;
import com.hydra.pica.plataforma_pica.inscripcion.dto.RepartoIntegrante;
import com.hydra.pica.plataforma_pica.inscripcion.service.InscripcionService;
import com.hydra.pica.plataforma_pica.inscripcion.service.InvitacionInscripcionService;
import com.hydra.pica.plataforma_pica.inscripcion.service.PagoInscripcionService;
import com.hydra.pica.plataforma_pica.rifa.dto.PremioRifaRequest;
import com.hydra.pica.plataforma_pica.rifa.dto.RifaDetalle;
import com.hydra.pica.plataforma_pica.rifa.dto.RifaRequest;
import com.hydra.pica.plataforma_pica.rifa.repository.RifaRepository;
import com.hydra.pica.plataforma_pica.rifa.service.RifaService;
import com.hydra.pica.plataforma_pica.rifa.service.TicketService;
import com.hydra.pica.plataforma_pica.rifa.service.VentaRifaService;
import com.hydra.pica.plataforma_pica.torneo.dto.SolicitudCancelacion;
import com.hydra.pica.plataforma_pica.torneo.service.CancelacionTorneoService;
import com.hydra.pica.plataforma_pica.torneo.service.PozoTorneoService;
import com.hydra.pica.plataforma_pica.user.domain.EstadoGeneral;
import com.hydra.pica.plataforma_pica.user.domain.EstadoUsuario;
import com.hydra.pica.plataforma_pica.user.domain.Persona;
import com.hydra.pica.plataforma_pica.user.domain.Usuario;
import com.hydra.pica.plataforma_pica.user.repository.PersonaRepository;
import com.hydra.pica.plataforma_pica.user.repository.UsuarioRepository;
import jakarta.persistence.EntityManager;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

/**
 * La liquidación de la rifa (HU-606, PICA-330). La rifa vende a $500 más 10 % y premia 60 % al 1.º y 40 % al 2.º;
 * Ana compra el 1 y el 2 y Beto el 3 ($1500 vendidos, $150 de gastos). En el sorteo el 3 sale 1.º y el 1 sale 2.º. El
 * sorteo y el plazo se ponen a mano: sorteada hace 50 h, con el plazo de 48 h vencido. Cada test hace rollback.
 */
@SpringBootTest(properties = "app.cobro.modo=saldo")
@ActiveProfiles("dev")
@Import(TestcontainersConfiguration.class)
@Transactional
class LiquidacionRifaIntegracionTest {

    private static final Instant MANIANA = Instant.now().plus(1, ChronoUnit.DAYS);
    private static final Instant EN_UNA_SEMANA = Instant.now().plus(7, ChronoUnit.DAYS);

    @Autowired private LiquidacionRifaService liquidacionRifaService;
    @Autowired private LiquidacionService liquidacionService;
    @Autowired private PozoTorneoService pozoTorneoService;
    @Autowired private RepartoLiquidacionService repartoLiquidacionService;
    @Autowired private PanelFinancieroService panelFinancieroService;
    @Autowired private RifaService rifaService;
    @Autowired private VentaRifaService ventaRifaService;
    @Autowired private TicketService ticketService;
    @Autowired private InscripcionService inscripcionService;
    @Autowired private InvitacionInscripcionService invitaciones;
    @Autowired private PagoInscripcionService pagoInscripcionService;
    @Autowired private RifaRepository rifaRepository;
    @Autowired private UsuarioRepository usuarioRepository;
    @Autowired private PersonaRepository personaRepository;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private EntityManager entityManager;
    @Autowired private ControlDeBalance controlDeBalance;
    @Autowired private CancelacionTorneoService cancelacionTorneoService;

    /** Los usuarios del escenario: el control de balance mira sus billeteras. */
    private final List<Long> creados = new ArrayList<>();

    private Long organizador;
    private Long ana;
    private Long beto;
    private BigDecimal plataformaAntes;
    private long rifa;

    @BeforeEach
    void escenario() {
        organizador = usuario("org_liq_rifa");
        ana = usuario("ana_liq_rifa");
        beto = usuario("beto_liq_rifa");
        saldo(ana, "10000.00");
        saldo(beto, "10000.00");
        plataformaAntes = deLaPlataforma();
        rifa = rifaEnVenta(List.of(60, 40));
        comprar(ana, 1, 2);
        comprar(beto, 3);
    }

    /** RNF-CON-02: después de cada test, las billeteras y las custodias del escenario cierran contra sus movimientos. */
    @AfterEach
    void elBalanceCierra() {
        BalanceCero.assertCierra(controlDeBalance, jdbc, entityManager, creados);
    }

    // --- el reparto ---------------------------------------------------------------------------------

    @Test
    void cadaGanadorCobraSuPremioYLaRifaQuedaLiquidada() {
        sortear(3, 1);

        LiquidacionRifa liquidacion = liquidacionRifaService.liquidarRifa(rifa);

        assertThat(liquidacion.retenido()).isEqualByComparingTo("1650.00");
        assertThat(liquidacion.aportePendiente()).isFalse();
        assertBilletera(beto, "10350.00", "0.00");   // 10000 − 550 + 60 % de 1500
        assertBilletera(ana, "9500.00", "0.00");     // 10000 − 1100 + 40 % de 1500
        assertThat(deLaPlataforma().subtract(plataformaAntes)).isEqualByComparingTo("150.00");
        assertThat(rifaRepository.findById(rifa).orElseThrow().getEstado().name()).isEqualTo("LIQUIDADA");
        assertThat(jdbc.queryForObject("SELECT estado FROM custodia WHERE rifa_id = ?", String.class, rifa))
                .isEqualTo("LIBERADA");
    }

    @Test
    void cadaAcreditacionLlevaLaRifaYQuedaEnLaAuditoria() {
        sortear(3, 1);

        liquidacionRifaService.liquidarRifa(rifa);

        assertThat(jdbc.queryForList("""
                SELECT tipo || ':' || monto FROM movimiento WHERE rifa_id = ? ORDER BY referencia_externa
                """, String.class, rifa))
                .containsExactly("LIQUIDACION:150.00", "PREMIO:900.00", "PREMIO:600.00");
        assertThat(jdbc.queryForObject("SELECT descripcion FROM movimiento WHERE referencia_externa = ?",
                String.class, "liq-r" + rifa + "-premio-1")).isEqualTo("Premio del 1.º puesto en la rifa Rifa a liquidar");
        assertThat(jdbc.queryForList("""
                SELECT detalle->>'tipo' FROM auditoria
                WHERE accion = 'LIQUIDACION' AND entidad = 'RIFA' AND entidad_id = ?
                """, String.class, String.valueOf(rifa)))
                .containsExactlyInAnyOrder("LIQUIDACION_PREMIO", "LIQUIDACION_PREMIO", "LIQUIDACION_RIFA");
    }

    @Test
    void elTicketGanadorMuestraElPremioAcreditado() {
        sortear(3, 1);
        assertThat(ticketService.detalle(beto, ticketDe(beto)).premioAcreditado()).isNull();

        liquidacionRifaService.liquidarRifa(rifa);
        entityManager.flush();
        entityManager.clear();

        assertThat(ticketService.detalle(beto, ticketDe(beto)).premioAcreditado()).isEqualByComparingTo("900.00");
        assertThat(ticketService.detalle(ana, ticketDe(ana)).premioAcreditado()).isEqualByComparingTo("600.00");
    }

    // --- el aporte al pozo del torneo ---------------------------------------------------------------

    @Test
    void conElTorneoSinTerminarElAporteEsperaYLoPagaLaLiquidacionDelTorneo() {
        long torneo = torneoConDosJugadores();
        conTorneo(torneo);
        sortear(3, 1);

        LiquidacionRifa liquidacion = liquidacionRifaService.liquidarRifa(rifa);

        // 20 % de 1500 va al torneo y los premios se reparten los 1200 restantes: 720 y 480
        assertThat(liquidacion.aporteAlTorneo()).isEqualByComparingTo("300.00");
        assertThat(liquidacion.aportePendiente()).isTrue();
        // cobró su premio; lo que pagó sigue retenido mientras la custodia de la rifa guarda el aporte
        assertBilletera(beto, "10170.00", "550.00");   // 9450 + 60 % de 1200
        assertThat(jdbc.queryForObject("SELECT estado FROM custodia WHERE rifa_id = ?", String.class, rifa))
                .isEqualTo("RETENIDA");

        terminar(torneo);
        liquidacionService.liquidarTorneo(torneo);

        // el 1.º del torneo cobra el pozo (2000) y lo que aportó la rifa (300)
        assertBilletera(jugador1, "11200.00", "0.00");   // 10000 − 1100 + 2000 + 300
        assertBilletera(beto, "10170.00", "0.00");
        assertThat(jdbc.queryForObject("SELECT estado FROM custodia WHERE rifa_id = ?", String.class, rifa))
                .isEqualTo("LIBERADA");
        assertThat(jdbc.queryForMap("""
                SELECT tipo, torneo_id, rifa_id FROM movimiento WHERE referencia_externa LIKE ?
                """, "liq-r" + rifa + "-aporte-%"))
                .containsEntry("tipo", "PREMIO").containsEntry("torneo_id", torneo).containsEntry("rifa_id", rifa);
    }

    // PICA-545: el torneo se cancela con el aporte de la rifa esperando su liquidación, que ya no va a pasar. Vuelve a
    // los compradores en proporción a lo que pagó cada uno por números: Ana 1000 y Beto 500 de 1500, 200 y 100 de 300
    @Test
    void siElTorneoSeCancelaConElAporteEsperandoVuelveALosCompradores() {
        long torneo = torneoConDosJugadores();
        conTorneo(torneo);
        sortear(3, 1);
        liquidacionRifaService.liquidarRifa(rifa);
        entityManager.flush();
        entityManager.clear();

        cancelacionTorneoService.cancelar(organizador, torneo, new SolicitudCancelacion("Lluvia", List.of()));

        assertBilletera(beto, "10270.00", "0.00");   // 9450 + 720 de premio + 100 del aporte
        assertBilletera(ana, "9580.00", "0.00");     // 8900 + 480 de premio + 200 del aporte
        assertThat(jdbc.queryForObject("SELECT estado FROM custodia WHERE rifa_id = ?", String.class, rifa))
                .isEqualTo("LIBERADA");
        assertThat(jdbc.queryForList("""
                SELECT monto FROM movimiento WHERE tipo = 'REINTEGRO' AND referencia_externa LIKE ? ORDER BY monto
                """, BigDecimal.class, "reint-r" + rifa + "-b%-aporte"))
                .usingElementComparator(BigDecimal::compareTo)
                .containsExactly(new BigDecimal("100.00"), new BigDecimal("200.00"));
    }

    @Test
    void conElTorneoYaCanceladoElAporteVuelveALosCompradoresAlLiquidarLaRifa() {
        long torneo = torneoConDosJugadores();
        conTorneo(torneo);
        cancelacionTorneoService.cancelar(organizador, torneo, new SolicitudCancelacion("Lluvia", List.of()));
        entityManager.flush();
        entityManager.clear();
        sortear(3, 1);

        LiquidacionRifa liquidacion = liquidacionRifaService.liquidarRifa(rifa);

        assertThat(liquidacion.aportePendiente()).isFalse();
        assertBilletera(beto, "10270.00", "0.00");
        assertBilletera(ana, "9580.00", "0.00");
        assertThat(jdbc.queryForObject("SELECT estado FROM custodia WHERE rifa_id = ?", String.class, rifa))
                .isEqualTo("LIBERADA");
    }

    @Test
    void conElTorneoYaLiquidadoElAporteSePagaAlLiquidarLaRifa() {
        long torneo = torneoConDosJugadores();
        conTorneo(torneo);
        terminar(torneo);
        liquidacionService.liquidarTorneo(torneo);
        sortear(3, 1);

        LiquidacionRifa liquidacion = liquidacionRifaService.liquidarRifa(rifa);

        assertThat(liquidacion.aportePendiente()).isFalse();
        assertBilletera(jugador1, "11200.00", "0.00");
        assertThat(jdbc.queryForObject("SELECT estado FROM custodia WHERE rifa_id = ?", String.class, rifa))
                .isEqualTo("LIBERADA");
        // los dos repartos muestran el aporte: la rifa, a dónde fue; el torneo, de dónde vino
        entityManager.flush();
        entityManager.clear();
        RepartoLiquidacion deLaRifa = repartoLiquidacionService.deLaRifa(organizador, rifa);
        assertThat(deLaRifa.liquidado()).isTrue();
        assertThat(deLaRifa.total()).isEqualByComparingTo("1650.00");
        assertThat(deLaRifa.lineas()).extracting(l -> l.rol() + ":" + l.origen() + ":" + l.puesto() + ":"
                        + l.monto().toPlainString())
                .containsExactlyInAnyOrder("PREMIO:RIFA:1:720.00", "PREMIO:RIFA:2:480.00",
                        "PLATAFORMA:RIFA:null:150.00", "PREMIO:APORTE_RIFA:1:300.00");
        assertThat(repartoLiquidacionService.delTorneo(organizador, torneo).lineas())
                .extracting(l -> l.origen() + ":" + l.monto().toPlainString())
                .contains("TORNEO:2000.00", "APORTE_RIFA:300.00");
        // lo repartido entre la rifa y el torneo da lo que retenía la rifa
        assertThat(jdbc.queryForObject("SELECT sum(monto) FROM movimiento WHERE referencia_externa LIKE ?",
                BigDecimal.class, "liq-r" + rifa + "-%")).isEqualByComparingTo("1650.00");
    }

    @Test
    void elPanelDelTorneoLiquidadoSumaElAporteRecienCuandoSeLiquidaLaRifa() {
        long torneo = torneoConDosJugadores();
        conTorneo(torneo);
        terminar(torneo);
        liquidacionService.liquidarTorneo(torneo);
        sortear(3, 1);
        entityManager.flush();
        entityManager.clear();

        // el 1.º cobró el pozo; los 300 de la rifa todavía no se pagaron
        PanelFinanciero antes = panelFinancieroService.delTorneo(organizador, torneo);
        assertThat(antes.liquidado()).isTrue();
        assertThat(antes.comprometidoEnPremios()).isEqualByComparingTo("2000.00");
        assertThat(antes.aporteRifa()).isEqualByComparingTo("300.00");
        assertThat(antes.aporteRifaAcreditado()).isEqualByComparingTo("0");

        liquidacionRifaService.liquidarRifa(rifa);
        entityManager.flush();
        entityManager.clear();

        PanelFinanciero despues = panelFinancieroService.delTorneo(organizador, torneo);
        assertThat(despues.comprometidoEnPremios()).isEqualByComparingTo("2300.00");
        assertThat(despues.aporteRifa()).isEqualByComparingTo("300.00");
        assertThat(despues.aporteRifaAcreditado()).isEqualByComparingTo("300.00");
    }

    // --- el aporte al pozo, repartido entre los integrantes del equipo (CR-05) ----------------------

    @Test
    void conLaRifaLiquidadaAntesQueElTorneoElAporteSeRepartePorIntegranteAlLiquidarElTorneo() {
        long torneo = torneoDeEquipoConReparto();
        conTorneo(torneo);
        sortear(3, 1);
        liquidacionRifaService.liquidarRifa(rifa);
        finalizarTorneoDeEquipo(torneo);

        liquidacionService.liquidarTorneo(torneo);

        assertRepartoDelEquipo(torneo);
    }

    @Test
    void conLaRifaLiquidadaDespuesDelTorneoElAporteSeRepartePorIntegranteAlLiquidarLaRifa() {
        long torneo = torneoDeEquipoConReparto();
        conTorneo(torneo);
        finalizarTorneoDeEquipo(torneo);
        liquidacionService.liquidarTorneo(torneo);
        sortear(3, 1);

        liquidacionRifaService.liquidarRifa(rifa);

        assertRepartoDelEquipo(torneo);
    }

    // el pozo del torneo es 1000 y la rifa aporta 300: con 40/20/20/20 son 520, 260, 260 y 260
    private void assertRepartoDelEquipo(long torneo) {
        entityManager.flush();
        long inscripcion = jdbc.queryForObject("SELECT id FROM inscripcion WHERE torneo_id = ?", Long.class, torneo);
        String[] pct = {"40", "20", "20", "20"};
        String[] pozo = {"400.00", "200.00", "200.00", "200.00"};
        String[] aporte = {"120.00", "60.00", "60.00", "60.00"};
        for (int i = 0; i < 4; i++) {
            assertThat(jdbc.queryForObject("SELECT monto FROM movimiento WHERE referencia_externa = ?", BigDecimal.class,
                    "liq-t" + torneo + "-premio-" + inscripcion + "-u" + equipo[i])).isEqualByComparingTo(pozo[i]);
            Map<String, Object> movimiento = jdbc.queryForMap(
                    "SELECT monto, descripcion, tipo FROM movimiento WHERE referencia_externa = ?",
                    "liq-r" + rifa + "-aporte-premio-" + inscripcion + "-u" + equipo[i]);
            assertThat((BigDecimal) movimiento.get("monto")).isEqualByComparingTo(aporte[i]);
            assertThat(movimiento).containsEntry("tipo", "PREMIO")
                    .containsEntry("descripcion", "Tu parte (" + pct[i] + " %) de lo que aporta la rifa Rifa a liquidar"
                            + " al premio del 1.º puesto en Torneo con rifa, equipo Los de la Rifa");
        }
        // el aporte se repartió entero y la custodia de la rifa quedó liberada
        assertThat(jdbc.queryForObject("SELECT sum(monto) FROM movimiento WHERE referencia_externa LIKE ?",
                BigDecimal.class, "liq-r" + rifa + "-aporte-premio-%")).isEqualByComparingTo("300.00");
        assertThat(jdbc.queryForObject("SELECT estado FROM custodia WHERE rifa_id = ?", String.class, rifa))
                .isEqualTo("LIBERADA");
    }

    @Test
    void conDosRifasEnElTorneoElPozoSumaLosDosAportesYLaLiquidacionPagaAmbos() {
        long torneo = torneoConDosJugadores();
        conTorneo(torneo);
        BigDecimal pozoConUna = pozoTorneoService.calcularPozo(torneo);
        long primera = rifa;
        sortear(3, 1);
        liquidacionRifaService.liquidarRifa(primera);

        // CR-06: la segunda rifa del mismo torneo vende 1000 y aporta su 20 %
        rifa = rifaEnVenta(List.of(60, 40));
        comprar(ana, 5);
        comprar(beto, 6);
        conTorneo(torneo);
        assertThat(pozoTorneoService.calcularPozo(torneo))
                .isEqualByComparingTo(pozoConUna.add(new BigDecimal("200.00")));
        sortear(5, 6);
        assertThat(liquidacionRifaService.liquidarRifa(rifa).aportePendiente()).isTrue();

        terminar(torneo);
        liquidacionService.liquidarTorneo(torneo);

        // el 1.º del torneo cobra el pozo (2000) y lo que aportaron las dos rifas (300 y 200)
        assertBilletera(jugador1, "11400.00", "0.00");   // 10000 − 1100 + 2000 + 300 + 200
        assertThat(jdbc.queryForList("SELECT estado FROM custodia WHERE rifa_id IN (?, ?)", String.class, primera, rifa))
                .containsExactly("LIBERADA", "LIBERADA");
        entityManager.flush();
        entityManager.clear();
        assertThat(repartoLiquidacionService.delTorneo(organizador, torneo).lineas())
                .extracting(l -> l.origen() + ":" + l.monto().toPlainString())
                .contains("TORNEO:2000.00", "APORTE_RIFA:300.00", "APORTE_RIFA:200.00");
    }

    // --- una sola vez y solo terminada --------------------------------------------------------------

    @Test
    void unReintentoNoPagaDosVeces() {
        sortear(3, 1);
        liquidacionRifaService.liquidarRifa(rifa);
        entityManager.flush();

        assertError(() -> liquidacionRifaService.liquidarRifa(rifa), CodigoError.CUSTODIA_LIBERADA);
        assertBilletera(beto, "10350.00", "0.00");
    }

    @Test
    void conElPlazoDeReclamoAbiertoNoSeLiquida() {
        sortear(3, 1);
        jdbc.update("UPDATE rifa SET sorteada_en = now() - interval '1 hour' WHERE id = ?", rifa);
        entityManager.clear();

        assertError(() -> liquidacionRifaService.liquidarRifa(rifa), CodigoError.FONDOS_EN_CUSTODIA);
        assertThat(paraLiquidar()).doesNotContain(rifa);
    }

    @Test
    void enRevisionNoSeLiquida() {
        sortear(3, 1);
        jdbc.update("UPDATE rifa SET estado = 'EN_REVISION' WHERE id = ?", rifa);
        entityManager.clear();

        assertError(() -> liquidacionRifaService.liquidarRifa(rifa), CodigoError.FONDOS_EN_CUSTODIA);
        assertThat(paraLiquidar()).doesNotContain(rifa);
        assertBilletera(beto, "9450.00", "550.00");
    }

    @Test
    void conUnReclamoPendienteNoSeLiquida() {
        sortear(3, 1);
        jdbc.update("INSERT INTO reclamo_rifa (rifa_id, usuario_id, motivo, estado) VALUES (?, ?, 'No me cierra', 'PENDIENTE')",
                rifa, ana);

        assertError(() -> liquidacionRifaService.liquidarRifa(rifa), CodigoError.FONDOS_EN_CUSTODIA);
        assertThat(paraLiquidar()).doesNotContain(rifa);
    }

    @Test
    void enVentaNoSeLiquida() {
        assertThatThrownBy(() -> liquidacionRifaService.liquidarRifa(rifa))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.FONDOS_EN_CUSTODIA);
                    assertThat(e.getMessage()).isEqualTo(
                            "La rifa debe estar sorteada y con el plazo de reclamo vencido para liberar la custodia");
                });
    }

    @Test
    void laRevisionEncuentraLasSorteadasConElPlazoVencido() {
        sortear(3, 1);

        assertThat(paraLiquidar()).contains(rifa);
    }

    // --- ayudas -------------------------------------------------------------------------------------

    private Long jugador1;

    /** Un torneo de $1000 más 10 % con dos jugadores que pagaron: el pozo es 2000 y va entero al 1.º. */
    private long torneoConDosJugadores() {
        long torneo = jdbc.queryForObject("""
                INSERT INTO torneo (organizador_id, nombre, reglamento_url, disciplina, formato, modalidad,
                                    tipo_participante, cupo_maximo, cupo_minimo, valor_inscripcion,
                                    pct_gastos_administrativos, cierre_inscripcion_en, fecha_inicio, estado)
                VALUES (?, 'Torneo con rifa', 'https://r', 'Ajedrez', 'ELIMINACION_DIRECTA', 'ONLINE', 'INDIVIDUAL',
                        8, 2, 1000, 10, now() + interval '1 day', now() + interval '7 days', 'INSCRIPCION_ABIERTA')
                RETURNING id
                """, Long.class, organizador);
        jdbc.update("INSERT INTO premio (torneo_id, puesto, pct) VALUES (?, 1, 100)", torneo);
        jugador1 = usuario("j1_liq_rifa");
        Long jugador2 = usuario("j2_liq_rifa");
        for (Long jugador : List.of(jugador1, jugador2)) {
            saldo(jugador, "10000.00");
            long inscripcion = jdbc.queryForObject("""
                    INSERT INTO inscripcion (torneo_id, usuario_id, estado, reglamento_aceptado_en)
                    VALUES (?, ?, 'PENDIENTE_PAGO', now()) RETURNING id
                    """, Long.class, torneo, jugador);
            pagoInscripcionService.pagar(jugador, inscripcion);
        }
        entityManager.flush();
        return torneo;
    }

    private Long[] equipo = new Long[4];

    /** Un torneo por equipos con un equipo de cuatro que pagó y repartió 40/20/20/20: el pozo es 1000 y va entero al 1.º. */
    private long torneoDeEquipoConReparto() {
        long torneo = jdbc.queryForObject("""
                INSERT INTO torneo (organizador_id, nombre, reglamento_url, disciplina, formato, modalidad,
                                    tipo_participante, tamanio_equipo, nomina_maxima, cupo_maximo, cupo_minimo,
                                    valor_inscripcion, pct_gastos_administrativos, cierre_inscripcion_en, fecha_inicio,
                                    estado)
                VALUES (?, 'Torneo con rifa', 'https://r', 'Futbol', 'ELIMINACION_DIRECTA', 'PRESENCIAL', 'EQUIPO', 2, 4,
                        8, 2, 1000, 10, now() + interval '1 day', now() + interval '7 days', 'INSCRIPCION_ABIERTA')
                RETURNING id
                """, Long.class, organizador);
        jdbc.update("INSERT INTO premio (torneo_id, puesto, pct) VALUES (?, 1, 100)", torneo);
        for (int i = 0; i < 4; i++) {
            equipo[i] = usuario("eq" + i + "_liq_rifa");
        }
        saldo(equipo[0], "10000.00");
        long inscripcion = inscripcionService.crear(equipo[0], torneo, new InscripcionEquipoRequest(null,
                "Los de la Rifa", List.of(equipo[1], equipo[2], equipo[3]))).id();
        for (int i = 1; i < 4; i++) {
            invitaciones.aceptar(equipo[i], inscripcion);
        }
        inscripcionService.confirmar(equipo[0], inscripcion, true);
        pagoInscripcionService.pagar(equipo[0], inscripcion);
        inscripcionService.cambiarReparto(equipo[0], inscripcion, List.of(
                new RepartoIntegrante(equipo[0], new BigDecimal("40")), new RepartoIntegrante(equipo[1], new BigDecimal("20")),
                new RepartoIntegrante(equipo[2], new BigDecimal("20")), new RepartoIntegrante(equipo[3], new BigDecimal("20"))));
        entityManager.flush();
        return torneo;
    }

    private void finalizarTorneoDeEquipo(long torneo) {
        entityManager.flush();
        jdbc.update("UPDATE inscripcion SET posicion = 1 WHERE torneo_id = ?", torneo);
        jdbc.update("UPDATE torneo SET estado = 'FINALIZADO' WHERE id = ?", torneo);
        entityManager.clear();
    }

    private void terminar(long torneo) {
        entityManager.flush(); // lo pendiente de la sesión (una liquidación anterior) no se pierde con el clear
        jdbc.update("""
                UPDATE inscripcion SET posicion = CASE WHEN usuario_id = ? THEN 1 ELSE 2 END WHERE torneo_id = ?
                """, jugador1, torneo);
        jdbc.update("UPDATE torneo SET estado = 'FINALIZADO' WHERE id = ?", torneo);
        entityManager.clear();
    }

    /** La rifa pasa a aportar 20 % al torneo: los premios quedan en 80 % (48 y 32). */
    private void conTorneo(long torneo) {
        entityManager.flush(); // lo pendiente de la sesión (una liquidación anterior) no se pierde con el clear
        jdbc.update("UPDATE rifa SET torneo_id = ?, pct_destinado_torneo = 20 WHERE id = ?", torneo, rifa);
        jdbc.update("UPDATE premio_rifa SET pct = CASE puesto WHEN 1 THEN 48 ELSE 32 END WHERE rifa_id = ?", rifa);
        entityManager.clear();
    }

    /** El resultado del sorteo, hace 50 h: el número de cada puesto (null si no hubo ganador). */
    private void sortear(Integer primero, Integer segundo) {
        entityManager.flush(); // lo pendiente de la sesión (una liquidación anterior) no se pierde con el clear
        jdbc.update("UPDATE premio_rifa SET numero_ganador = ? WHERE rifa_id = ? AND puesto = 1", primero, rifa);
        jdbc.update("UPDATE premio_rifa SET numero_ganador = ? WHERE rifa_id = ? AND puesto = 2", segundo, rifa);
        jdbc.update("""
                UPDATE rifa SET estado = 'SORTEADA', venta_desde = now() - interval '10 days',
                                venta_hasta = now() - interval '5 days', sorteada_en = now() - interval '50 hours'
                WHERE id = ?
                """, rifa);
        entityManager.clear();
    }

    private List<Long> paraLiquidar() {
        return rifaRepository.paraLiquidar(Instant.now().minus(48, ChronoUnit.HOURS));
    }

    private long rifaEnVenta(List<Integer> pcts) {
        RifaDetalle creada = rifaService.crear(organizador, new RifaRequest("Rifa a liquidar", null, 1, 100,
                new BigDecimal("500"), MANIANA, EN_UNA_SEMANA, EN_UNA_SEMANA.plus(1, ChronoUnit.DAYS), null, null));
        rifaService.reemplazarPremios(organizador, creada.id(), pcts.stream()
                .map(pct -> new PremioRifaRequest(BigDecimal.valueOf(pct), null)).toList());
        rifaService.publicar(organizador, creada.id());
        jdbc.update("UPDATE rifa SET venta_desde = now() - interval '1 hour' WHERE id = ?", creada.id());
        entityManager.clear();
        return creada.id();
    }

    private void comprar(Long comprador, Integer... numeros) {
        ventaRifaService.reservar(comprador, rifa, List.of(numeros));
        ventaRifaService.comprar(comprador, rifa, List.of(numeros), "liq-rifa-" + rifa + "-" + comprador);
        entityManager.flush();
    }

    private long ticketDe(Long comprador) {
        return jdbc.queryForObject("SELECT id FROM ticket WHERE comprador_id = ? AND rifa_id = ?", Long.class,
                comprador, rifa);
    }

    private static void assertError(ThrowingCallable accion, CodigoError codigo) {
        assertThatThrownBy(accion).isInstanceOfSatisfying(ApiException.class, e -> {
            assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
            assertThat(e.getCodigo()).isEqualTo(codigo);
        });
    }

    /** Le carga esa plata, con su movimiento de carga para que el balance cierre. */
    private void saldo(Long usuario, String monto) {
        BalanceCero.cargar(jdbc, usuario, monto);
        entityManager.clear();
    }

    private BigDecimal deLaPlataforma() {
        entityManager.flush();
        return jdbc.queryForObject("SELECT saldo_disponible FROM billetera WHERE usuario_id IS NULL", BigDecimal.class);
    }

    private void assertBilletera(Long usuario, String disponible, String retenido) {
        entityManager.flush();
        Map<String, Object> billetera = jdbc.queryForMap(
                "SELECT saldo_disponible, saldo_retenido FROM billetera WHERE usuario_id = ?", usuario);
        assertThat((BigDecimal) billetera.get("saldo_disponible")).isEqualByComparingTo(disponible);
        assertThat((BigDecimal) billetera.get("saldo_retenido")).isEqualByComparingTo(retenido);
    }

    private Long usuario(String nombre) {
        Persona persona = new Persona();
        persona.setNombres(nombre);
        persona.setApellidos("Test");
        persona.setEstado(EstadoGeneral.ACTIVO);
        persona = personaRepository.save(persona);

        Usuario usuario = new Usuario();
        usuario.setUsername(nombre);
        usuario.setEmail(nombre + "@example.com");
        usuario.setEstado(EstadoUsuario.ACTIVO);
        usuario.setEmailVerificado(true);
        usuario.setPersona(persona);
        Long id = usuarioRepository.save(usuario).getId();
        creados.add(id);
        return id;
    }
}
