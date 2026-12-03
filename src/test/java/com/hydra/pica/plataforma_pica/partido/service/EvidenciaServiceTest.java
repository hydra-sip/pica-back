package com.hydra.pica.plataforma_pica.partido.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.assertj.core.api.InstanceOfAssertFactories.list;
import static org.mockito.AdditionalMatchers.aryEq;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import com.hydra.pica.plataforma_pica.common.almacenamiento.AlmacenArchivos;
import com.hydra.pica.plataforma_pica.common.error.ApiException;
import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import com.hydra.pica.plataforma_pica.common.error.ErrorCampo;
import com.hydra.pica.plataforma_pica.inscripcion.domain.Inscripcion;
import com.hydra.pica.plataforma_pica.partido.domain.EstadoPartido;
import com.hydra.pica.plataforma_pica.partido.domain.Evidencia;
import com.hydra.pica.plataforma_pica.partido.domain.Juega;
import com.hydra.pica.plataforma_pica.partido.domain.Lado;
import com.hydra.pica.plataforma_pica.partido.domain.Partido;
import com.hydra.pica.plataforma_pica.partido.dto.EvidenciaDetalle;
import com.hydra.pica.plataforma_pica.partido.repository.EvidenciaRepository;
import com.hydra.pica.plataforma_pica.partido.repository.JuegaRepository;
import com.hydra.pica.plataforma_pica.partido.repository.PartidoRepository;
import com.hydra.pica.plataforma_pica.torneo.domain.EstadoTorneo;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;
import com.hydra.pica.plataforma_pica.torneo.repository.TorneoRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

/** La evidencia de un partido (HU-301): quién la sube, quién la ve y qué archivos se aceptan. */
@ExtendWith(MockitoExtension.class)
class EvidenciaServiceTest {

    private static final String URL = "http://localhost/api/v1/partidos/10/evidencias";
    private static final Long ORGANIZADOR = 9L;
    private static final Long ARBITRO = 7L;

    @Mock private PartidoRepository partidoRepository;
    @Mock private JuegaRepository juegaRepository;
    @Mock private EvidenciaRepository evidenciaRepository;
    @Mock private TorneoRepository torneoRepository;
    @Mock private AlmacenArchivos almacen;

    private EvidenciaService evidenciaService;
    private Partido partido;
    private Inscripcion delLocal;
    private List<Juega> lados;

    @BeforeEach
    void enJuego() {
        evidenciaService = new EvidenciaService(new Partidos(partidoRepository), juegaRepository, evidenciaRepository,
                torneoRepository, almacen);
        Torneo torneo = Entidades.torneo(1L, Entidades.usuario(ORGANIZADOR, "org"), EstadoTorneo.EN_CURSO);
        partido = Entidades.partido(10L, torneo, 1, 1);
        delLocal = Entidades.inscripcion(101L, torneo, Entidades.usuario(1L, "local"));
        lados = List.of(Entidades.lado(partido, delLocal, Lado.LOCAL),
                Entidades.lado(partido, Entidades.inscripcion(102L, torneo, Entidades.usuario(2L, "visitante")),
                        Lado.VISITANTE));
    }

    // --- subir ----------------------------------------------------------------

