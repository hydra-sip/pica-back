package com.hydra.pica.plataforma_pica.torneo.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;
import com.hydra.pica.plataforma_pica.common.config.TorneoConfig.TorneoProperties;
import com.hydra.pica.plataforma_pica.common.error.ApiException;
import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import com.hydra.pica.plataforma_pica.control.service.ParametrosPlataforma;
import com.hydra.pica.plataforma_pica.torneo.domain.EstadoTorneo;
import com.hydra.pica.plataforma_pica.torneo.domain.Gasto;
import com.hydra.pica.plataforma_pica.torneo.domain.Modalidad;
import com.hydra.pica.plataforma_pica.torneo.domain.Premio;
import com.hydra.pica.plataforma_pica.torneo.domain.SelloTorneo;
import com.hydra.pica.plataforma_pica.torneo.domain.TipoParticipante;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;
import com.hydra.pica.plataforma_pica.torneo.dto.FaltanteTorneo;
import com.hydra.pica.plataforma_pica.torneo.repository.GastoRepository;
import com.hydra.pica.plataforma_pica.torneo.repository.PremioRepository;
import com.hydra.pica.plataforma_pica.torneo.repository.TorneoRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

/** Publicar el torneo (HU-601, PICA-204): lo que le falta, el % de gastos que queda fijo, el slug y el sello. */
@ExtendWith(MockitoExtension.class)
class PublicacionTorneoServiceTest {

    private static final Instant AHORA = Instant.parse("2026-12-01T12:00:00Z");
    private static final Long ORGANIZADOR_ID = 1L;
    private static final Long TORNEO_ID = 17L;

    @Mock private TorneosPropios torneosPropios;
    @Mock private TorneoRepository torneoRepository;
    @Mock private PremioRepository premioRepository;
    @Mock private GastoRepository gastoRepository;
    @Mock private ParametrosPlataforma parametrosPlataforma;

    private final Torneo torneo = DatosDePrueba.torneo(TORNEO_ID, null, EstadoTorneo.BORRADOR);

    // --- lo que falta -----------------------------------------------------------------------------------

    @Test
    void unBorradorRecienCreadoDiceTodoLoQueLeFalta() {
        torneo.setCupoMaximo(16);
        torneo.setCupoMinimo(2);
        cargado();

        assertThatThrownBy(() -> publicar(false))
                .isInstanceOfSatisfying(ApiException.class, faltan(FaltanteTorneo.INFORMACION, FaltanteTorneo.ECONOMIA,
                        FaltanteTorneo.SIN_PREMIOS));
    }

