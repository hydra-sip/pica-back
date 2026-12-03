package com.hydra.pica.plataforma_pica.partido.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.hydra.pica.plataforma_pica.common.error.ApiException;
import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import com.hydra.pica.plataforma_pica.inscripcion.domain.Inscripcion;
import com.hydra.pica.plataforma_pica.partido.domain.EstadoPartido;
import com.hydra.pica.plataforma_pica.partido.domain.FasePartido;
import com.hydra.pica.plataforma_pica.partido.domain.Grupo;
import com.hydra.pica.plataforma_pica.partido.domain.GrupoInscripcion;
import com.hydra.pica.plataforma_pica.partido.domain.Juega;
import com.hydra.pica.plataforma_pica.partido.domain.Lado;
import com.hydra.pica.plataforma_pica.partido.domain.Partido;
import com.hydra.pica.plataforma_pica.partido.domain.TablaGrupo.Fila;
import com.hydra.pica.plataforma_pica.partido.domain.TablaGrupo.Tabla;
import com.hydra.pica.plataforma_pica.torneo.domain.EstadoTorneo;
import com.hydra.pica.plataforma_pica.torneo.domain.Formato;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;
import com.hydra.pica.plataforma_pica.torneo.repository.TorneoRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

/**
 * La tabla de un grupo de 4 (CR-02), calculada con los partidos que ya terminaron: 3 puntos por ganar y 1 por
 * empatar. Los colaboradores que estos casos no tocan, Mockito los pasa en null al constructor.
 */
@ExtendWith(MockitoExtension.class)
class TablaGruposServiceTest {

    @Mock private TorneoRepository torneoRepository;

    @InjectMocks private TablaGruposService tablaGruposService;

    private Torneo torneo;
    private Grupo grupo;
    private List<Inscripcion> integrantes;
    private Partido partido;

    @BeforeEach
    void grupoDeCuatro() {
        torneo = Entidades.torneo(1L, Entidades.usuario(9L, "org"), EstadoTorneo.EN_CURSO);
        torneo.setFormato(Formato.GRUPOS_Y_ELIMINACION);
        torneo.setPuntosVictoria(3);
        torneo.setPuntosEmpate(1);
        torneo.setClasificanPorGrupo(2);
        grupo = Entidades.grupo(3L, torneo, "A");
        integrantes = List.of(101L, 102L, 103L, 104L).stream()
                .map(id -> Entidades.inscripcion(id, torneo, null))
                .toList();
        partido = Entidades.partido(30L, torneo, 1, 1);
        partido.setFase(FasePartido.GRUPOS);
        partido.setGrupo(grupo);
    }

    @Test
    void unaObjecionQueCambiaElResultadoCambiaLaTabla() {
        partido.setEstado(EstadoPartido.CORREGIDO);

        Tabla tabla = tablaGruposService.tabla(torneo, grupo, datos(marcador(1, 1, false, false)));

        assertThat(tabla.filas()).extracting(Fila::inscripcionId, Fila::puntos, Fila::empatados)
                .contains(tuple(101L, 1, 1), tuple(102L, 1, 1));
    }

    @Test
    void unResultadoSinConfirmarNoCuenta() {
        partido.setEstado(EstadoPartido.RESULTADO_CARGADO);

        Tabla tabla = tablaGruposService.tabla(torneo, grupo, datos(marcador(3, 0, true, false)));

        assertThat(tabla.filas()).extracting(Fila::puntos).containsOnly(0);
    }

    @Test
    void unTorneoSinGruposNoTieneTabla() {
        torneo.setFormato(Formato.ELIMINACION_DIRECTA);
        when(torneoRepository.findByIdAndEliminadoEnIsNull(1L)).thenReturn(Optional.of(torneo));

        assertThatThrownBy(() -> tablaGruposService.ver(1L))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.TORNEO_NO_ENCONTRADO);
                });
    }

    /** El partido entre los dos primeros integrantes, con su marcador. */
    private List<Juega> marcador(int local, int visitante, boolean ganaLocal, boolean ganaVisitante) {
        Juega deLocal = Entidades.lado(partido, integrantes.get(0), Lado.LOCAL);
        deLocal.setPuntaje(local);
        deLocal.setEsGanador(ganaLocal);
        Juega deVisitante = Entidades.lado(partido, integrantes.get(1), Lado.VISITANTE);
        deVisitante.setPuntaje(visitante);
        deVisitante.setEsGanador(ganaVisitante);
        return List.of(deLocal, deVisitante);
    }

    private TablaGruposService.Datos datos(List<Juega> lados) {
        List<GrupoInscripcion> delGrupo = integrantes.stream().map(i -> new GrupoInscripcion(grupo, i)).toList();
        return new TablaGruposService.Datos(List.of(grupo), Map.of(3L, delGrupo), Map.of(3L, List.of(partido)),
                Map.of(30L, lados));
    }
}
