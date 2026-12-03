package com.hydra.pica.plataforma_pica.torneo.service;

import static com.hydra.pica.plataforma_pica.torneo.service.DatosDePrueba.error;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.assertj.core.api.InstanceOfAssertFactories.list;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.util.function.Consumer;
import java.util.Optional;
import com.hydra.pica.plataforma_pica.common.almacenamiento.AlmacenArchivos;
import com.hydra.pica.plataforma_pica.common.error.ApiException;
import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import com.hydra.pica.plataforma_pica.common.error.ErrorCampo;
import com.hydra.pica.plataforma_pica.torneo.domain.EstadoTorneo;
import com.hydra.pica.plataforma_pica.torneo.domain.SelloTorneo;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;
import com.hydra.pica.plataforma_pica.torneo.repository.TorneoRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

/** El PDF del reglamento (PICA-200): se mira el contenido, quién lo ve y qué pasa sin PDF. */
@ExtendWith(MockitoExtension.class)
class ReglamentoTorneoServiceTest {

    private static final byte[] PDF = "%PDF-1.7\nreglamento de prueba\n%%EOF".getBytes(StandardCharsets.US_ASCII);
    private static final String URL = "http://localhost/api/v1/torneos/17/reglamento";
    private static final String CLAVE = "torneos/17/reglamento.pdf";
    private static final Long ORGANIZADOR_ID = 1L;
    private static final Long TORNEO_ID = 17L;

    @Mock private TorneosPropios torneosPropios;
    @Mock private TorneoRepository torneoRepository;
    @Mock private AlmacenArchivos almacen;

    @InjectMocks private ReglamentoTorneoService reglamentoService;

    private final Torneo torneo =
            DatosDePrueba.torneo(TORNEO_ID, DatosDePrueba.usuario(ORGANIZADOR_ID, "org_regl"), EstadoTorneo.BORRADOR);

    @Test
    void soloAceptaPdf() {
        byte[] png = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n'};

        assertThatThrownBy(() -> reglamentoService.subir(ORGANIZADOR_ID, TORNEO_ID, png, URL))
                .isInstanceOfSatisfying(ApiException.class, archivo(ErrorCampo.Codigo.FORMATO_INVALIDO));
    }

    @Test
    void elPdfTieneHasta5Mb() {
        byte[] grande = new byte[ReglamentoTorneoService.TAMANIO_MAXIMO + 1];

        assertThatThrownBy(() -> reglamentoService.subir(ORGANIZADOR_ID, TORNEO_ID, grande, URL))
                .isInstanceOfSatisfying(ApiException.class, archivo(ErrorCampo.Codigo.LONGITUD));
    }

    @Test
    void subirGuardaElArchivoConUnaClavePorTorneoYSuHash() {
        when(torneosPropios.buscarEditable(ORGANIZADOR_ID, TORNEO_ID)).thenReturn(torneo);

        reglamentoService.subir(ORGANIZADOR_ID, TORNEO_ID, PDF, URL);

        verify(almacen).guardar(CLAVE, PDF, "application/pdf");
        assertThat(torneo.getReglamentoUrl()).isEqualTo(URL);
        assertThat(torneo.getReglamentoHash()).isEqualTo(SelloTorneo.sha256(PDF));
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(longs = 2L)
    void enBorradorSoloLoVeSuOrganizador(Long usuarioId) {
        torneo.setReglamentoUrl(URL);
        when(torneoRepository.findById(TORNEO_ID)).thenReturn(Optional.of(torneo));

        assertThatThrownBy(() -> reglamentoService.pdf(Optional.ofNullable(usuarioId), TORNEO_ID))
                .isInstanceOfSatisfying(ApiException.class, error(HttpStatus.NOT_FOUND, CodigoError.TORNEO_NO_ENCONTRADO));
    }

    @Test
    void publicadoLoVeCualquiera() {
        torneo.setEstado(EstadoTorneo.INSCRIPCION_ABIERTA);
        torneo.setReglamentoUrl(URL);
        when(torneoRepository.findById(TORNEO_ID)).thenReturn(Optional.of(torneo));
        when(almacen.leer(CLAVE)).thenReturn(Optional.of(PDF));

        assertThat(reglamentoService.pdf(Optional.empty(), TORNEO_ID)).isEqualTo(PDF);
    }

    @Test
    void sinPdfResponde404ConSuCodigo() {
        torneo.setReglamentoTexto("Reglas");
        when(torneoRepository.findById(TORNEO_ID)).thenReturn(Optional.of(torneo));

        assertThatThrownBy(() -> reglamentoService.pdf(Optional.of(ORGANIZADOR_ID), TORNEO_ID))
                .isInstanceOfSatisfying(ApiException.class,
                        error(HttpStatus.NOT_FOUND, CodigoError.REGLAMENTO_NO_ENCONTRADO));
    }

    @Test
    void quitarSinPdfNoHaceNada() {
        torneo.setReglamentoTexto("Reglas");
        when(torneosPropios.buscarEditable(ORGANIZADOR_ID, TORNEO_ID)).thenReturn(torneo);

        reglamentoService.quitar(ORGANIZADOR_ID, TORNEO_ID);

        assertThat(torneo.getReglamentoTexto()).isEqualTo("Reglas");
        verify(almacen, never()).borrar(anyString());
    }

    private static Consumer<ApiException> archivo(ErrorCampo.Codigo codigo) {
        return e -> {
            assertThat(e.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
            assertThat(e.getCodigo()).isEqualTo(CodigoError.VALIDACION);
            assertThat(e.getPropiedades().get("errores")).asInstanceOf(list(ErrorCampo.class))
                    .extracting(ErrorCampo::campo, ErrorCampo::codigo)
                    .containsExactly(tuple("archivo", codigo));
        };
    }
}