    @Test
    void losPremiosTienenQueSumarCien() {
        listo();
        cargado(premios("60", "30"));

        assertThatThrownBy(() -> publicar(false))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getPropiedades()).containsEntry("faltantes", List.of(FaltanteTorneo.PREMIOS_NO_SUMAN_100));
                    assertThat((BigDecimal) e.getPropiedades().get("sumaPremios")).isEqualByComparingTo("90");
                });
    }

    @Test
    void conElCupoMinimoLosGastosNoPuedenComerseElPozo() {
        // mínimo 12 × 20.000 = 240.000, y hay 240.000 de gastos
        listo();
        cargado(premios("100"), gasto(1, "50000"), gasto(2, "190000"));

        assertThatThrownBy(() -> publicar(false))
                .isInstanceOfSatisfying(ApiException.class, faltan(FaltanteTorneo.POZO_NETO_NO_POSITIVO));
    }

    @Test
    void conElCierreVencidoNoSePublica() {
        listo();
        torneo.setCierreInscripcionEn(AHORA.minus(1, ChronoUnit.HOURS));
        cargado(premios("100"));

        assertThatThrownBy(() -> publicar(false))
                .isInstanceOfSatisfying(ApiException.class, faltan(FaltanteTorneo.CIERRE_VENCIDO));
    }

    // --- al publicar ---------------------------------------------------------------------------------------

    @Test
    void sinValidarFechasSePublicaConElCierreDeLaInscripcionPasado() {
        listo();
        torneo.setCierreInscripcionEn(AHORA.minus(7, ChronoUnit.DAYS));
        cargado(premios("100"));
        when(parametrosPlataforma.gastosAdministrativos()).thenReturn(BigDecimal.TEN);

        publicar(true);

        assertThat(torneo.getEstado()).isEqualTo(EstadoTorneo.INSCRIPCION_ABIERTA);
        assertThat(torneo.getCierreInscripcionEn()).isEqualTo(AHORA.minus(7, ChronoUnit.DAYS));
        assertThat(torneo.getPublicadoEn()).isEqualTo(AHORA);
    }

    @Test
    void alPublicarQuedanFijosLosGastosAdministrativosVigentes() {
        listo();
        cargado(premios("100"));
        when(parametrosPlataforma.gastosAdministrativos()).thenReturn(new BigDecimal("7.5"));

        publicar(false);

        assertThat(torneo.getPctGastosAdministrativos()).isEqualByComparingTo("7.5");
    }

    @Test
    void elSlugNoTomaPalabrasQueChocanConRutas() {
        listo();
        torneo.setNombre("Nuevo");
        cargado(premios("100"));
        when(parametrosPlataforma.gastosAdministrativos()).thenReturn(BigDecimal.TEN);

        publicar(false);

        assertThat(torneo.getSlug()).isEqualTo("nuevo-2");
    }

    @Test
    void conElReglamentoEnPdfElSelloEsElDelArchivo() {
        listo();
        torneo.setReglamentoHash("hash-del-pdf");
        cargado(premios("100"));
        when(parametrosPlataforma.gastosAdministrativos()).thenReturn(BigDecimal.TEN);

        publicar(false);

        assertThat(torneo.getReglamentoHash()).isEqualTo("hash-del-pdf");
    }

    @Test
    void sinPdfElSelloDelReglamentoEsElDelTexto() {
        listo();
        cargado(premios("100"));
        when(parametrosPlataforma.gastosAdministrativos()).thenReturn(BigDecimal.TEN);

        publicar(false);

        assertThat(torneo.getReglamentoHash()).isEqualTo(SelloTorneo.sha256("Reglas"));
    }

    // --- ayudas ------------------------------------------------------------------------------------------------

    private void publicar(boolean sinValidarFechas) {
        new PublicacionTorneoService(torneosPropios, torneoRepository, premioRepository, gastoRepository,
                parametrosPlataforma, new TorneoProperties(64, sinValidarFechas), Clock.fixed(AHORA, ZoneOffset.UTC))
                .publicar(ORGANIZADOR_ID, TORNEO_ID);
    }

    /** Los tres pasos cargados como en el wireframe: 16 equipos (mínimo 12) y $ 20.000. */
    private void listo() {
        torneo.setNombre("Apertura F5");
        torneo.setModalidad(Modalidad.PRESENCIAL);
        torneo.setTipoParticipante(TipoParticipante.EQUIPO);
        torneo.setSede("Club Mercedes");
        torneo.setFechaInicio(AHORA.plus(14, ChronoUnit.DAYS));
        torneo.setCierreInscripcionEn(AHORA.plus(7, ChronoUnit.DAYS));
        torneo.setReglamentoTexto("Reglas");
        torneo.setCupoMaximo(16);
        torneo.setCupoMinimo(12);
        torneo.setTamanioEquipo(5);
        torneo.setNominaMaxima(10);
        torneo.setValorInscripcion(new BigDecimal("20000"));
    }

    private void cargado(List<Premio> premios, Gasto... gastos) {
        when(torneosPropios.buscarEditable(ORGANIZADOR_ID, TORNEO_ID)).thenReturn(torneo);
        when(premioRepository.findByTorneoIdOrderByIdPuestoAsc(TORNEO_ID)).thenReturn(premios);
        when(gastoRepository.findByTorneoIdOrderByIdGastoIdAsc(TORNEO_ID)).thenReturn(List.of(gastos));
    }

    private void cargado() {
        cargado(List.of());
    }

    private List<Premio> premios(String... pcts) {
        return Arrays.stream(pcts).map(pct -> {
            Premio premio = new Premio(torneo, 1);
            premio.setPct(new BigDecimal(pct));
            return premio;
        }).toList();
    }

    private Gasto gasto(int numero, String monto) {
        Gasto gasto = new Gasto(torneo, numero);
        gasto.setDescripcion("Gasto " + numero);
        gasto.setMonto(new BigDecimal(monto));
        return gasto;
    }

    private static Consumer<ApiException> faltan(FaltanteTorneo... faltantes) {
        return e -> {
            assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
            assertThat(e.getCodigo()).isEqualTo(CodigoError.TORNEO_INCOMPLETO);
            assertThat(e.getPropiedades()).containsEntry("faltantes", List.of(faltantes));
        };
    }
}
