package com.hydra.pica.plataforma_pica.partido.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import java.util.List;

import com.hydra.pica.plataforma_pica.EscenarioTorneo;
import com.hydra.pica.plataforma_pica.TestcontainersConfiguration;
import com.hydra.pica.plataforma_pica.common.email.EmailService;
import com.hydra.pica.plataforma_pica.partido.dto.LadoBracket;
import com.hydra.pica.plataforma_pica.partido.dto.PartidoPronostico;
import jakarta.persistence.EntityManager;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;

/**
 * Los partidos para pronosticar (HU-306) contra Postgres: la cantidad de consultas no crece con los partidos ni con los
 * torneos (PICA-552). Con una por partido, 108 partidos tardaban 17 s en producción.
 */
@SpringBootTest(properties = "spring.jpa.properties.hibernate.generate_statistics=true")
@ActiveProfiles("dev")
@Import({TestcontainersConfiguration.class, EscenarioTorneo.class})
@Transactional
class ListadoPronosticosIntegracionTest {

    @Autowired private PronosticoService pronosticoService;
    @Autowired private EscenarioTorneo escenario;
    @Autowired private EntityManager entityManager;
    @MockitoBean private EmailService emailService;

    @Test
    void losPartidosDeTodosLosTorneosSalenConUnaCantidadFijaDeConsultas() {
        Long organizador = escenario.usuario("org_listado", "ORGANIZADOR").getId();
        Long arbitro = escenario.usuario("juez_listado", "ARBITRO").getId();
        Long uno = escenario.individualEnCurso(organizador, arbitro, "Copa Listado Uno", "jug_lu_", 4);
        escenario.individualEnCurso(organizador, arbitro, "Copa Listado Dos", "jug_ld_", 8);
        Long hincha = escenario.usuario("hincha_listado", "PARTICIPANTE").getId();
        entityManager.flush();
        entityManager.clear();

        Statistics estadisticas = entityManager.getEntityManagerFactory().unwrap(SessionFactory.class)
                .getStatistics();
        estadisticas.clear();

        List<PartidoPronostico> partidos = pronosticoService.listarPartidos(hincha, null, null);

        // los partidos, mis pronósticos, las rondas y los lados: no crece con los partidos (ni con los del seed)
        assertThat(estadisticas.getPrepareStatementCount()).isLessThanOrEqualTo(4);
        assertThat(partidos.stream().filter(p -> p.torneoId().equals(uno)).toList())
                .extracting(PartidoPronostico::ronda, PartidoPronostico::nombreRonda,
                        p -> p.local() == null ? null : p.local().nombre(),
                        p -> p.visitante() == null ? null : p.visitante().nombre())
                .containsExactly(
                        tuple(1, "Semifinal", nombre(uno, 1, 1, "LOCAL"), nombre(uno, 1, 1, "VISITANTE")),
                        tuple(1, "Semifinal", nombre(uno, 1, 2, "LOCAL"), nombre(uno, 1, 2, "VISITANTE")),
                        tuple(2, "Final", null, null));
        assertThat(partidos).filteredOn(p -> p.torneoId().equals(uno) && p.ronda() == 1)
                .extracting(PartidoPronostico::local).extracting(LadoBracket::inscripcionId).doesNotContainNull();
    }

    /** "{username} Test", como los arma el escenario. */
    private String nombre(Long torneo, int ronda, int posicion, String lado) {
        Long partido = escenario.partido(torneo, ronda, posicion);
        return entityManager.createNativeQuery("SELECT username FROM usuario WHERE id = :id")
                .setParameter("id", escenario.jugador(partido, lado)).getSingleResult() + " Test";
    }
}
