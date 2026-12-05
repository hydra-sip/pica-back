package com.hydra.pica.plataforma_pica.partido.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.assertj.core.api.InstanceOfAssertFactories.list;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import com.hydra.pica.plataforma_pica.common.config.PartidoConfig.PartidoProperties;
import com.hydra.pica.plataforma_pica.common.config.TorneoConfig.TorneoProperties;
import com.hydra.pica.plataforma_pica.common.error.ApiException;
import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import com.hydra.pica.plataforma_pica.common.error.ErrorCampo;
import com.hydra.pica.plataforma_pica.partido.domain.EstadoPartido;
import com.hydra.pica.plataforma_pica.partido.domain.Partido;
import com.hydra.pica.plataforma_pica.torneo.domain.EstadoTorneo;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;
import com.hydra.pica.plataforma_pica.torneo.repository.TorneoRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

/**
 * Programar un partido (HU-308): solo su organizador, solo PROGRAMADO y con una fecha futura dentro del torneo, que va
 * del 1 al 31 de marzo. Hoy es 20 de febrero.
 */
@ExtendWith(MockitoExtension.class)
class ProgramacionServiceTest {

    private static final Instant AHORA = Instant.parse("2031-02-20T12:00:00Z");
    private static final Instant FECHA = Instant.parse("2031-03-10T18:00:00Z");
    private static final Long ORGANIZADOR = 9L;

    @Mock private Partidos partidos;
    @Mock private PartidoService partidoService;
    @Mock private ResultadoService resultadoService;
    @Mock private TorneoRepository torneoRepository;

    private ProgramacionService programacionService;
    private Torneo torneo;
    private Partido partido;

    @BeforeEach
    void enCurso() {
        programacionService = servicio(false);
        torneo = Entidades.torneo(1L, Entidades.usuario(ORGANIZADOR, "org"), EstadoTorneo.EN_CURSO);
        torneo.setFechaInicio(Instant.parse("2031-03-01T00:00:00Z"));
        torneo.setFechaFin(Instant.parse("2031-03-31T23:59:00Z"));
        partido = Entidades.partido(10L, torneo, 2, 1);
        when(partidos.buscarBloqueado(10L)).thenReturn(partido);
    }

    @Test
    void soloElOrganizadorProgramaYParaLosDemasElPartidoNoExiste() {
        assertThatThrownBy(() -> programacionService.programar(1L, 10L, FECHA))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.PARTIDO_NO_ENCONTRADO);
                });
        assertThat(partido.getFechaProgramada()).isNull();
    }

    @Test
    void seProgramaConElPartidoProgramadoAunqueFalteElRivalYSePuedeReprogramar() {
        Instant otraFecha = FECHA.plusSeconds(86_400);
        programacionService.programar(ORGANIZADOR, 10L, FECHA);

        programacionService.programar(ORGANIZADOR, 10L, otraFecha);

        assertThat(partido.getFechaProgramada()).isEqualTo(otraFecha);
        verify(torneoRepository, times(2)).subirVersionBracket(1L);
    }

    @ParameterizedTest
    @EnumSource(value = EstadoPartido.class, names = "PROGRAMADO", mode = EnumSource.Mode.EXCLUDE)
    void unPartidoQueYaNoEstaProgramadoNoSeReprograma(EstadoPartido estado) {
        partido.setEstado(estado);

        assertThatThrownBy(() -> programacionService.programar(ORGANIZADOR, 10L, FECHA))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.PARTIDO_NO_PROGRAMABLE);
                });
    }

    @ParameterizedTest
    @EnumSource(value = EstadoTorneo.class, names = {"INSCRIPCION_CERRADA", "EN_CURSO"},
            mode = EnumSource.Mode.EXCLUDE)
    void unPartidoQueYaTieneResultadoOUnTorneoTerminadoNoSePrograma(EstadoTorneo estado) {
        torneo.setEstado(estado);

        assertThatThrownBy(() -> programacionService.programar(ORGANIZADOR, 10L, FECHA))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.PARTIDO_NO_PROGRAMABLE);
                });
        verifyNoInteractions(torneoRepository);
    }

    @ParameterizedTest(name = "{0}: {1}")
    @CsvSource({
            ", REQUERIDO",
            "2031-02-19T12:00:00Z, RANGO_INVALIDO",
            "2031-02-28T23:59:00Z, RANGO_INVALIDO",
            "2031-04-01T00:00:00Z, RANGO_INVALIDO"
    })
    void laFechaEsObligatoriaFuturaYDentroDelTorneo(Instant fecha, ErrorCampo.Codigo codigo) {
        assertThatThrownBy(() -> programacionService.programar(ORGANIZADOR, 10L, fecha))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.VALIDACION);
                    assertThat(e.getPropiedades().get("errores")).asInstanceOf(list(ErrorCampo.class))
                            .extracting(ErrorCampo::campo, ErrorCampo::codigo)
                            .containsExactly(tuple("fechaProgramada", codigo));
                });
    }

    @Test
    void elPrimerMinutoDelTorneoEsUnaFechaValida() {
        programacionService.programar(ORGANIZADOR, 10L, torneo.getFechaInicio());

        assertThat(partido.getFechaProgramada()).isEqualTo(Instant.parse("2031-03-01T00:00:00Z"));
    }

    @Test
    void sinValidarFechasSeProgramaCualquierFecha() {
        Instant pasada = Instant.parse("2030-01-01T10:00:00Z");

        servicio(true).programar(ORGANIZADOR, 10L, pasada);

        assertThat(partido.getFechaProgramada()).isEqualTo(pasada);
    }

    // PICA-537: check-in de 30 minutos que abre 60 antes. A 20 minutos de ahora la ventana ya cerró (con la tolerancia
    // de 2), y el partido se resolvía por ausencia en la próxima pasada; a 40 minutos todavía está abierta
    @Test
    void noSeProgramaSiLaVentanaDeCheckinYaHabriaCerrado() {
        torneo.setFechaInicio(AHORA.minus(Duration.ofDays(1)));
        torneo.setCheckinMinAntes(60);
        torneo.setCheckinDuracionMin(30);

        assertThatThrownBy(() -> programacionService.programar(ORGANIZADOR, 10L, AHORA.plus(Duration.ofMinutes(20))))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(e.getPropiedades().get("errores")).asInstanceOf(list(ErrorCampo.class))
                            .extracting(ErrorCampo::campo, ErrorCampo::codigo)
                            .containsExactly(tuple("fechaProgramada", ErrorCampo.Codigo.RANGO_INVALIDO));
                });
        assertThat(partido.getFechaProgramada()).isNull();

        programacionService.programar(ORGANIZADOR, 10L, AHORA.plus(Duration.ofMinutes(40)));

        assertThat(partido.getFechaProgramada()).isEqualTo(AHORA.plus(Duration.ofMinutes(40)));
    }

    private ProgramacionService servicio(boolean sinValidarFechas) {
        return new ProgramacionService(partidos, partidoService, resultadoService,
                new TorneoProperties(64, sinValidarFechas), torneoRepository,
                new VentanasCheckin(new PartidoProperties(Duration.ofMinutes(15), Duration.ofMinutes(2))),
                Clock.fixed(AHORA, ZoneOffset.UTC));
    }
}
