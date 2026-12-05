package com.hydra.pica.plataforma_pica.partido.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import com.hydra.pica.plataforma_pica.TestcontainersConfiguration;
import com.hydra.pica.plataforma_pica.partido.dto.PartidoPronostico;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

/**
 * Como {@link ListadoPronosticosIntegracionTest}, con la fase de grupos (CR-02): el nombre de la ronda sale del grupo y
 * el grupo no se pide de a uno (PICA-552).
 */
@SpringBootTest(properties = "spring.jpa.properties.hibernate.generate_statistics=true")
@ActiveProfiles("dev")
@Import(TestcontainersConfiguration.class)
@Transactional
class ListadoPronosticosGruposIntegracionTest extends TorneoConGruposBase {

    @Autowired private PronosticoService pronosticoService;

    @Test
    void losPartidosDeLosGruposSalenConSuNombreYUnaCantidadFijaDeConsultas() {
        inscribir(8);
        cerrar();
        bracketService.generar(organizador, torneo);
        entityManager.flush();
        entityManager.clear();

        Statistics estadisticas = entityManager.getEntityManagerFactory().unwrap(SessionFactory.class)
                .getStatistics();
        estadisticas.clear();

        List<PartidoPronostico> partidos = pronosticoService.listarPartidos(null, torneo, null);

        // los partidos con su grupo, las rondas y los lados: 12 de grupos más la llave
        assertThat(estadisticas.getPrepareStatementCount()).isLessThanOrEqualTo(3);
        assertThat(partidos).filteredOn(p -> p.nombreRonda().startsWith("Grupo")).hasSize(12)
                .extracting(PartidoPronostico::nombreRonda).contains("Grupo A · Fecha 1", "Grupo B · Fecha 3");
        assertThat(partidos).extracting(PartidoPronostico::nombreRonda).contains("Semifinal", "Final");
    }
}
