package com.hydra.pica.plataforma_pica.partido.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import com.hydra.pica.plataforma_pica.common.config.PartidoConfig.PartidoProperties;
import com.hydra.pica.plataforma_pica.common.error.ApiException;
import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import com.hydra.pica.plataforma_pica.partido.domain.EstadoPartido;
import com.hydra.pica.plataforma_pica.partido.domain.Juega;
import com.hydra.pica.plataforma_pica.partido.domain.Lado;
import com.hydra.pica.plataforma_pica.partido.domain.Partido;
import com.hydra.pica.plataforma_pica.partido.dto.CheckinPartido;
import com.hydra.pica.plataforma_pica.partido.dto.CheckinPartido.EstadoVentana;
import com.hydra.pica.plataforma_pica.partido.event.CheckinHecho;
import com.hydra.pica.plataforma_pica.partido.repository.JuegaRepository;
import com.hydra.pica.plataforma_pica.torneo.domain.EstadoTorneo;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;
import com.hydra.pica.plataforma_pica.torneo.repository.TorneoRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;

/**
 * El check-in de cada capitán (HU-308). El partido se juega a las 18:30 y el torneo abre la ventana 30 minutos antes,
 * por 15: va de 18:00 a 18:15, con 2 minutos de tolerancia en cada extremo.
 */
@ExtendWith(MockitoExtension.class)
class CheckinServiceTest {

    private static final Instant ABRE = Instant.parse("2031-03-10T18:00:00Z");
    private static final Instant CIERRA = Instant.parse("2031-03-10T18:15:00Z");
    private static final Instant ABIERTA = Instant.parse("2031-03-10T18:10:00Z");
    private static final Long LOCAL = 1L;
    private static final Long VISITANTE = 2L;

    @Mock private Partidos partidos;
    @Mock private JuegaRepository juegaRepository;
    @Mock private ResultadoService resultadoService;
    @Mock private TorneoRepository torneoRepository;
    @Mock private ApplicationEventPublisher eventos;

    private Torneo torneo;
    private Partido partido;
    private List<Juega> lados;

    @BeforeEach
    void programado() {
        torneo = Entidades.torneo(1L, Entidades.usuario(9L, "org"), EstadoTorneo.EN_CURSO);
        torneo.setCheckinMinAntes(30);
        torneo.setCheckinDuracionMin(15);
        partido = Entidades.partido(10L, torneo, 1, 1);
        partido.setFechaProgramada(Instant.parse("2031-03-10T18:30:00Z"));
        lados = List.of(
                Entidades.lado(partido, Entidades.inscripcion(101L, torneo, Entidades.usuario(LOCAL, "local")),
                        Lado.LOCAL),
                Entidades.lado(partido, Entidades.inscripcion(102L, torneo,
                        Entidades.usuario(VISITANTE, "visitante")), Lado.VISITANTE));
    }

    @Test
    void cadaCheckinVaUnaSolaVezAlFairPlay() {
        conLados();
        CheckinService checkin = servicio(ABIERTA);
        checkin.hacer(LOCAL, 10L);

        checkin.hacer(LOCAL, 10L);

        ArgumentCaptor<Object> publicados = ArgumentCaptor.forClass(Object.class);
        verify(eventos).publishEvent(publicados.capture());
        assertThat(publicados.getAllValues()).containsExactly(new CheckinHecho(1L, 10L, 101L));
    }

    @Test
    void elCheckinSubeLaVersionDelBracket() {
        conLados();

        servicio(ABIERTA).hacer(LOCAL, 10L);

        verify(torneoRepository).subirVersionBracket(1L);
    }

    @Test
    void repetirElCheckinDevuelveLoMismoSinCambiarLaHoraAunqueLaVentanaHayaCerrado() {
        Instant hecho = Instant.parse("2031-03-10T18:05:00Z");
        lados.getFirst().setCheckinEn(hecho);
        partido.setEstado(EstadoPartido.CHECK_IN);
        conLados();

        CheckinPartido repetido = servicio(Instant.parse("2031-03-10T18:30:00Z")).hacer(LOCAL, 10L);

        assertThat(repetido.estadoVentana()).isEqualTo(EstadoVentana.CERRADA);
        assertThat(repetido.local().checkinEn()).isEqualTo(hecho);
        assertThat(partido.getEstado()).isEqualTo(EstadoPartido.CHECK_IN);
        verifyNoInteractions(eventos);
    }

