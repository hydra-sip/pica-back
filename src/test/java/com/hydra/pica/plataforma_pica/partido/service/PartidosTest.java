package com.hydra.pica.plataforma_pica.partido.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;

import com.hydra.pica.plataforma_pica.common.error.ApiException;
import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import com.hydra.pica.plataforma_pica.inscripcion.domain.Inscripcion;
import com.hydra.pica.plataforma_pica.partido.domain.EstadoPartido;
import com.hydra.pica.plataforma_pica.partido.domain.FasePartido;
import com.hydra.pica.plataforma_pica.partido.domain.Juega;
import com.hydra.pica.plataforma_pica.partido.domain.Lado;
import com.hydra.pica.plataforma_pica.partido.domain.Partido;
import com.hydra.pica.plataforma_pica.partido.dto.LadoBracket;
import com.hydra.pica.plataforma_pica.partido.repository.PartidoRepository;
import com.hydra.pica.plataforma_pica.torneo.domain.EstadoTorneo;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;
import com.hydra.pica.plataforma_pica.user.domain.Usuario;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.http.HttpStatus;

class PartidosTest {

    private static final LadoBracket LOCAL = new LadoBracket(1L, "Local", null, null, false);
    private static final LadoBracket VISITANTE = new LadoBracket(2L, "Visitante", null, null, false);

    private final Usuario local = Entidades.usuario(1L, "local");
    private final Usuario visitante = Entidades.usuario(2L, "visitante");
    private final Torneo torneo = Entidades.torneo(1L, Entidades.usuario(9L, "org"), EstadoTorneo.EN_CURSO);
    private final Partido partido = Entidades.partido(10L, torneo, 1, 1);
    private final List<Juega> lados = List.of(
            Entidades.lado(partido, Entidades.inscripcion(101L, torneo, local), Lado.LOCAL),
            Entidades.lado(partido, Entidades.inscripcion(102L, torneo, visitante), Lado.VISITANTE));

    @Test
    void esByeEnPrimeraRondaConSoloLocal() {
        assertThat(Partidos.esBye(partidoEnRonda(1), LOCAL, null)).isTrue();
    }

    @Test
    void noEsByeEnPrimeraRondaConAmbosLados() {
        assertThat(Partidos.esBye(partidoEnRonda(1), LOCAL, VISITANTE)).isFalse();
    }

    @Test
    void noEsByeEnRondaPosteriorAunqueFalteVisitante() {
        assertThat(Partidos.esBye(partidoEnRonda(2), LOCAL, null)).isFalse();
    }

    @Test
    void noEsByeSinLadoLocal() {
        assertThat(Partidos.esBye(partidoEnRonda(1), null, null)).isFalse();
    }

    // --- buscar ---------------------------------------------------------------

