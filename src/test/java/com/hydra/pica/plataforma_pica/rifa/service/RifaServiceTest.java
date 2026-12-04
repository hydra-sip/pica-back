package com.hydra.pica.plataforma_pica.rifa.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.hydra.pica.plataforma_pica.common.config.RifaConfig.RifaProperties;
import com.hydra.pica.plataforma_pica.common.error.ApiException;
import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import com.hydra.pica.plataforma_pica.common.error.ErrorCampo;
import com.hydra.pica.plataforma_pica.control.service.ParametrosPlataforma;
import com.hydra.pica.plataforma_pica.rifa.domain.EstadoNumero;
import com.hydra.pica.plataforma_pica.rifa.domain.EstadoRifa;
import com.hydra.pica.plataforma_pica.rifa.domain.PremioRifa;
import com.hydra.pica.plataforma_pica.rifa.domain.Rifa;
import com.hydra.pica.plataforma_pica.rifa.dto.FaltantePublicacion;
import com.hydra.pica.plataforma_pica.rifa.dto.PremioRifaRequest;
import com.hydra.pica.plataforma_pica.rifa.dto.RifaDetalle;
import com.hydra.pica.plataforma_pica.rifa.dto.RifaRequest;
import com.hydra.pica.plataforma_pica.rifa.repository.NumeroRepository;
import com.hydra.pica.plataforma_pica.rifa.repository.PremioRifaRepository;
import com.hydra.pica.plataforma_pica.rifa.repository.RifaRepository;
import com.hydra.pica.plataforma_pica.torneo.domain.EstadoTorneo;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;
import com.hydra.pica.plataforma_pica.torneo.repository.TorneoRepository;
import com.hydra.pica.plataforma_pica.user.repository.UsuarioRepository;
import org.assertj.core.api.ListAssert;
import org.assertj.core.api.MapAssert;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * Las reglas del alta, la modificación, los premios y la publicación de una rifa (PICA-226, PICA-219, HU-401), con
 * la hora fija. La rifa 10 es del organizador 1 y el torneo 20 también. Lo que depende de la base (filtros, CHECKs,
 * borrado de premios y de reservas vencidas) está en RifaServiceIntegracionTest.
 */
@ExtendWith(MockitoExtension.class)
class RifaServiceTest {

    private static final Instant AHORA = Instant.parse("2026-12-01T12:00:00Z");
    private static final Instant MANIANA = AHORA.plus(Duration.ofDays(1));
    private static final Instant EN_UNA_SEMANA = AHORA.plus(Duration.ofDays(7));
    private static final Instant SORTEO = EN_UNA_SEMANA.plus(Duration.ofDays(1));
    private static final Long ORGANIZADOR = 1L;
    private static final Long RIFA = 10L;
    private static final Long TORNEO = 20L;

    @Mock private RifaRepository rifaRepository;
    @Mock private PremioRifaRepository premioRifaRepository;
    @Mock private UsuarioRepository usuarioRepository;
    @Mock private TorneoRepository torneoRepository;
    @Mock private ParametrosPlataforma parametrosPlataforma;
    @Mock private NumeroRepository numeroRepository;

    private RifaService rifaService;

    @BeforeEach
    void setUp() {
        rifaService = new RifaService(rifaRepository, premioRifaRepository, usuarioRepository, torneoRepository,
                parametrosPlataforma, numeroRepository, new RifaProperties(Duration.ofMinutes(10), 10),
                Clock.fixed(AHORA, ZoneOffset.UTC));
    }

    // --- alta ---------------------------------------------------------------

    @Test
    void enBorradorSeGuardaSinVentana() {
        seGuarda();

        RifaDetalle rifa = rifaService.crear(ORGANIZADOR, request(0, 99, null, null));

        assertThat(rifa.estado()).isEqualTo(EstadoRifa.BORRADOR);
        assertThat(rifa.ventaDesde()).isNull();
        assertThat(rifa.ventaHasta()).isNull();
    }

    @Test
    void rangoInvertidoEsRangoInvalido() {
        assertThatValidacion(() -> rifaService.crear(ORGANIZADOR, request(50, 10, null, null)))
                .containsEntry("numeroHasta", ErrorCampo.Codigo.RANGO_INVALIDO);
    }

