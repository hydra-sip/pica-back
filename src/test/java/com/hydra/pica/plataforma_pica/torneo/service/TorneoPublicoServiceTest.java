package com.hydra.pica.plataforma_pica.torneo.service;

import java.time.Clock;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verifyNoInteractions;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import com.hydra.pica.plataforma_pica.billetera.repository.CustodiaRepository;
import com.hydra.pica.plataforma_pica.billetera.domain.Custodia;
import com.hydra.pica.plataforma_pica.billetera.domain.EstadoCustodia;
import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import com.hydra.pica.plataforma_pica.common.error.NoEncontradoException;
import com.hydra.pica.plataforma_pica.control.service.BloqueoService;
import com.hydra.pica.plataforma_pica.inscripcion.domain.EstadoInscripcion;
import com.hydra.pica.plataforma_pica.inscripcion.repository.ConteoInscripciones;
import com.hydra.pica.plataforma_pica.inscripcion.repository.InscripcionRepository;
import com.hydra.pica.plataforma_pica.torneo.domain.EstadoTorneo;
import com.hydra.pica.plataforma_pica.torneo.domain.Formato;
import com.hydra.pica.plataforma_pica.torneo.domain.Modalidad;
import com.hydra.pica.plataforma_pica.torneo.domain.Premio;
import com.hydra.pica.plataforma_pica.torneo.domain.TipoParticipante;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;
import com.hydra.pica.plataforma_pica.torneo.dto.TorneoDetalle;
import com.hydra.pica.plataforma_pica.torneo.dto.TorneoResumen;
import com.hydra.pica.plataforma_pica.torneo.repository.GastoRepository;
import com.hydra.pica.plataforma_pica.torneo.repository.PremioRepository;
import com.hydra.pica.plataforma_pica.torneo.repository.TorneoRepository;
import com.hydra.pica.plataforma_pica.user.domain.Persona;
import com.hydra.pica.plataforma_pica.user.domain.Usuario;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.Spy;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;

@ExtendWith(MockitoExtension.class)
class TorneoPublicoServiceTest {

    @Mock
    private TorneoRepository torneoRepository;

    @Mock
    private InscripcionRepository inscripcionRepository;

    @Mock
    private GastoRepository gastoRepository;

    @Mock
    private PremioRepository premioRepository;

    @Mock
    private CustodiaRepository custodiaRepository;

    @Mock
    private BloqueoService bloqueoService;

    /** El reloj real: Mockito lo pasa al constructor del servicio. */

    @Spy

    private Clock clock = Clock.systemUTC();


    @InjectMocks
    private TorneoPublicoService service;

    private static final Instant LIBERADA_EN = Instant.parse("2026-11-20T18:30:00Z");

    private Torneo torneo;
    private Usuario organizador;

    @BeforeEach
    void setup() {
        Persona persona = new Persona();
        persona.setNombres("Carlos");
        persona.setApellidos("Perez");

        organizador = new Usuario();
        organizador.setUsername("carlosp");
        organizador.setPersona(persona);

        torneo = new Torneo();
        torneo.setNombre("Copa Verano");
        torneo.setSlug("copa-verano");
        torneo.setDisciplina("Fútbol 5");
        torneo.setFormato(Formato.ELIMINACION_DIRECTA);
        torneo.setModalidad(Modalidad.PRESENCIAL);
        torneo.setTipoParticipante(TipoParticipante.EQUIPO);
        torneo.setEstado(EstadoTorneo.INSCRIPCION_ABIERTA);
        torneo.setCupoMaximo(8);
        torneo.setCupoMinimo(2);
        torneo.setValorInscripcion(new BigDecimal("5000.00"));
        torneo.setPctGastosAdministrativos(BigDecimal.TEN);
        torneo.setCierreInscripcionEn(Instant.parse("2026-11-01T12:00:00Z"));
        torneo.setFechaInicio(Instant.parse("2026-11-05T10:00:00Z"));
        torneo.setReglamentoUrl("https://pica.local/reglamento.pdf");
        torneo.setReglamentoHash("hash12345");
        torneo.setOrganizador(organizador);
    }

