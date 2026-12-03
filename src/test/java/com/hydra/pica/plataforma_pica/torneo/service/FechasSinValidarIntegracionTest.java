package com.hydra.pica.plataforma_pica.torneo.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

import com.hydra.pica.plataforma_pica.EscenarioTorneo;
import com.hydra.pica.plataforma_pica.TestcontainersConfiguration;
import com.hydra.pica.plataforma_pica.torneo.domain.Modalidad;
import com.hydra.pica.plataforma_pica.torneo.domain.TipoParticipante;
import com.hydra.pica.plataforma_pica.torneo.dto.InformacionTorneoRequest;
import com.hydra.pica.plataforma_pica.torneo.dto.TorneoInformacion;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

/**
 * El ambiente de prueba con {@code app.torneos.sin-validar-fechas=true} (PICA-448), con el flag leído de la
 * configuración: se crea y edita un torneo con fechas pasadas y se programan partidos en cualquier fecha. Publicar,
 * reprogramar y el orden entre las fechas con el flag prendido están en TorneoServiceTest,
 * PublicacionTorneoServiceTest y ReprogramacionTorneoServiceTest. Cada test hace rollback al terminar.
 */
@SpringBootTest(properties = "app.torneos.sin-validar-fechas=true")
@ActiveProfiles("dev")
@Import({TestcontainersConfiguration.class, EscenarioTorneo.class})
@Transactional
class FechasSinValidarIntegracionTest {

    private static final Instant HACE_UN_DIA = Instant.now().minus(1, ChronoUnit.DAYS);
    private static final Instant HACE_UNA_SEMANA = Instant.now().minus(7, ChronoUnit.DAYS);
    private static final Instant EN_CINCO_DIAS = Instant.now().plus(5, ChronoUnit.DAYS);

    @Autowired private TorneoService torneoService;
    @Autowired private EscenarioTorneo escenario;

    private Long organizador;

    @BeforeEach
    void escenario() {
        organizador = escenario.usuario("org_sin_fechas", "ORGANIZADOR").getId();
    }

    @Test
    void seCreaYSeEditaUnTorneoConElInicioYElCierrePasados() {
        TorneoInformacion creado = torneoService.crear(organizador,
                informacion(HACE_UN_DIA, EN_CINCO_DIAS, HACE_UNA_SEMANA));

        assertThat(creado.fechaInicio()).isEqualTo(HACE_UN_DIA);
        assertThat(creado.cierreInscripcionEn()).isEqualTo(HACE_UNA_SEMANA);

        Instant otroInicio = HACE_UN_DIA.minus(1, ChronoUnit.HOURS);
        Instant otroCierre = HACE_UNA_SEMANA.minus(1, ChronoUnit.HOURS);
        TorneoInformacion editado = torneoService.actualizarInformacion(organizador, creado.id(),
                informacion(otroInicio, EN_CINCO_DIAS, otroCierre));

        assertThat(editado.fechaInicio()).isEqualTo(otroInicio);
        assertThat(editado.cierreInscripcionEn()).isEqualTo(otroCierre);
    }

    // --- ayudas -------------------------------------------------------------

    private static InformacionTorneoRequest informacion(Instant inicio, Instant fin, Instant cierre) {
        return new InformacionTorneoRequest("Torneo de prueba", "Fútbol 5", null, null, Modalidad.PRESENCIAL,
                TipoParticipante.EQUIPO, "Club Mercedes", List.of(), inicio, fin, cierre, "Reglas", 16, 2, 5, 10);
    }
}