    @Test
    void ventanaConUnaSolaFechaPideLaOtra() {
        assertThatValidacion(() -> rifaService.crear(ORGANIZADOR, request(1, 10, MANIANA, null)))
                .containsEntry("ventaHasta", ErrorCampo.Codigo.REQUERIDO);
    }

    @Test
    void conElFinYSinInicioSeGuardaParaArrancarAlPublicar() {
        seGuarda();

        RifaDetalle rifa = rifaService.crear(ORGANIZADOR, request(1, 10, null, EN_UNA_SEMANA));

        assertThat(rifa.ventaDesde()).isNull();
        assertThat(rifa.ventaHasta()).isEqualTo(EN_UNA_SEMANA);
    }

    @Test
    void sinInicioElFinNoPuedeSerPasado() {
        assertThatValidacion(() -> rifaService.crear(ORGANIZADOR, request(1, 10, null, AHORA.minus(Duration.ofDays(1)))))
                .containsEntry("ventaHasta", ErrorCampo.Codigo.VENTANA_INVALIDA);
    }

    @Test
    void ventanaQueTerminaAntesDeEmpezarEsInvalida() {
        assertThatValidacion(() -> rifaService.crear(ORGANIZADOR, request(1, 10, EN_UNA_SEMANA, MANIANA)))
                .containsEntry("ventaHasta", ErrorCampo.Codigo.VENTANA_INVALIDA);
    }

    @Test
    void ventanaQueYaTerminoEsInvalida() {
        assertThatValidacion(() -> rifaService.crear(ORGANIZADOR,
                request(1, 10, AHORA.minus(Duration.ofDays(7)), AHORA.minus(Duration.ofDays(1)))))
                .containsEntry("ventaHasta", ErrorCampo.Codigo.VENTANA_INVALIDA);
    }

    @Test
    void juntaTodosLosErroresEnUnaRespuesta() {
        assertThatValidacion(() -> rifaService.crear(ORGANIZADOR, request(50, 10, EN_UNA_SEMANA, MANIANA)))
                .containsOnlyKeys("numeroHasta", "ventaHasta");
    }

    @Test
    void elSorteoEsDespuesDeQueTerminaLaVenta() {
        assertThatValidacion(() -> rifaService.crear(ORGANIZADOR,
                conTorneo(MANIANA, EN_UNA_SEMANA, EN_UNA_SEMANA.minus(Duration.ofHours(1)), null, 0)))
                .containsEntry("fechaSorteo", ErrorCampo.Codigo.VENTANA_INVALIDA);
    }

    @Test
    void elSorteoNoPuedeSerEnElPasado() {
        assertThatValidacion(() -> rifaService.crear(ORGANIZADOR,
                conTorneo(null, null, AHORA.minus(Duration.ofDays(1)), null, 0)))
                .containsEntry("fechaSorteo", ErrorCampo.Codigo.VENTANA_INVALIDA);
    }

    // --- modificación y premios ---------------------------------------------

    @Test
    void noSeAchicaElRangoPorDebajoDeLosPremiosCargados() {
        Rifa rifa = propia(EstadoRifa.BORRADOR);
        rifa.setNumeroHasta(10);
        conPremios(rifa, 50, 30, 20);
        seGuarda();

        assertThatValidacion(() -> rifaService.modificar(ORGANIZADOR, RIFA, request(1, 2, null, null)))
                .containsEntry("numeroHasta", ErrorCampo.Codigo.RANGO_INVALIDO);
        assertThat(rifaService.modificar(ORGANIZADOR, RIFA, request(1, 3, null, null)).numeroHasta()).isEqualTo(3);
    }