    @ParameterizedTest
    @EnumSource(value = EstadoPartido.class, names = {"CONFIRMADO", "CORREGIDO", "WALKOVER"})
    void aUnPartidoCerradoNoSeLeSumaEvidencia(EstadoPartido cerrado) {
        conElPartido();
        partido.setEstado(cerrado);

        assertThatThrownBy(() -> evidenciaService.subir(1L, 10L, jpg(), URL))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.PARTIDO_CERRADO);
                });
    }

    @Test
    void elArbitroNoSubeEvidencia() {
        conElPartido();

        assertThatThrownBy(() -> evidenciaService.subir(ARBITRO, 10L, jpg(), URL))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.NO_ES_CAPITAN);
                });
    }

    @Test
    void conElPartidoObjetadoSeSigueSumandoEvidenciaDelLadoDeQuienLaSube() {
        conElPartido();
        partido.setEstado(EstadoPartido.OBJETADO);
        when(evidenciaRepository.saveAndFlush(any(Evidencia.class))).thenAnswer(invocacion -> {
            Evidencia guardada = invocacion.getArgument(0);
            ReflectionTestUtils.setField(guardada, "id", 50L);
            return guardada;
        });

        EvidenciaDetalle subida = evidenciaService.subir(1L, 10L, jpg(), URL);

        assertThat(subida).extracting(EvidenciaDetalle::id, EvidenciaDetalle::lado, EvidenciaDetalle::tipoContenido,
                        EvidenciaDetalle::url)
                .containsExactly(50L, Lado.LOCAL, "image/jpeg", URL + "/50/archivo");
        verify(almacen).guardar(eq("partidos/10/evidencias/50"), aryEq(jpg()), eq("image/jpeg"));
    }

    // --- quién la ve ----------------------------------------------------------

    @ParameterizedTest
    @ValueSource(longs = {1L, 2L, 9L})
    void laEvidenciaLaVenLasPartesYElOrganizador(Long usuario) {
        conElPartido();
        when(evidenciaRepository.findByPartidoIdOrderByCreadoEnAscIdAsc(10L)).thenReturn(List.of(evidencia()));

        List<EvidenciaDetalle> vistas = evidenciaService.listar(usuario, 10L);

        assertThat(vistas).extracting(EvidenciaDetalle::id, EvidenciaDetalle::lado).containsExactly(
                tuple(50L, Lado.LOCAL));
    }

    @Test
    void laEvidenciaLaVeUnArbitroDelTorneo() {
        conElPartido();
        when(torneoRepository.esArbitro(1L, ARBITRO)).thenReturn(true);
        when(evidenciaRepository.findByPartidoIdOrderByCreadoEnAscIdAsc(10L)).thenReturn(List.of(evidencia()));

        List<EvidenciaDetalle> vistas = evidenciaService.listar(ARBITRO, 10L);

        assertThat(vistas).hasSize(1);
    }

    @Test
    void unTerceroNoVeLaEvidencia() {
        conElPartido();
        when(torneoRepository.esArbitro(1L, 99L)).thenReturn(false);

        assertThatThrownBy(() -> evidenciaService.listar(99L, 10L))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.SIN_PERMISO);
                });
    }

    // --- formato ----------------------------------------------------------------

    @ParameterizedTest
    @MethodSource("admitidos")
    void elFormatoSeReconocePorElContenido(byte[] archivo, String tipo) {
        assertThat(EvidenciaService.tipo(archivo)).isEqualTo(tipo);
    }

    static Stream<Arguments> admitidos() {
        return Stream.of(
                Arguments.of(jpg(), "image/jpeg"),
                Arguments.of(conFirma(new byte[] {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'}, 64), "image/png"),
                Arguments.of(conFirma(new byte[] {'R', 'I', 'F', 'F', 0, 0, 0, 0, 'W', 'E', 'B', 'P'}, 64),
                        "image/webp"),
                Arguments.of(conFirma(new byte[] {0, 0, 0, 0x18, 'f', 't', 'y', 'p', 'm', 'p', '4', '2'}, 64),
                        "video/mp4"),
                Arguments.of(conFirma(new byte[] {0, 0, 0, 0x14, 'f', 't', 'y', 'p', 'q', 't', ' ', ' '}, 64),
                        "video/quicktime"),
                Arguments.of(conFirma(new byte[] {0x1A, 0x45, (byte) 0xDF, (byte) 0xA3}, 64), "video/webm"));
    }

    @ParameterizedTest
    @MethodSource("rechazados")
    void unArchivoDeOtroFormatoOMasGrandeQueElTopeNoSeAdjunta(byte[] archivo, ErrorCampo.Codigo codigo) {
        assertThatThrownBy(() -> EvidenciaService.tipo(archivo))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.VALIDACION);
                    assertThat(e.getPropiedades().get("errores")).asInstanceOf(
                                    list(ErrorCampo.class))
                            .extracting(ErrorCampo::campo, ErrorCampo::codigo)
                            .containsExactly(tuple("archivo", codigo));
                });
    }

    static Stream<Arguments> rechazados() {
        return Stream.of(
                Arguments.of("%PDF-1.7 planilla".getBytes(), ErrorCampo.Codigo.FORMATO_INVALIDO),
                Arguments.of(new byte[] {(byte) 0xFF, (byte) 0xD8}, ErrorCampo.Codigo.FORMATO_INVALIDO),
                Arguments.of(conFirma(jpg(), EvidenciaService.MAXIMO_IMAGEN + 1), ErrorCampo.Codigo.LONGITUD),
                Arguments.of(conFirma(new byte[] {0x1A, 0x45, (byte) 0xDF, (byte) 0xA3}, EvidenciaService.MAXIMO_VIDEO + 1),
                        ErrorCampo.Codigo.LONGITUD));
    }

    private void conElPartido() {
        when(partidoRepository.findById(10L)).thenReturn(Optional.of(partido));
        when(juegaRepository.delPartido(10L)).thenReturn(lados);
    }

    private Evidencia evidencia() {
        Evidencia evidencia = new Evidencia();
        ReflectionTestUtils.setField(evidencia, "id", 50L);
        evidencia.setPartido(partido);
        evidencia.setInscripcion(delLocal);
        evidencia.setTipoContenido("image/jpeg");
        evidencia.setTamanioBytes(2048L);
        return evidencia;
    }

    private static byte[] jpg() {
        return conFirma(new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0}, 2048);
    }

    /** La firma y después ceros hasta el tamaño pedido. */
    private static byte[] conFirma(byte[] firma, int tamanio) {
        return Arrays.copyOf(firma, tamanio);
    }
}
