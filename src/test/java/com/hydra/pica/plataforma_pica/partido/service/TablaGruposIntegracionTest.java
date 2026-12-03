package com.hydra.pica.plataforma_pica.partido.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import com.hydra.pica.plataforma_pica.TestcontainersConfiguration;
import com.hydra.pica.plataforma_pica.common.email.EmailService;
import com.hydra.pica.plataforma_pica.partido.domain.Lado;
import com.hydra.pica.plataforma_pica.partido.domain.Partido;
import com.hydra.pica.plataforma_pica.partido.dto.GruposTorneo;
import com.hydra.pica.plataforma_pica.partido.dto.ResultadoRequest;
import com.hydra.pica.plataforma_pica.partido.repository.JuegaRepository;
import com.hydra.pica.plataforma_pica.partido.repository.PartidoRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;

/** La tabla de cada grupo (CR-02-5, PICA-399) con resultados cargados como en un torneo real. */
@SpringBootTest
@ActiveProfiles("dev")
@Import(TestcontainersConfiguration.class)
@Transactional
class TablaGruposIntegracionTest extends TorneoConGruposBase {

    @Autowired private TablaGruposService tablaGruposService;
    @Autowired private ResultadoService resultadoService;
    @Autowired private PartidoRepository partidoRepository;
    @Autowired private JuegaRepository juegaRepository;
    @MockitoBean private EmailService emailService;

    @BeforeEach
    void sorteado() {
        inscribir(8);
        cerrar();
        bracketService.generar(organizador, torneo);
        entityManager.flush();
        entityManager.clear();
    }

    @Test
    void conElGrupoJugadoLaTablaOrdenaYMarcaLosQuePasan() {
        // el local de cada partido gana 1-0, salvo uno que termina empatado
        List<Partido> grupoA = deGrupo("A");
        jugar(grupoA.getFirst(), 1, 1);
        grupoA.subList(1, grupoA.size()).forEach(p -> jugar(p, 1, 0));

        GruposTorneo.Grupo a = tablaGruposService.ver(torneo).grupos().getFirst();

        assertThat(a.terminado()).isTrue();
        assertThat(a.tabla()).extracting(GruposTorneo.Fila::jugados).containsOnly(3);
        assertThat(a.tabla().stream().mapToInt(GruposTorneo.Fila::puntos).sum()).isEqualTo(5 * 3 + 2);
        assertThat(a.tabla().stream().filter(GruposTorneo.Fila::clasifica)).hasSizeLessThanOrEqualTo(2);
        assertThat(a.tabla()).isSortedAccordingTo((x, y) -> Integer.compare(y.puntos(), x.puntos()));
        if (a.desempatesPendientes().isEmpty()) {
            assertThat(a.tabla().subList(0, 2)).extracting(GruposTorneo.Fila::clasifica).containsOnly(true);
        }
    }

    // --- helpers --------------------------------------------------------------

    private List<Partido> deGrupo(String letra) {
        return partidoRepository.deLosGrupos(torneo).stream()
                .filter(p -> p.getGrupo().getLetra().equals(letra))
                .toList();
    }

    /** Carga el resultado y el rival lo acepta. */
    private void jugar(Partido partido, int local, int visitante) {
        resultadoService.cargar(jugador(partido, Lado.LOCAL), partido.getId(),
                new ResultadoRequest(local, visitante, null, null));
        resultadoService.aceptar(jugador(partido, Lado.VISITANTE), partido.getId());
        entityManager.flush();
        entityManager.clear();
    }

    private Long jugador(Partido partido, Lado lado) {
        return juegaRepository.delPartido(partido.getId()).stream()
                .filter(j -> j.getLado() == lado)
                .findFirst().orElseThrow()
                .getInscripcion().getUsuario().getId();
    }
}
