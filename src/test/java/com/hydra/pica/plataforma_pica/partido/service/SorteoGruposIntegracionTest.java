package com.hydra.pica.plataforma_pica.partido.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import com.hydra.pica.plataforma_pica.TestcontainersConfiguration;
import com.hydra.pica.plataforma_pica.partido.domain.SorteoGrupos;
import com.hydra.pica.plataforma_pica.partido.dto.SorteoGruposDetalle;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

/** El sorteo verificable de los grupos (CR-02-3, PICA-397) contra Postgres, con drand simulado. */
@SpringBootTest
@ActiveProfiles("dev")
@Import(TestcontainersConfiguration.class)
@Transactional
class SorteoGruposIntegracionTest extends TorneoConGruposBase {

    @Autowired private SorteoGruposService sorteoGruposService;

    @Test
    void conLaListaYLaSemillaSaleExactamenteElMismoReparto() {
        List<Long> inscriptos = inscribir(8);
        cerrar();

        bracketService.generar(organizador, torneo);
        entityManager.flush();
        SorteoGruposDetalle sorteo = sorteoGruposService.ver(torneo);

        assertThat(sorteo.semilla()).isEqualTo(valorDeLaRonda(sorteo.semillaRonda()));
        assertThat(sorteo.semillaFirma()).isEqualTo("firma-" + sorteo.semillaRonda());
        assertThat(sorteo.semillaUrl()).endsWith("/public/" + sorteo.semillaRonda());
        assertThat(sorteo.inscripciones()).containsExactlyElementsOf(inscriptos);
        List<List<Long>> esperado = SorteoGrupos.repartir(sorteo.semilla(), inscriptos, 2);
        assertThat(sorteo.grupos()).extracting(SorteoGruposDetalle.GrupoSorteado::letra).containsExactly("A", "B");
        assertThat(sorteo.grupos().get(0).integrantes()).extracting(SorteoGruposDetalle.Integrante::inscripcionId)
                .containsExactlyElementsOf(esperado.get(0));
        assertThat(sorteo.grupos().get(1).integrantes()).extracting(SorteoGruposDetalle.Integrante::inscripcionId)
                .containsExactlyElementsOf(esperado.get(1));
        assertThat(sorteo.compromisoHash()).isEqualTo(SorteoGrupos.compromiso(sorteo.listaHash(), sorteo.semillaRonda()));
        assertThat(jdbc.queryForObject("SELECT estado FROM torneo WHERE id = ?", String.class, torneo))
                .isEqualTo("EN_CURSO");
    }
}
