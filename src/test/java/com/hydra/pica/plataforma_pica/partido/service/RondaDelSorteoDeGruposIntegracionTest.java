package com.hydra.pica.plataforma_pica.partido.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doCallRealMethod;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import com.hydra.pica.plataforma_pica.TestcontainersConfiguration;
import com.hydra.pica.plataforma_pica.common.error.ApiException;
import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import com.hydra.pica.plataforma_pica.inscripcion.service.CierreInscripcion;
import com.hydra.pica.plataforma_pica.inscripcion.service.PagoInscripcionService;
import com.hydra.pica.plataforma_pica.partido.domain.SorteoGrupos;
import com.hydra.pica.plataforma_pica.partido.dto.SorteoGruposDetalle;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;
import com.hydra.pica.plataforma_pica.torneo.dto.ReprogramacionRequest;
import com.hydra.pica.plataforma_pica.torneo.service.ReprogramacionTorneoService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Transactional;

/**
 * La ronda de drand del sorteo de grupos (PICA-489) contra Postgres: es la de la fecha de cierre anunciada más 2
 * minutos, cierre quien cierre la inscripción, salvo que esa ronda ya haya salido; y al reprogramar sale de la fecha
 * nueva. drand está simulado como en {@link TorneoConGruposBase}: {@code ronda} es la real.
 */
@SpringBootTest
@ActiveProfiles("dev")
@Import(TestcontainersConfiguration.class)
@Transactional
class RondaDelSorteoDeGruposIntegracionTest extends TorneoConGruposBase {

    /** La fecha de cierre de la reprogramación. */
    private static final Instant NUEVO_CIERRE = Instant.now().plus(3, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS);

    @Autowired private SorteoGruposService sorteoGruposService;
    @Autowired private PagoInscripcionService pagoInscripcionService;
    @Autowired private ReprogramacionTorneoService reprogramacionService;

    // --- los tres cierres ---------------------------------------------------------------------------

    @Test
    void cerradaAManoAntesDeLaFechaLaRondaEsLaDeLaFechaDeCierreMasDosMinutos() {
        inscribir(8);

        cerrar();

        Torneo cerrado = torneo();
        long esperada = rondaAnunciada(cerrado);
        assertThat(esperada).isGreaterThan(drand.ronda(Instant.now()) + 100_000);
        assertThat(cerrado.getSemillaRonda()).isEqualTo(esperada);
        assertThat(cerrado.getCompromisoHash()).isEqualTo(SorteoGrupos.compromiso(cerrado.getListaHash(), esperada));
        assertThat(auditoriaDelCierre("semillaRonda")).isEqualTo(String.valueOf(esperada));
        assertThat(auditoriaDelCierre("motivo")).isEqualTo("MANUAL");
    }

    @Test
    void cerradaPorElCupoLaRondaEsLaDeLaFechaDeCierreMasDosMinutos() {
        inscribir(7);
        Long jugador = usuario("ultimo_del_cupo", "PARTICIPANTE").getId();
        cargarSaldo(jugador, "5000.00");
        Long inscripcion = jdbc.queryForObject("""
                INSERT INTO inscripcion (torneo_id, usuario_id, estado, reglamento_aceptado_en)
                VALUES (?, ?, 'PENDIENTE_PAGO', now()) RETURNING id""", Long.class, torneo, jugador);
        entityManager.clear();

        pagoInscripcionService.pagar(jugador, inscripcion);
        entityManager.flush();
        entityManager.clear();

        Torneo cerrado = torneo();
        assertThat(auditoriaDelCierre("motivo")).isEqualTo("CUPO");
        assertThat(cerrado.getSemillaRonda()).isEqualTo(rondaAnunciada(cerrado));
        assertThat(cerrado.getCompromisoHash())
                .isEqualTo(SorteoGrupos.compromiso(cerrado.getListaHash(), cerrado.getSemillaRonda()));
    }

    @Test
    void cerradaPorLaTareaDentroDelMargenLaRondaEsLaAnunciadaQueTodaviaNoSalio() {
        inscribir(8);
        cierreAnunciado("now() - interval '30 seconds'");

        assertThat(inscripcionTorneoService.cerrarSiVencio(torneo, Instant.now())).isTrue();
        entityManager.flush();
        entityManager.clear();

        Torneo cerrado = torneo();
        assertThat(auditoriaDelCierre("motivo")).isEqualTo("FECHA");
        assertThat(cerrado.getSemillaRonda()).isEqualTo(rondaAnunciada(cerrado))
                .isGreaterThan(drand.ronda(Instant.now()));
    }