    @Test
    void soloSeModificaEnBorrador() {
        propia(EstadoRifa.EN_VENTA);

        assertThatThrownBy(() -> rifaService.modificar(ORGANIZADOR, RIFA, request(1, 10, null, null)))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.RIFA_NO_EDITABLE);
                });
        assertThatThrownBy(() -> rifaService.reemplazarPremios(ORGANIZADOR, RIFA, List.of(premio("100", null))))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getCodigo()).isEqualTo(CodigoError.RIFA_NO_EDITABLE));
    }

    @Test
    void reemplazarPremiosLosGuardaEnOrdenDePuesto() {
        propia(EstadoRifa.BORRADOR);

        rifaService.reemplazarPremios(ORGANIZADOR, RIFA, List.of(premio("60", "  Una bici "), premio("40", " ")));

        verify(premioRifaRepository).borrarDeRifa(RIFA);
        List<PremioRifa> guardados = premiosGuardados();
        assertThat(guardados).extracting(p -> p.getId().getPuesto(), PremioRifa::getPct, PremioRifa::getDescripcion)
                .containsExactly(tuple(1, 60, "Una bici"),
                        tuple(2, 40, null));
    }

    @Test
    void enBorradorLosPremiosPuedenSumarMenosDeCien() {
        propia(EstadoRifa.BORRADOR);

        rifaService.reemplazarPremios(ORGANIZADOR, RIFA, List.of(premio("30", null)));

        assertThat(premiosGuardados()).hasSize(1);
    }

    @Test
    void premiosQueSumanMasDeCienSonInvalidos() {
        propia(EstadoRifa.BORRADOR);

        assertThatValidacion(() -> rifaService.reemplazarPremios(ORGANIZADOR, RIFA,
                List.of(premio("70", null), premio("31", null))))
                .containsEntry("premios", ErrorCampo.Codigo.PREMIOS_INVALIDOS);
    }

    @Test
    void noPuedeHaberMasPremiosQueNumeros() {
        propia(EstadoRifa.BORRADOR).setNumeroHasta(2);

        assertThatValidacion(() -> rifaService.reemplazarPremios(ORGANIZADOR, RIFA,
                List.of(premio("50", null), premio("30", null), premio("20", null))))
                .containsEntry("premios", ErrorCampo.Codigo.PREMIOS_INVALIDOS);
    }

    // --- publicación (PICA-219) ---------------------------------------------

    @Test
    void unaRifaIncompletaNoSePublicaYDiceTodoLoQueFalta() {
        conPremios(propia(EstadoRifa.BORRADOR));

        assertThatIncompleta(() -> rifaService.publicar(ORGANIZADOR, RIFA))
                .containsExactly(FaltantePublicacion.VENTANA, FaltantePublicacion.FECHA_SORTEO,
                        FaltantePublicacion.SIN_PREMIOS);
    }

    @Test
    void losPremiosTienenQueSumarCien() {
        conPremios(lista(MANIANA), 60);

        Throwable error = catchThrowable(() -> rifaService.publicar(ORGANIZADOR, RIFA));

        assertThat(error).isInstanceOfSatisfying(ApiException.class, e -> {
            assertThat(e.getCodigo()).isEqualTo(CodigoError.RIFA_INCOMPLETA);
            assertThat(e.getPropiedades()).containsEntry("faltantes", List.of(FaltantePublicacion.PREMIOS_NO_SUMAN_100))
                    .containsEntry("sumaPremios", 60);
        });
    }

    @Test
    void conElInicioDeLaVentaPasadoSePublicaYLaVentaArrancaYa() {
        Rifa rifa = lista(AHORA.minus(Duration.ofHours(1)));
        conPremios(rifa, 100);
        alPublicar();

        RifaDetalle publicada = rifaService.publicar(ORGANIZADOR, RIFA);

        assertThat(publicada.estado()).isEqualTo(EstadoRifa.EN_VENTA);
        assertThat(publicada.ventaDesde()).isEqualTo(AHORA.minus(Duration.ofHours(1)));
        assertThat(publicada.terminosAceptadosEn()).isEqualTo(AHORA);
        assertThat(publicada.loteriaDeclaradaEn()).isEqualTo(AHORA);
        // los gastos administrativos vigentes quedan fijos en la rifa (PICA-222)
        assertThat(rifa.getPctGastosAdministrativos()).isEqualByComparingTo("10");
    }

    @Test
    void sinInicioLaVentaArrancaAlPublicar() {
        conPremios(lista(null), 100);
        alPublicar();

        RifaDetalle publicada = rifaService.publicar(ORGANIZADOR, RIFA);

        assertThat(publicada.estado()).isEqualTo(EstadoRifa.EN_VENTA);
        assertThat(publicada.ventaDesde()).isEqualTo(AHORA);
    }

    @Test
    void conElFinDeLaVentaPasadoNoSePublica() {
        Rifa rifa = lista(AHORA.minus(Duration.ofDays(3)));
        rifa.setVentaHasta(AHORA.minus(Duration.ofDays(1)));
        conPremios(rifa, 100);

        assertThatIncompleta(() -> rifaService.publicar(ORGANIZADOR, RIFA))
                .containsExactly(FaltantePublicacion.VENTA_TERMINADA);
    }

    @Test
    void soloSePublicaUnBorrador() {
        propia(EstadoRifa.EN_VENTA);

        assertThatThrownBy(() -> rifaService.publicar(ORGANIZADOR, RIFA))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getCodigo()).isEqualTo(CodigoError.RIFA_NO_EDITABLE));
    }

    @Test
    void laRifaDeOtroNoSePublica() {
        when(rifaRepository.findByIdAndOrganizadorIdAndEliminadoEnIsNull(RIFA, 7L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> rifaService.publicar(7L, RIFA))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.RIFA_NO_ENCONTRADA);
                });
    }

    // --- volver a borrador y eliminar (PICA-287) -----------------------------

    @Test
    void unaRifaPublicadaSinComprasVuelveABorradorYSePuedeModificar() {
        Rifa rifa = lista(MANIANA);
        rifa.setEstado(EstadoRifa.EN_VENTA);
        rifa.setTerminosAceptadosEn(AHORA);
        rifa.setLoteriaDeclaradaEn(AHORA);
        rifa.setPctGastosAdministrativos(new BigDecimal("10"));
        seGuarda();

        RifaDetalle borrador = rifaService.volverABorrador(ORGANIZADOR, RIFA);

        assertThat(borrador.estado()).isEqualTo(EstadoRifa.BORRADOR);
        assertThat(borrador.terminosAceptadosEn()).isNull();
        assertThat(borrador.loteriaDeclaradaEn()).isNull();
        assertThat(rifa.getPctGastosAdministrativos()).isNull();
        verify(numeroRepository).borrarReservas(RIFA);
        assertThat(rifaService.modificar(ORGANIZADOR, RIFA, conTorneo(MANIANA, EN_UNA_SEMANA, SORTEO, null, 0)).estado())
                .isEqualTo(EstadoRifa.BORRADOR);
    }

    @Test
    void conNumerosVendidosNoVuelveABorradorNiSeElimina() {
        propia(EstadoRifa.EN_VENTA);
        when(numeroRepository.countByIdRifaIdAndEstado(RIFA, EstadoNumero.VENDIDO)).thenReturn(1L);

        assertThatThrownBy(() -> rifaService.volverABorrador(ORGANIZADOR, RIFA))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.RIFA_CON_VENTAS);
                    assertThat(e.getPropiedades()).containsEntry("numerosVendidos", 1L);
                });
        assertThatThrownBy(() -> rifaService.eliminar(ORGANIZADOR, RIFA)).isInstanceOfSatisfying(
                ApiException.class, e -> assertThat(e.getCodigo()).isEqualTo(CodigoError.RIFA_CON_VENTAS));
    }

    @Test
    void laRifaDeOtroNoSeEliminaNiVuelveABorrador() {
        when(rifaRepository.findByIdAndOrganizadorIdAndEliminadoEnIsNull(RIFA, 7L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> rifaService.eliminar(7L, RIFA)).isInstanceOfSatisfying(
                ApiException.class, e -> assertThat(e.getCodigo()).isEqualTo(CodigoError.RIFA_NO_ENCONTRADA));
        assertThatThrownBy(() -> rifaService.volverABorrador(7L, RIFA)).isInstanceOfSatisfying(
                ApiException.class, e -> assertThat(e.getCodigo()).isEqualTo(CodigoError.RIFA_NO_ENCONTRADA));
    }

    // --- con torneo (HU-401) -------------------------------------------------

    @Test
    void seAsociaAUnTorneoPropioSinPublicarYSinFechas() {
        torneo(EstadoTorneo.BORRADOR, null, null, null);
        seGuarda();

        RifaDetalle rifa = rifaService.crear(ORGANIZADOR, conTorneo(MANIANA, EN_UNA_SEMANA, SORTEO, TORNEO, 35));

        assertThat(rifa.torneoId()).isEqualTo(TORNEO);
        assertThat(rifa.torneoNombre()).isEqualTo("Copa de prueba");
        assertThat(rifa.pctDestinadoTorneo()).isEqualTo(35);
    }

    @Test
    void elTorneoDeOtroNoSeEncuentra() {
        when(torneoRepository.findByIdAndOrganizadorIdAndEliminadoEnIsNull(TORNEO, ORGANIZADOR))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> rifaService.crear(ORGANIZADOR, conTorneo(null, null, null, TORNEO, 0)))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.TORNEO_NO_ENCONTRADO);
                });
    }

    @Test
    void unTorneoQueYaEmpezoNoAdmiteRifa() {
        torneo(EstadoTorneo.EN_CURSO, AHORA.minus(Duration.ofDays(10)), AHORA.minus(Duration.ofDays(1)), null);

        assertThatThrownBy(() -> rifaService.crear(ORGANIZADOR, conTorneo(null, null, null, TORNEO, 0)))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.TORNEO_NO_ADMITE_RIFA);
                });
    }

    @Test
    void laVentaVaDeLaPublicacionDelTorneoASuInicio() {
        torneo(EstadoTorneo.INSCRIPCION_ABIERTA, MANIANA, EN_UNA_SEMANA, null);
        seGuarda();

        assertThatValidacion(() -> rifaService.crear(ORGANIZADOR,
                conTorneo(AHORA.plus(Duration.ofHours(1)), EN_UNA_SEMANA.plus(Duration.ofHours(1)), null, TORNEO, 0)))
                .containsEntry("ventaDesde", ErrorCampo.Codigo.VENTANA_INVALIDA)
                .containsEntry("ventaHasta", ErrorCampo.Codigo.VENTANA_INVALIDA);
        assertThat(rifaService.crear(ORGANIZADOR, conTorneo(MANIANA, EN_UNA_SEMANA, null, TORNEO, 0)).torneoId())
                .isEqualTo(TORNEO);
    }

    @Test
    void lasFechasQueElTorneoNoTieneNoSeControlan() {
        // sin publicadoEn, el comienzo de la venta no se compara; el final, con fechaInicio, sí
        torneo(EstadoTorneo.BORRADOR, null, MANIANA, null);

        assertThatValidacion(() -> rifaService.crear(ORGANIZADOR, conTorneo(MANIANA, EN_UNA_SEMANA, null, TORNEO, 0)))
                .containsOnlyKeys("ventaHasta");
    }

    @Test
    void conFechaDeFinLaVentaPuedeSeguirMientrasSeJuegaElTorneo() {
        torneo(EstadoTorneo.BORRADOR, null, MANIANA, EN_UNA_SEMANA);
        seGuarda();

        // termina después del inicio pero antes del fin: vale
        assertThat(rifaService.crear(ORGANIZADOR,
                conTorneo(MANIANA, EN_UNA_SEMANA.minus(Duration.ofHours(1)), null, TORNEO, 0)).torneoId())
                .isEqualTo(TORNEO);
        assertThatValidacion(() -> rifaService.crear(ORGANIZADOR,
                conTorneo(MANIANA, EN_UNA_SEMANA.plus(Duration.ofHours(1)), null, TORNEO, 0)))
                .containsOnlyKeys("ventaHasta");
    }

    @Test
    void sinTorneoNoSeDestinaNada() {
        Rifa conTorneo = propia(EstadoRifa.BORRADOR);
        conTorneo.setTorneo(new Torneo());
        conTorneo.setPctDestinadoTorneo(35);
        seGuarda();

        assertThatValidacion(() -> rifaService.crear(ORGANIZADOR, conTorneo(null, null, null, null, 10)))
                .containsEntry("pctDestinadoTorneo", ErrorCampo.Codigo.PREMIOS_INVALIDOS);
        RifaDetalle sacado = rifaService.modificar(ORGANIZADOR, RIFA, conTorneo(null, null, null, null, 0));
        assertThat(sacado.torneoId()).isNull();
        assertThat(sacado.pctDestinadoTorneo()).isZero();
    }

    @Test
    void loDestinadoAlTorneoYLosPremiosNoPasanDeCien() {
        Rifa rifa = propia(EstadoRifa.BORRADOR);
        rifa.setPctDestinadoTorneo(35);
        torneo(EstadoTorneo.BORRADOR, null, null, null);

        // desde los premios
        assertThatValidacion(() -> rifaService.reemplazarPremios(ORGANIZADOR, RIFA,
                List.of(premio("40", null), premio("30", null))))
                .containsEntry("premios", ErrorCampo.Codigo.PREMIOS_INVALIDOS);
        // y desde los datos generales, con los premios ya cargados
        conPremios(rifa, 65);
        assertThatValidacion(() -> rifaService.modificar(ORGANIZADOR, RIFA, conTorneo(null, null, null, TORNEO, 40)))
                .containsEntry("pctDestinadoTorneo", ErrorCampo.Codigo.PREMIOS_INVALIDOS);
    }

    @Test
    void publicaConElTorneoPublicadoYTodoSumandoCien() {
        Rifa rifa = lista(MANIANA);
        rifa.setTorneo(torneo(AHORA.minus(Duration.ofDays(1)), SORTEO, null));
        rifa.setPctDestinadoTorneo(35);
        conPremios(rifa, 40, 25);
        alPublicar();

        RifaDetalle publicada = rifaService.publicar(ORGANIZADOR, RIFA);

        assertThat(publicada.estado()).isEqualTo(EstadoRifa.EN_VENTA);
        assertThat(publicada.pctDestinadoTorneo()).isEqualTo(35);
    }

    @Test
    void sinInicioConTorneoSeControlaElFinYSePublica() {
        Torneo torneo = torneo(EstadoTorneo.INSCRIPCION_ABIERTA, AHORA.minus(Duration.ofDays(1)), EN_UNA_SEMANA, null);
        assertThatValidacion(() -> rifaService.crear(ORGANIZADOR,
                conTorneo(null, SORTEO, SORTEO.plus(Duration.ofDays(1)), TORNEO, 0)))
                .containsEntry("ventaHasta", ErrorCampo.Codigo.VENTANA_INVALIDA);
        Rifa rifa = lista(null);
        rifa.setVentaHasta(MANIANA);
        rifa.setTorneo(torneo);
        conPremios(rifa, 100);
        alPublicar();

        assertThat(rifaService.publicar(ORGANIZADOR, RIFA).ventaDesde()).isEqualTo(AHORA);
    }

    @Test
    void conElTorneoSinPublicarNoSePublica() {
        Rifa rifa = lista(MANIANA);
        rifa.setTorneo(torneo(null, null, null));
        conPremios(rifa, 100);

        assertThatIncompleta(() -> rifaService.publicar(ORGANIZADOR, RIFA))
                .containsExactly(FaltantePublicacion.TORNEO_NO_PUBLICADO);
    }

    @Test
    void siElTorneoCambioSusFechasLaVentaQuedaFuera() {
        // el torneo se publicó después, con un inicio anterior al fin de la venta
        Rifa rifa = lista(MANIANA);
        rifa.setTorneo(torneo(AHORA, MANIANA.plus(Duration.ofDays(1)), null));
        rifa.setPctDestinadoTorneo(35);
        conPremios(rifa, 65);

        assertThatIncompleta(() -> rifaService.publicar(ORGANIZADOR, RIFA))
                .containsExactly(FaltantePublicacion.VENTANA_FUERA_DEL_TORNEO);
    }

    @Test
    void loDestinadoAlTorneoYLosPremiosTienenQueSumarCien() {
        Rifa rifa = lista(MANIANA);
        rifa.setTorneo(torneo(AHORA.minus(Duration.ofDays(1)), SORTEO, null));
        rifa.setPctDestinadoTorneo(35);
        conPremios(rifa, 50);

        assertThatIncompleta(() -> rifaService.publicar(ORGANIZADOR, RIFA))
                .containsExactly(FaltantePublicacion.PREMIOS_NO_SUMAN_100);
    }

    // --- ayudas -------------------------------------------------------------

    /** La rifa 10 del organizador, del 1 al 100 a $500, sin ventana ni sorteo. */
    private Rifa propia(EstadoRifa estado) {
        Rifa rifa = new Rifa();
        ReflectionTestUtils.setField(rifa, "id", RIFA);
        rifa.setTitulo("Rifa de prueba");
        rifa.setNumeroDesde(1);
        rifa.setNumeroHasta(100);
        rifa.setPrecioNumero(new BigDecimal("500"));
        rifa.setEstado(estado);
        when(rifaRepository.findByIdAndOrganizadorIdAndEliminadoEnIsNull(RIFA, ORGANIZADOR))
                .thenReturn(Optional.of(rifa));
        return rifa;
    }

    /** En borrador, con la venta hasta dentro de una semana y el sorteo cargado: lista para publicar. */
    private Rifa lista(Instant ventaDesde) {
        Rifa rifa = propia(EstadoRifa.BORRADOR);
        rifa.setVentaDesde(ventaDesde);
        rifa.setVentaHasta(EN_UNA_SEMANA);
        rifa.setSorteadaEn(SORTEO);
        return rifa;
    }

    private void conPremios(Rifa rifa, int... pcts) {
        List<PremioRifa> premios = new ArrayList<>();
        for (int i = 0; i < pcts.length; i++) {
            PremioRifa premio = new PremioRifa(rifa, i + 1);
            premio.setPct(pcts[i]);
            premios.add(premio);
        }
        when(premioRifaRepository.buscarPorRifa(RIFA)).thenReturn(premios);
    }

    /** El torneo 20 del organizador, que se busca al crear o modificar la rifa. */
    private Torneo torneo(EstadoTorneo estado, Instant publicadoEn, Instant fechaInicio, Instant fechaFin) {
        Torneo torneo = torneo(publicadoEn, fechaInicio, fechaFin);
        torneo.setEstado(estado);
        when(torneoRepository.findByIdAndOrganizadorIdAndEliminadoEnIsNull(TORNEO, ORGANIZADOR))
                .thenReturn(Optional.of(torneo));
        return torneo;
    }

    /** El torneo 20 ya asociado a la rifa. */
    private static Torneo torneo(Instant publicadoEn, Instant fechaInicio, Instant fechaFin) {
        Torneo torneo = new Torneo();
        ReflectionTestUtils.setField(torneo, "id", TORNEO);
        torneo.setNombre("Copa de prueba");
        torneo.setPublicadoEn(publicadoEn);
        torneo.setFechaInicio(fechaInicio);
        torneo.setFechaFin(fechaFin);
        return torneo;
    }

    private void seGuarda() {
        when(rifaRepository.saveAndFlush(any(Rifa.class))).thenAnswer(i -> i.getArgument(0));
    }

    private void alPublicar() {
        when(parametrosPlataforma.gastosAdministrativos()).thenReturn(new BigDecimal("10"));
        seGuarda();
    }

    @SuppressWarnings("unchecked")
    private List<PremioRifa> premiosGuardados() {
        ArgumentCaptor<List<PremioRifa>> guardados = ArgumentCaptor.forClass(List.class);
        verify(premioRifaRepository).saveAll(guardados.capture());
        return guardados.getValue();
    }

    private static RifaRequest conTorneo(Instant ventaDesde, Instant ventaHasta, Instant fechaSorteo, Long torneoId,
                                         int pctDestinadoTorneo) {
        return new RifaRequest("Rifa de prueba", null, 1, 100, new BigDecimal("500"), ventaDesde, ventaHasta,
                fechaSorteo, torneoId, BigDecimal.valueOf(pctDestinadoTorneo));
    }

    private static RifaRequest request(int desde, int hasta, Instant ventaDesde, Instant ventaHasta) {
        return new RifaRequest("Rifa de prueba", null, desde, hasta, new BigDecimal("500"), ventaDesde, ventaHasta,
                null, null, null);
    }

    private static PremioRifaRequest premio(String pct, String descripcion) {
        return new PremioRifaRequest(new BigDecimal(pct), descripcion);
    }

    @SuppressWarnings("unchecked")
    private static ListAssert<FaltantePublicacion> assertThatIncompleta(ThrowingCallable llamada) {
        Throwable error = catchThrowable(llamada);
        assertThat(error).isInstanceOf(ApiException.class);
        ApiException api = (ApiException) error;
        assertThat(api.getStatus()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(api.getCodigo()).isEqualTo(CodigoError.RIFA_INCOMPLETA);
        return assertThat((List<FaltantePublicacion>) api.getPropiedades().get("faltantes"));
    }

    /** Los errores del 400 como campo → código. */
    @SuppressWarnings("unchecked")
    private static MapAssert<String, ErrorCampo.Codigo> assertThatValidacion(ThrowingCallable llamada) {
        Throwable error = catchThrowable(llamada);
        assertThat(error).isInstanceOf(ApiException.class);
        ApiException api = (ApiException) error;
        assertThat(api.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(api.getCodigo()).isEqualTo(CodigoError.VALIDACION);
        List<ErrorCampo> errores = (List<ErrorCampo>) api.getPropiedades().get("errores");
        Map<String, ErrorCampo.Codigo> porCampo = new LinkedHashMap<>();
        errores.forEach(e -> porCampo.putIfAbsent(e.campo(), e.codigo()));
        return assertThat(porCampo);
    }
}
