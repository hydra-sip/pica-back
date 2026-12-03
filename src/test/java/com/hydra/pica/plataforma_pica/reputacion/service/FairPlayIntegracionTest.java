package com.hydra.pica.plataforma_pica.reputacion.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import java.util.List;
import com.hydra.pica.plataforma_pica.TestcontainersConfiguration;
import com.hydra.pica.plataforma_pica.inscripcion.dto.InscripcionDelTorneo;
import com.hydra.pica.plataforma_pica.partido.service.TorneoConGruposBase;
import com.hydra.pica.plataforma_pica.reputacion.domain.TipoEventoFairPlay;
import com.hydra.pica.plataforma_pica.reputacion.dto.FairPlayDetalle.Movimiento;
import com.hydra.pica.plataforma_pica.reputacion.dto.FairPlayDetalle;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

/**
 * Las pruebas de aceptación de HU-802 (T802-1, PICA-421) con los parámetros de V57: arranca en 100, un check-in suma 1
 * hasta 100, una ausencia resta 10 y una sanción 5, 15 o 30. Un torneo con grupos de 8 con los partidos armados.
 * Que se mueve solo con cada evento lo prueban los tests de los eventos (check-in, ausencia y sanción) y
 * {@code FairPlayAutomaticoTest}.
 */
@SpringBootTest
@ActiveProfiles("dev")
@Import(TestcontainersConfiguration.class)
@Transactional
class FairPlayIntegracionTest extends TorneoConGruposBase {

    @Autowired private FairPlayService fairPlayService;

    private List<Long> inscripciones;
    private Long inscripcion;
    private Long jugador;
    private Long partido;

    @BeforeEach
    void conPartidos() {
        inscripciones = inscribir(8);
        cerrar();
        bracketService.generar(organizador, torneo);
        entityManager.flush();
        entityManager.clear();
        inscripcion = inscripciones.getFirst();
        jugador = jdbc.queryForObject("SELECT usuario_id FROM inscripcion WHERE id = ?", Long.class, inscripcion);
        partido = jdbc.queryForObject("""
                SELECT p.id FROM partido p JOIN juega j ON j.partido_id = p.id
                WHERE p.torneo_id = ? AND j.inscripcion_id = ? ORDER BY p.id LIMIT 1""", Long.class, torneo, inscripcion);
    }

    @Test
    void unCheckinLoMantieneEnElMaximoYLoMejoraSiEstabaMasAbajo() {
        fairPlayService.registrarDeInscripcion(inscripcion, TipoEventoFairPlay.CHECKIN, torneo, partido);
        assertThat(fairPlayService.ver(jugador).valor()).isEqualTo(100);

        fairPlayService.registrarDeInscripcion(inscripcion, TipoEventoFairPlay.AUSENCIA, torneo, partido);
        fairPlayService.registrarDeInscripcion(inscripcion, TipoEventoFairPlay.CHECKIN, torneo, partido);
        entityManager.flush();
        entityManager.clear();

        FairPlayDetalle indice = fairPlayService.ver(jugador);
        assertThat(indice.valor()).isEqualTo(91);
        assertThat(indice.actualizadoEn()).isNotNull();
        assertThat(indice.historial())
                .extracting(Movimiento::tipo, Movimiento::delta, Movimiento::valorResultante, Movimiento::partidoId)
                .containsExactly(
                        tuple(TipoEventoFairPlay.CHECKIN, 1, 91, partido),
                        tuple(TipoEventoFairPlay.AUSENCIA, -10, 90, partido),
                        tuple(TipoEventoFairPlay.CHECKIN, 0, 100, partido));
        assertThat(indice.historial()).allSatisfy(m -> {
            assertThat(m.torneoId()).isEqualTo(torneo);
            assertThat(m.torneo()).isEqualTo("Copa con grupos");
        });
    }

    @Test
    void elOrganizadorVeElIndiceDeCadaInscripto() {
        fairPlayService.registrarDeInscripcion(inscripcion, TipoEventoFairPlay.AUSENCIA, torneo, partido);
        entityManager.flush();
        entityManager.clear();

        List<InscripcionDelTorneo> lista = inscripcionTorneoService
                .listar(organizador, torneo, null, PageRequest.of(0, 20)).getContent();

        assertThat(lista).hasSize(8);
        assertThat(lista).filteredOn(i -> i.id().equals(inscripcion))
                .extracting(InscripcionDelTorneo::fairPlay).containsExactly(90);
        assertThat(lista).filteredOn(i -> !i.id().equals(inscripcion))
                .extracting(InscripcionDelTorneo::fairPlay).containsOnly(100);
    }
}