    @Test
    @DisplayName("listarPublicos: mapea resumenes con cupo disponible y el pozo neto con el cupo completo")
    void listarPublicosConRifaYConteo() {
        Pageable pageable = PageRequest.of(0, 10);
        when(torneoRepository.findAll(any(Specification.class), eq(pageable)))
                .thenReturn(new PageImpl<>(List.of(torneo), pageable, 1));

        ConteoInscripciones conteo = new ConteoInscripciones() {
            @Override
            public Long getTorneoId() {
                return torneo.getId();
            }

            @Override
            public Long getCantidad() {
                return 3L;
            }
        };
        when(inscripcionRepository.contarPorTorneoIdInYEstado(any(), eq(EstadoInscripcion.CONFIRMADA)))
                .thenReturn(List.of(conteo));

        Page<TorneoResumen> resultado = service.listarPublicos(null, "Fútbol 5", null, EstadoTorneo.INSCRIPCION_ABIERTA, pageable);

        assertThat(resultado.getContent()).hasSize(1);
        TorneoResumen resumen = resultado.getContent().get(0);
        assertThat(resumen.slug()).isEqualTo("copa-verano");
        assertThat(resumen.cupoMaximo()).isEqualTo(8);
        assertThat(resumen.cupoDisponible()).isEqualTo(5); // 8 - 3
        // Pozo: 8 * 5000 = 40000, sin gastos; la inscripción va entera al pozo.
        assertThat(resumen.pozoEstimado()).isEqualByComparingTo("40000.00");
        assertThat(resumen.gastosAdministrativos()).isEqualByComparingTo("500.00"); // 10 % aparte
    }

    @Test
    @DisplayName("listarPublicos: devuelve página vacía si no hay resultados")
    void listarPublicosVacio() {
        Pageable pageable = PageRequest.of(0, 10);
        when(torneoRepository.findAll(any(Specification.class), eq(pageable)))
                .thenReturn(Page.empty(pageable));

        Page<TorneoResumen> resultado = service.listarPublicos(null, "Tenis", null, null, pageable);

        assertThat(resultado.getContent()).isEmpty();
    }

    @Test
    @DisplayName("detallePublico: devuelve todos los datos con premios y organizador")
    void detallePublicoExitoso() {
        when(torneoRepository.findBySlugAndEliminadoEnIsNull("copa-verano"))
                .thenReturn(Optional.of(torneo));
        when(inscripcionRepository.countByTorneoIdAndEstado(torneo.getId(), EstadoInscripcion.CONFIRMADA))
                .thenReturn(2L);
        when(gastoRepository.totalDelTorneo(any())).thenReturn(new BigDecimal("4000.00"));

        Premio p1 = new Premio(torneo, 1);
        p1.setPct(new BigDecimal("70.00"));
        Premio p2 = new Premio(torneo, 2);
        p2.setPct(new BigDecimal("30.00"));
        when(premioRepository.findByTorneoIdOrderByIdPuestoAsc(torneo.getId()))
                .thenReturn(List.of(p1, p2));

        TorneoDetalle detalle = service.detallePublico("copa-verano");

        assertThat(detalle.slug()).isEqualTo("copa-verano");
        assertThat(detalle.cupoDisponible()).isEqualTo(6); // 8 - 2
        assertThat(detalle.pozoEstimado()).isEqualByComparingTo("36000.00"); // 8 * 5000 - 4000
        assertThat(detalle.premios().get(0).monto()).isEqualByComparingTo("25200.00"); // 70 % del neto
        assertThat(detalle.totalAPagar()).isEqualByComparingTo("5500.00"); // 5000 + 10 % de gastos administrativos
        assertThat(detalle.premios()).hasSize(2);
        assertThat(detalle.premios().get(0).puesto()).isEqualTo(1);
        assertThat(detalle.organizador().nombreCompleto()).isEqualTo("Carlos Perez");
        assertThat(detalle.organizador().username()).isEqualTo("carlosp");
    }

    @Test
    @DisplayName("detallePublico: arroja 404 TORNEO_NO_ENCONTRADO si el torneo está en BORRADOR")
    void detalleBorradorDa404() {
        torneo.setEstado(EstadoTorneo.BORRADOR);
        when(torneoRepository.findBySlugAndEliminadoEnIsNull("copa-verano"))
                .thenReturn(Optional.of(torneo));

        assertThatThrownBy(() -> service.detallePublico("copa-verano"))
                .isInstanceOf(NoEncontradoException.class)
                .satisfies(e -> assertThat(((NoEncontradoException) e).getCodigo()).isEqualTo(CodigoError.TORNEO_NO_ENCONTRADO));
    }

