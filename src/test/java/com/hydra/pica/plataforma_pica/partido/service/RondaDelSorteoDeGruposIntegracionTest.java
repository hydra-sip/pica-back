package com.hydra.pica.plataforma_pica.partido.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import com.hydra.pica.plataforma_pica.TestcontainersConfiguration;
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
import org.springframework.transaction.annotation.Transactional;

/**
 * La ronda de drand del sorteo de grupos (PICA-489) contra Postgres: queda guardada y auditada al cerrar la
 * inscripción, y al reprogramar sale de la fecha nueva. Qué ronda toca según quién y cuándo cierra está en
 * {@code CierreInscripcionRondaTest}. drand está simulado como en {@link TorneoConGruposBase}: {@code ronda} es la
 * real.
 */
@SpringBootTest
@ActiveProfiles("dev")
@Import(TestcontainersConfiguration.class)
@Transactional
class RondaDelSorteoDeGruposIntegracionTest extends TorneoConGruposBase {

    /** La fecha de cierre de la reprogramación. */
    private static final Instant NUEVO_CIERRE = Instant.now().plus(3, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS);

    @Autowired private SorteoGruposService sorteoGruposService;
    @Autowired private ReprogramacionTorneoService reprogramacionService;

    // --- el cierre ---------------------------------------------------------------------------------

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

    // --- reprogramación (CR-01) ---------------------------------------------------------------------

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
        assertThat(torneo().getSemillaRonda()).isNull();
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
}
