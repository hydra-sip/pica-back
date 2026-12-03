package com.hydra.pica.plataforma_pica.partido.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import com.hydra.pica.plataforma_pica.common.error.ErrorCampo;
import com.hydra.pica.plataforma_pica.partido.domain.DefinicionEmpate;
import com.hydra.pica.plataforma_pica.partido.domain.FasePartido;
import com.hydra.pica.plataforma_pica.partido.domain.Partido;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** PICA-495: qué se puede cargar con un empate según la disciplina del torneo. */
class MarcadorSegunDisciplinaTest {

    @ParameterizedTest
    @CsvSource({
            "Fútbol 5, PENALES", "futbol 11, PENALES", "Futsal, PENALES",
            "Tenis, SIN_EMPATE", "Pádel, SIN_EMPATE", "Vóley, SIN_EMPATE", "Básquet 3x3, SIN_EMPATE",
            "Ajedrez, DESEMPATE", "eSports, DESEMPATE", "Truco, DESEMPATE", "'', DESEMPATE"})
    void laDefinicionSaleDeLaDisciplinaSinTildesNiMayusculas(String disciplina, DefinicionEmpate esperada) {
        assertThat(DefinicionEmpate.de(disciplina)).isEqualTo(esperada);
    }

    @Test
    void enTenisNoSePuedeEmpatarNiEnLaLlaveNiEnGrupos() {
        for (FasePartido fase : List.of(FasePartido.ELIMINACION, FasePartido.GRUPOS)) {
            assertThat(campos(errores("Tenis", fase, 1, 1, null, null))).containsExactly("puntajeVisitante");
            assertThat(errores("Tenis", fase, 2, 1, null, null)).isEmpty();
        }
        assertThat(errores("Tenis", FasePartido.ELIMINACION, 1, 1, 4, 2))
                .extracting(ErrorCampo::campo).containsExactly("puntajeVisitante", "penalesLocal", "penalesVisitante");
        assertThat(errores("Tenis", FasePartido.ELIMINACION, 1, 1, null, null).get(0).mensaje())
                .isEqualTo("En Tenis no hay empate: el resultado tiene que tener un ganador");
    }

    @Test
    void enAjedrezElEmpateDeLaLlaveSeDefinePorDesempate() {
        assertThat(errores("Ajedrez", FasePartido.ELIMINACION, 1, 1, null, null))
                .extracting(ErrorCampo::mensaje).containsOnly("Con empate, el partido se define por desempate");
        assertThat(errores("Ajedrez", FasePartido.ELIMINACION, 1, 1, 2, 1)).isEmpty();
        assertThat(errores("Ajedrez", FasePartido.ELIMINACION, 1, 1, 1, 1))
                .extracting(ErrorCampo::mensaje).containsExactly("El desempate tiene que definir un ganador");
        assertThat(errores("Ajedrez", FasePartido.GRUPOS, 1, 1, null, null)).isEmpty();
    }

    @Test
    void enFutbolElEmpateDeLaLlaveSeDefinePorPenales() {
        assertThat(errores("Fútbol 5", FasePartido.ELIMINACION, 2, 2, null, null))
                .extracting(ErrorCampo::mensaje).containsOnly("Con empate, el partido se define por penales");
        assertThat(errores("Fútbol 5", FasePartido.ELIMINACION, 2, 2, 4, 3)).isEmpty();
        assertThat(errores("Fútbol 5", FasePartido.ELIMINACION, 2, 1, 4, 3))
                .extracting(ErrorCampo::mensaje).containsOnly("Solo hay penales si el marcador termina empatado");
        assertThat(errores("Fútbol 5", FasePartido.GRUPOS, 2, 2, 4, 3))
                .extracting(ErrorCampo::campo).containsExactly("penalesLocal", "penalesVisitante");
    }

    private static List<ErrorCampo> errores(String disciplina, FasePartido fase, Integer l, Integer v, Integer pl,
                                            Integer pv) {
        Torneo torneo = new Torneo();
        torneo.setDisciplina(disciplina);
        Partido partido = new Partido();
        partido.setTorneo(torneo);
        partido.setFase(fase);
        return ResultadoService.erroresDelMarcador(partido, l, v, pl, pv);
    }

    private static List<String> campos(List<ErrorCampo> errores) {
        return errores.stream().map(ErrorCampo::campo).toList();
    }
}