    @Test
    @DisplayName("detallePublico: arroja 404 TORNEO_NO_ENCONTRADO si no existe")
    void detalleNoExisteDa404() {
        when(torneoRepository.findBySlugAndEliminadoEnIsNull("no-existe"))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.detallePublico("no-existe"))
                .isInstanceOf(NoEncontradoException.class)
                .satisfies(e -> assertThat(((NoEncontradoException) e).getCodigo()).isEqualTo(CodigoError.TORNEO_NO_ENCONTRADO));
    }

    @Test
    @DisplayName("detallePublico: en un torneo por equipos trae el mínimo y el máximo de la nómina (CE4-4)")
    void detallePorEquiposTraeLaNominaMaxima() {
        torneo.setTamanioEquipo(5);
        torneo.setNominaMaxima(8);
        when(torneoRepository.findBySlugAndEliminadoEnIsNull("copa-verano")).thenReturn(Optional.of(torneo));
        when(gastoRepository.totalDelTorneo(any())).thenReturn(BigDecimal.ZERO);

        TorneoDetalle detalle = service.detallePublico("copa-verano");

        assertThat(detalle.tamanioEquipo()).isEqualTo(5);
        assertThat(detalle.nominaMaxima()).isEqualTo(8);
    }

    @Test
    @DisplayName("detallePublico: con la cancelación en revisión muestra el estado sin el motivo (HU-605)")
    void laFichaPublicaMuestraElEstadoSinElMotivo() {
        torneo.setEstado(EstadoTorneo.CANCELACION_EN_REVISION);
        torneo.setMotivoCancelacion("Se inundó la cancha");
        when(torneoRepository.findBySlugAndEliminadoEnIsNull("copa-verano")).thenReturn(Optional.of(torneo));
        when(gastoRepository.totalDelTorneo(any())).thenReturn(BigDecimal.ZERO);

        TorneoDetalle detalle = service.detallePublico("copa-verano");

        assertThat(detalle.estado()).isEqualTo(EstadoTorneo.CANCELACION_EN_REVISION);
        assertThat(detalle.toString()).doesNotContain("Se inundó la cancha");
    }

    // --- la inscripción suspendida (HU-703) ---------------------------------------------------------

    @Test
    void conLaInscripcionAbiertaYElOrganizadorBloqueadoLaInscripcionQuedaSuspendida() {
        conFichaPublica();
        when(bloqueoService.estaBloqueado(organizador)).thenReturn(true);

        TorneoDetalle detalle = service.detallePublico("copa-verano");

        assertThat(detalle.inscripcionSuspendida()).isTrue();
    }

    @Test
    void conElOrganizadorSinBloquearLaInscripcionNoEstaSuspendida() {
        conFichaPublica();
        when(bloqueoService.estaBloqueado(organizador)).thenReturn(false);

        TorneoDetalle detalle = service.detallePublico("copa-verano");

        assertThat(detalle.inscripcionSuspendida()).isFalse();
    }

    @ParameterizedTest
    @EnumSource(value = EstadoTorneo.class, mode = EnumSource.Mode.EXCLUDE, names = {"INSCRIPCION_ABIERTA", "BORRADOR"})
    void conLaInscripcionCerradaNoEstaSuspendidaNiSeMiraElBloqueo(EstadoTorneo estado) {
        torneo.setEstado(estado);
        conFichaPublica();

        TorneoDetalle detalle = service.detallePublico("copa-verano");

        assertThat(detalle.inscripcionSuspendida()).isFalse();
        verifyNoInteractions(bloqueoService);
    }

    // --- la liquidación (HU-606) --------------------------------------------------------------------

    @Test
    void sinCustodiaNoHayFechaDeLiquidacion() {
        conFichaPublica();
        when(custodiaRepository.findByTorneoId(any())).thenReturn(Optional.empty());

        TorneoDetalle detalle = service.detallePublico("copa-verano");

        assertThat(detalle.liquidadoEn()).isNull();
    }

    @ParameterizedTest
    @EnumSource(value = EstadoCustodia.class, names = {"RETENIDA", "REINTEGRADA"})
    void conLaCustodiaSinLiberarNoHayFechaDeLiquidacion(EstadoCustodia estado) {
        torneo.setEstado(EstadoTorneo.FINALIZADO);
        conFichaPublica();
        when(custodiaRepository.findByTorneoId(any())).thenReturn(Optional.of(custodia(estado)));

        TorneoDetalle detalle = service.detallePublico("copa-verano");

        assertThat(detalle.liquidadoEn()).isNull();
    }

    @Test
    void conLaCustodiaLiberadaLaFechaDeLiquidacionEsLaDeLaLiberacion() {
        torneo.setEstado(EstadoTorneo.FINALIZADO);
        conFichaPublica();
        when(custodiaRepository.findByTorneoId(any())).thenReturn(Optional.of(custodia(EstadoCustodia.LIBERADA)));

        TorneoDetalle detalle = service.detallePublico("copa-verano");

        assertThat(detalle.liquidadoEn()).isEqualTo(LIBERADA_EN);
    }

    // --- ayudas -------------------------------------------------------------------------------------

    private void conFichaPublica() {
        when(torneoRepository.findBySlugAndEliminadoEnIsNull("copa-verano")).thenReturn(Optional.of(torneo));
        when(gastoRepository.totalDelTorneo(any())).thenReturn(BigDecimal.ZERO);
    }

    private Custodia custodia(EstadoCustodia estado) {
        Custodia custodia = new Custodia();
        custodia.setTorneo(torneo);
        custodia.setEstado(estado);
        custodia.setLiberadaEn(LIBERADA_EN);
        return custodia;
    }
}