    @Test
    void unPartidoInexistenteNoSeEncuentra() {
        PartidoRepository repositorio = mock(PartidoRepository.class);
        when(repositorio.buscarBloqueado(999L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> new Partidos(repositorio).buscarBloqueado(999L))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.PARTIDO_NO_ENCONTRADO);
                });
    }

    @Test
    void elPartidoDeUnTorneoEnBorradorNoExiste() {
        PartidoRepository repositorio = mock(PartidoRepository.class);
        torneo.setEstado(EstadoTorneo.BORRADOR);
        when(repositorio.findById(10L)).thenReturn(Optional.of(partido));

        assertThatThrownBy(() -> new Partidos(repositorio).buscar(10L))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.PARTIDO_NO_ENCONTRADO);
                });
    }

    // --- capitán --------------------------------------------------------------

    @Test
    void cadaJugadorEsCapitanDeSuLado() {
        Lado delLocal = Partidos.exigirCapitan(lados, 1L, 10L).getLado();
        Lado delVisitante = Partidos.exigirCapitan(lados, 2L, 10L).getLado();

        assertThat(List.of(delLocal, delVisitante)).containsExactly(Lado.LOCAL, Lado.VISITANTE);
    }

    @Test
    void enUnEquipoElCapitanRespondePorSuLado() {
        Usuario capitan = Entidades.usuario(5L, "capitan");
        List<Juega> deEquipos = List.of(
                Entidades.lado(partido, Entidades.deEquipo(201L, torneo, "Los Halcones", capitan), Lado.LOCAL),
                Entidades.lado(partido, Entidades.deEquipo(202L, torneo, "Las Águilas", visitante), Lado.VISITANTE));

        Juega mio = Partidos.exigirCapitan(deEquipos, 5L, 10L);

        assertThat(mio.getLado()).isEqualTo(Lado.LOCAL);
    }

    @Test
    void sinSerCapitanDeAlgunoDeLosDosLadosNoSeCarga() {
        assertThatThrownBy(() -> Partidos.exigirCapitan(lados, 99L, 10L))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.NO_ES_CAPITAN);
                });
    }

    // --- en juego -------------------------------------------------------------

    @ParameterizedTest
    @EnumSource(value = EstadoPartido.class, names = {"PROGRAMADO", "CHECK_IN", "EN_JUEGO"})
    void conElTorneoEnCursoYLosDosLadosElPartidoEstaEnJuego(EstadoPartido estado) {
        partido.setEstado(estado);

        assertThatNoException().isThrownBy(() -> Partidos.exigirEnJuego(partido, lados, "le carga resultado"));
    }

    @ParameterizedTest
    @EnumSource(value = EstadoPartido.class, names = {"PROGRAMADO", "CHECK_IN", "EN_JUEGO"},
            mode = EnumSource.Mode.EXCLUDE)
    void unPartidoConResultadoUObjetadoNoEstaEnJuego(EstadoPartido estado) {
        partido.setEstado(estado);

        assertThatThrownBy(() -> Partidos.exigirEnJuego(partido, lados, "le carga resultado"))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.PARTIDO_NO_EN_JUEGO);
                });
    }

    @ParameterizedTest
    @EnumSource(value = EstadoTorneo.class, names = "EN_CURSO", mode = EnumSource.Mode.EXCLUDE)
    void conElTorneoTerminadoTampocoSeCarga(EstadoTorneo estado) {
        torneo.setEstado(estado);

        assertThatThrownBy(() -> Partidos.exigirEnJuego(partido, lados, "le carga resultado"))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.PARTIDO_NO_EN_JUEGO);
                });
    }

    @Test
    void sinRivalDefinidoNoEstaEnJuego() {
        assertThatThrownBy(() -> Partidos.exigirEnJuego(partido, lados.subList(0, 1), "hace check-in"))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.PARTIDO_NO_EN_JUEGO);
                });
    }

    // --- nombres --------------------------------------------------------------

    @Test
    void elPartidoDeGruposSeNombraConElGrupoYLaFecha() {
        partido.setFase(FasePartido.GRUPOS);
        partido.setGrupo(Entidades.grupo(3L, torneo, "A"));

        assertThat(Partidos.nombreRonda(partido, 2)).isEqualTo("Grupo A · Fecha 1");
    }

    @Test
    void elDesempateSeNombraConSuGrupo() {
        partido.setFase(FasePartido.DESEMPATE);
        partido.setGrupo(Entidades.grupo(3L, torneo, "B"));

        assertThat(Partidos.nombreRonda(partido, 2)).isEqualTo("Desempate del grupo B");
    }

    @Test
    void enLaLlaveLaRondaSeNombraPorLasQueFaltan() {
        assertThat(Partidos.nombreRonda(partido, 2)).isEqualTo("Semifinal");
    }

    @Test
    void unEquipoSeNombraConSuNombreYUnJugadorConNombreYApellido() {
        Inscripcion deEquipo = Entidades.deEquipo(201L, torneo, "Los Halcones", local);
        Inscripcion individual = Entidades.inscripcion(101L, torneo, local);

        assertThat(List.of(Partidos.nombre(deEquipo), Partidos.nombre(individual)))
                .containsExactly("Los Halcones", "local Test");
    }

    @Test
    void sinPersonaElUsuarioSeNombraConSuUsername() {
        local.setPersona(null);

        assertThat(Partidos.nombre(local)).isEqualTo("local");
    }

    private static Partido partidoEnRonda(int ronda) {
        Partido partido = new Partido();
        partido.setRonda(ronda);
        return partido;
    }
}