    @Test
    void siLaTareaLlegaTardeLaRondaEsLaSiguienteAlCierre() {
        inscribir(8);
        cierreAnunciado("now() - interval '10 minutes'");
        long antes = drand.ronda(Instant.now());

        assertThat(inscripcionTorneoService.cerrarSiVencio(torneo, Instant.now())).isTrue();
        long despues = drand.ronda(Instant.now());
        entityManager.flush();
        entityManager.clear();

        Torneo cerrado = torneo();
        assertThat(rondaAnunciada(cerrado)).isLessThanOrEqualTo(antes);
        assertThat(cerrado.getSemillaRonda()).isBetween(antes + 1, despues + 1);
        assertThat(cerrado.getCompromisoHash())
                .isEqualTo(SorteoGrupos.compromiso(cerrado.getListaHash(), cerrado.getSemillaRonda()));
    }

    // --- el sorteo ----------------------------------------------------------------------------------

    @Test
    void hastaLaFechaDeCierreNoSeSorteaYElConflictoDiceDesdeCuando() {
        inscribir(8);
        cerrar();
        doCallRealMethod().when(drand).salio(anyLong());
        Torneo cerrado = torneo();
        Instant cierreMasMargen = cerrado.getCierreInscripcionEn().plus(SorteoGrupos.MARGEN_DEL_CIERRE);

        assertThatThrownBy(() -> bracketService.generar(organizador, torneo))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.SEMILLA_NO_DISPONIBLE);
                    Instant disponibleEn = (Instant) e.getPropiedades().get("disponibleEn");
                    assertThat(disponibleEn).isEqualTo(drand.salida(cerrado.getSemillaRonda()))
                            .isBetween(cierreMasMargen.minusSeconds(3), cierreMasMargen);
                });
    }

    @Test
    void conLaRondaYaSalidaSeSorteaConSuValor() {
        List<Long> inscriptos = inscribir(8);
        cerrar();
        Torneo cerrado = torneo();

        bracketService.generar(organizador, torneo);
        entityManager.flush();

        SorteoGruposDetalle sorteo = sorteoGruposService.ver(torneo);
        assertThat(sorteo.semillaRonda()).isEqualTo(rondaAnunciada(cerrado));
        assertThat(sorteo.semilla()).isEqualTo(valorDeLaRonda(rondaAnunciada(cerrado)));
        assertThat(sorteo.grupos().get(0).integrantes()).extracting(SorteoGruposDetalle.Integrante::inscripcionId)
                .containsExactlyElementsOf(SorteoGrupos.repartir(sorteo.semilla(), inscriptos, 2).get(0));
    }

    @Test
    void unTorneoCerradoAntesDelCambioSorteaConLaRondaQueTieneGuardada() {
        inscribir(8);
        cerrar();
        // como quedaron los cerrados con la regla anterior: la ronda siguiente al cierre
        long vieja = drand.ronda(Instant.now()) + 1;
        Torneo cerrado = torneo();
        jdbc.update("UPDATE torneo SET semilla_ronda = ?, compromiso_hash = ? WHERE id = ?", vieja,
                SorteoGrupos.compromiso(cerrado.getListaHash(), vieja), torneo);
        entityManager.clear();

        bracketService.generar(organizador, torneo);
        entityManager.flush();

        assertThat(sorteoGruposService.ver(torneo).semilla()).isEqualTo(valorDeLaRonda(vieja));
    }

    @Test
    void conElSorteoAnticipadoDeLaDemoEsLaSiguienteAlCierre() {
        inscribir(8);
        try {
            sorteoAnticipado(true);
            long antes = drand.ronda(Instant.now());

            cerrar();

            long despues = drand.ronda(Instant.now());
            Torneo cerrado = torneo();
            assertThat(cerrado.getSemillaRonda()).isBetween(antes + 1, despues + 1).isLessThan(rondaAnunciada(cerrado));
        } finally {
            sorteoAnticipado(false);
        }
    }

    // --- reprogramación (CR-01) ---------------------------------------------------------------------

    @Test
    void alReprogramarUnTorneoCerradoLaRondaSaleDeLaNuevaFechaDeCierre() {
        inscribir(8);
        cerrar();
        long anterior = torneo().getSemillaRonda();

        reprogramar();
        entityManager.flush();
        entityManager.clear();
        assertThat(torneo().getSemillaRonda()).isNull();
        assertThat(torneo().getCompromisoHash()).isNull();

        vencerElPlazo();

        Torneo cerrado = torneo();
        assertThat(cerrado.getEstado().name()).isEqualTo("INSCRIPCION_CERRADA");
        assertThat(cerrado.getCierreInscripcionEn()).isEqualTo(NUEVO_CIERRE);
        assertThat(cerrado.getSemillaRonda()).isEqualTo(rondaAnunciada(cerrado)).isNotEqualTo(anterior);
        assertThat(cerrado.getCompromisoHash())
                .isEqualTo(SorteoGrupos.compromiso(cerrado.getListaHash(), cerrado.getSemillaRonda()));
    }

    @Test
    void alReprogramarConLosGruposSorteadosSeVuelvenASortearConLaRondaDeLaNuevaFecha() {
        inscribir(8);
        cerrar();
        bracketService.generar(organizador, torneo);
        entityManager.flush();
        String semillaAnterior = sorteoGruposService.ver(torneo).semilla();

        reprogramar();
        entityManager.flush();
        entityManager.clear();
        assertThat(sorteoGruposService.ver(torneo).grupos()).isEmpty();
        vencerElPlazo();

        bracketService.generar(organizador, torneo);
        entityManager.flush();

        SorteoGruposDetalle sorteo = sorteoGruposService.ver(torneo);
        long nueva = drand.ronda(NUEVO_CIERRE.plus(SorteoGrupos.MARGEN_DEL_CIERRE));
        assertThat(sorteo.semillaRonda()).isEqualTo(nueva);
        assertThat(sorteo.semilla()).isEqualTo(valorDeLaRonda(nueva)).isNotEqualTo(semillaAnterior);
        assertThat(sorteo.grupos()).hasSize(2);
        assertThat(sorteo.compromisoHash()).isEqualTo(SorteoGrupos.compromiso(sorteo.listaHash(), nueva));
    }

    @Test
    void siAlguienRechazaLaNuevaFechaSeReabreYAlCerrarLaRondaEsLaDeLaNuevaFecha() {
        List<Long> inscriptos = inscribir(8);
        cerrar();
        reprogramar();
        entityManager.flush();
        // el que rechazó la nueva fecha se fue con el reintegro y liberó un lugar
        jdbc.update("UPDATE inscripcion SET estado = 'REINTEGRADA' WHERE id = ?", inscriptos.get(0));
        vencerElPlazo();
        assertThat(torneo().getEstado().name()).isEqualTo("INSCRIPCION_ABIERTA");
        assertThat(torneo().getSemillaRonda()).isNull();

        cerrar();

        Torneo cerrado = torneo();
        assertThat(cerrado.getSemillaRonda()).isEqualTo(drand.ronda(NUEVO_CIERRE.plus(SorteoGrupos.MARGEN_DEL_CIERRE)));
    }

    // --- ayudas -------------------------------------------------------------------------------------

    private Torneo torneo() {
        entityManager.clear();
        return torneoRepository.findById(torneo).orElseThrow();
    }

    private long rondaAnunciada(Torneo torneo) {
        return drand.ronda(torneo.getCierreInscripcionEn().plus(SorteoGrupos.MARGEN_DEL_CIERRE));
    }

    private String auditoriaDelCierre(String clave) {
        return jdbc.queryForObject("""
                SELECT detalle ->> ? FROM auditoria
                WHERE entidad = 'TORNEO' AND entidad_id = ? AND accion = 'CIERRE_INSCRIPCION'
                ORDER BY id DESC LIMIT 1""", String.class, clave, String.valueOf(torneo));
    }

    private void cierreAnunciado(String expresion) {
        jdbc.update("UPDATE torneo SET cierre_inscripcion_en = " + expresion + " WHERE id = ?", torneo);
        entityManager.clear();
    }

    private void cargarSaldo(Long usuario, String monto) {
        jdbc.update("INSERT INTO billetera (usuario_id) VALUES (?) ON CONFLICT (usuario_id) DO NOTHING", usuario);
        jdbc.update("""
                WITH b AS (UPDATE billetera SET saldo_disponible = saldo_disponible + ? WHERE usuario_id = ?
                           RETURNING id, saldo_disponible)
                INSERT INTO movimiento (billetera_id, tipo, monto, saldo_resultante, estado, referencia_externa)
                SELECT b.id, 'CARGA', ?, b.saldo_disponible, 'CONFIRMADO', 'prueba-carga-' || gen_random_uuid() FROM b
                """, new BigDecimal(monto), usuario, new BigDecimal(monto));
    }

    private void reprogramar() {
        Instant ahora = Instant.now();
        reprogramacionService.reprogramar(organizador, torneo, new ReprogramacionRequest(
                ahora.plus(Duration.ofDays(20)), ahora.plus(Duration.ofDays(21)), NUEVO_CIERRE,
                ahora.plus(Duration.ofDays(1)), "Se inundó la sede"));
    }

    /** Vence el plazo para rechazar y lo resuelve como la tarea programada. */
    private void vencerElPlazo() {
        entityManager.flush();
        jdbc.update("UPDATE reprogramacion SET rechazo_hasta = now() - interval '1 minute' WHERE torneo_id = ? "
                + "AND plazo_procesado_en IS NULL", torneo);
        entityManager.clear();
        assertThat(reprogramacionService.resolverPlazoSiVencio(torneo, Instant.now())).isTrue();
        entityManager.flush();
        entityManager.clear();
    }

    /** Prende y apaga {@code app.torneos.sorteo-anticipado} en el bean, como lo pone la config de la demo. */
    private void sorteoAnticipado(boolean valor) {
        CierreInscripcion bean = AopTestUtils.getTargetObject(cierreInscripcion);
        ReflectionTestUtils.setField(bean, "anticipado", valor);
    }
}