    @ParameterizedTest
    @ValueSource(strings = {"2031-03-10T17:57:00Z", "2031-03-10T18:18:00Z"})
    void fueraDeLaVentanaYDelMargenElCheckinSeRechazaConCuandoAbreYCuandoCierra(String hora) {
        conLados();

        assertThatThrownBy(() -> servicio(Instant.parse(hora)).hacer(LOCAL, 10L))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.CHECKIN_FUERA_DE_VENTANA);
                    assertThat(e.getPropiedades()).isEqualTo(Map.of("abreEn", ABRE, "cierraEn", CIERRA));
                });
        assertThat(lados.getFirst().getCheckinEn()).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"2031-03-10T17:59:00Z", "2031-03-10T18:16:00Z"})
    void dentroDelMargenDeCadaExtremoElCheckinSeAcepta(String hora) {
        conLados();

        CheckinPartido hecho = servicio(Instant.parse(hora)).hacer(LOCAL, 10L);

        assertThat(hecho.local().checkinEn()).isEqualTo(Instant.parse(hora));
        assertThat(hecho.miLado()).isEqualTo(Lado.LOCAL);
        assertThat(partido.getEstado()).isEqualTo(EstadoPartido.CHECK_IN);
    }

    @Test
    void sinConfiguracionEnElTorneoNoHayVentana() {
        torneo.setCheckinMinAntes(null);
        torneo.setCheckinDuracionMin(null);
        conLados();
        CheckinService checkin = servicio(ABIERTA);

        assertThatThrownBy(() -> checkin.hacer(LOCAL, 10L))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.CHECKIN_SIN_VENTANA);
                });
    }

    @Test
    void sinFechaEnElPartidoNoHayVentana() {
        partido.setFechaProgramada(null);
        when(partidos.buscar(10L)).thenReturn(partido);
        when(juegaRepository.delPartido(10L)).thenReturn(lados);

        CheckinPartido visto = servicio(ABIERTA).ver(LOCAL, 10L);

        assertThat(visto).extracting(CheckinPartido::ventana, CheckinPartido::estadoVentana)
                .containsExactly(null, EstadoVentana.SIN_VENTANA);
    }

    @Test
    void noSerCapitanSeRechazaAntesQueLaVentana() {
        torneo.setCheckinMinAntes(null);
        torneo.setCheckinDuracionMin(null);
        conLados();

        assertThatThrownBy(() -> servicio(ABIERTA).hacer(7L, 10L))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.NO_ES_CAPITAN);
                });
    }

    @Test
    void unPartidoQueNoEstaEnJuegoSeRechazaAntesQueLaVentana() {
        torneo.setCheckinMinAntes(null);
        torneo.setCheckinDuracionMin(null);
        partido.setEstado(EstadoPartido.RESULTADO_CARGADO);
        conLados();

        assertThatThrownBy(() -> servicio(ABIERTA).hacer(VISITANTE, 10L))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.PARTIDO_NO_EN_JUEGO);
                });
        verify(torneoRepository, never()).subirVersionBracket(1L);
    }

    private void conLados() {
        when(partidos.buscarBloqueado(10L)).thenReturn(partido);
        when(juegaRepository.delPartido(10L)).thenReturn(lados);
    }

    /** Con el reloj parado en {@code ahora}. */
    private CheckinService servicio(Instant ahora) {
        return new CheckinService(partidos, juegaRepository,
                new VentanasCheckin(new PartidoProperties(Duration.ofMinutes(15), Duration.ofMinutes(2))),
                resultadoService, torneoRepository, eventos, Clock.fixed(ahora, ZoneOffset.UTC));
    }
}
