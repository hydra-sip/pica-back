package com.hydra.pica.plataforma_pica.torneo.service;

import static com.hydra.pica.plataforma_pica.torneo.service.DatosDePrueba.error;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import com.hydra.pica.plataforma_pica.billetera.service.Reintegrador;
import com.hydra.pica.plataforma_pica.common.almacenamiento.AlmacenArchivos;
import com.hydra.pica.plataforma_pica.common.error.ApiException;
import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import com.hydra.pica.plataforma_pica.common.error.ErrorCampo;
import com.hydra.pica.plataforma_pica.control.domain.AccionAuditoria;
import com.hydra.pica.plataforma_pica.control.domain.EntidadAuditoria;
import com.hydra.pica.plataforma_pica.control.service.AuditoriaService;
import com.hydra.pica.plataforma_pica.torneo.domain.Cancelacion;
import com.hydra.pica.plataforma_pica.torneo.domain.EstadoCancelacion;
import com.hydra.pica.plataforma_pica.torneo.domain.EstadoTorneo;
import com.hydra.pica.plataforma_pica.torneo.domain.GastoCancelacion;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;
import com.hydra.pica.plataforma_pica.torneo.dto.ResolucionCancelacion;
import com.hydra.pica.plataforma_pica.torneo.event.CancelacionResuelta;
import com.hydra.pica.plataforma_pica.torneo.repository.CancelacionRepository;
import com.hydra.pica.plataforma_pica.torneo.repository.GastoCancelacionRepository;
import com.hydra.pica.plataforma_pica.torneo.repository.TorneoRepository;
import com.hydra.pica.plataforma_pica.user.domain.Usuario;
import com.hydra.pica.plataforma_pica.user.repository.UsuarioRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;

/** Soporte revisa una cancelación con gastos (HU-605, T605-2). */
@ExtendWith(MockitoExtension.class)
class RevisionCancelacionServiceTest {

    private static final Instant AHORA = Instant.parse("2026-12-01T12:00:00Z");
    private static final Long ORGANIZADOR_ID = 1L;
    private static final Long SOPORTE_ID = 2L;
    private static final Long TORNEO_ID = 17L;

    @Mock private TorneoRepository torneoRepository;
    @Mock private CancelacionRepository cancelacionRepository;
    @Mock private UsuarioRepository usuarioRepository;
    @Mock private GastoCancelacionRepository gastoCancelacionRepository;
    @Mock private CierreDeCancelacion cierreDeCancelacion;
    @Mock private AlmacenArchivos almacen;
    @Mock private ApplicationEventPublisher eventos;
    @Mock private AuditoriaService auditoriaService;
    @Spy private Clock clock = Clock.fixed(AHORA, ZoneOffset.UTC);

    @InjectMocks private RevisionCancelacionService revisionService;

    private final Torneo torneo = DatosDePrueba.torneo(TORNEO_ID, DatosDePrueba.usuario(ORGANIZADOR_ID, "org_rev"),
            EstadoTorneo.CANCELACION_EN_REVISION);
    private final Usuario soporte = DatosDePrueba.usuario(SOPORTE_ID, "sop_rev");

    @Test
    void sinMotivoNoSeRechaza() {
        assertThatThrownBy(() -> revisionService.rechazar(SOPORTE_ID, TORNEO_ID, " "))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.VALIDACION);
                    assertThat(e.getPropiedades().get("errores")).isEqualTo(List.of(
                            new ErrorCampo("motivo", ErrorCampo.Codigo.REQUERIDO, "Indicá el motivo del rechazo")));
                });
    }

    @Test
    void elMotivoDelRechazoTieneHasta500Caracteres() {
        assertThatThrownBy(() -> revisionService.rechazar(SOPORTE_ID, TORNEO_ID, "x".repeat(501)))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getPropiedades().get("errores"))
                        .isEqualTo(List.of(new ErrorCampo("motivo", ErrorCampo.Codigo.LONGITUD, "Hasta 500 caracteres"))));
    }

    @Test
    void elOrganizadorNoRevisaSuPropiaCancelacion() {
        enRevision(EstadoCancelacion.EN_REVISION);

        assertThatThrownBy(() -> revisionService.rechazar(ORGANIZADOR_ID, TORNEO_ID, "No corresponde"))
                .isInstanceOfSatisfying(ApiException.class, error(HttpStatus.CONFLICT, CodigoError.CANCELACION_PROPIA));
    }

    @Test
    void elOrganizadorTampocoAprueba() {
        enRevision(EstadoCancelacion.EN_REVISION);

        assertThatThrownBy(() -> revisionService.aprobar(ORGANIZADOR_ID, TORNEO_ID))
                .isInstanceOfSatisfying(ApiException.class, error(HttpStatus.CONFLICT, CodigoError.CANCELACION_PROPIA));
    }

    @ParameterizedTest
    @EnumSource(value = EstadoCancelacion.class, names = "EN_REVISION", mode = EnumSource.Mode.EXCLUDE)
    void unaCancelacionResueltaOAutomaticaNoSeRevisa(EstadoCancelacion estado) {
        torneo.setEstado(EstadoTorneo.CANCELADO);
        enRevision(estado);

        assertThatThrownBy(() -> revisionService.rechazar(SOPORTE_ID, TORNEO_ID, "Otra vez"))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.CANCELACION_YA_RESUELTA);
                    assertThat(e.getPropiedades()).containsEntry("estado", estado);
                });
    }

    @Test
    void unaCancelacionAprobadaNoSeVuelveAAprobar() {
        torneo.setEstado(EstadoTorneo.CANCELADO);
        enRevision(EstadoCancelacion.APROBADA);

        assertThatThrownBy(() -> revisionService.aprobar(SOPORTE_ID, TORNEO_ID))
                .isInstanceOfSatisfying(ApiException.class,
                        error(HttpStatus.CONFLICT, CodigoError.CANCELACION_YA_RESUELTA));
    }

    @Test
    void unTorneoSinCancelacionNoSeEncuentra() {
        torneo.setEstado(EstadoTorneo.INSCRIPCION_ABIERTA);
        when(torneoRepository.buscarBloqueado(TORNEO_ID)).thenReturn(Optional.of(torneo));
        when(cancelacionRepository.findByTorneoId(TORNEO_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> revisionService.rechazar(SOPORTE_ID, TORNEO_ID, "No corresponde"))
                .isInstanceOfSatisfying(ApiException.class,
                        error(HttpStatus.NOT_FOUND, CodigoError.CANCELACION_NO_ENCONTRADA));
    }

    @Test
    void alAprobarLaCancelacionQuedaAprobadaConQuienLaRevisoYElOrganizadorCobraLosGastos() {
        Cancelacion cancelacion = enRevision(EstadoCancelacion.EN_REVISION);
        when(gastoCancelacionRepository.totalDeLaCancelacion(40L)).thenReturn(new BigDecimal("450.50"));
        when(usuarioRepository.getReferenceById(SOPORTE_ID)).thenReturn(soporte);
        when(cierreDeCancelacion.cerrar(torneo, new Reintegrador.Retencion(ORGANIZADOR_ID, new BigDecimal("450.50"))))
                .thenReturn(new BigDecimal("2849.50"));

        ResolucionCancelacion resolucion = revisionService.aprobar(SOPORTE_ID, TORNEO_ID);

        assertThat(resolucion).isEqualTo(new ResolucionCancelacion(TORNEO_ID, "APROBADA", new BigDecimal("2849.50"),
                new BigDecimal("450.50"), new BigDecimal("450.50")));
        assertThat(cancelacion.getEstado()).isEqualTo(EstadoCancelacion.APROBADA);
        assertThat(cancelacion.getRevisor()).isEqualTo(soporte);
        assertThat(cancelacion.getRevisadaEn()).isEqualTo(AHORA);
        assertThat(cancelacion.getMotivoRechazo()).isNull();
        verify(cancelacionRepository).saveAndFlush(cancelacion);
        verify(eventos).publishEvent(new CancelacionResuelta(TORNEO_ID));
    }

    @Test
    void alRechazarLaCancelacionQuedaRechazadaConElMotivoYAuditada() {
        Cancelacion cancelacion = enRevision(EstadoCancelacion.EN_REVISION);
        when(usuarioRepository.getReferenceById(SOPORTE_ID)).thenReturn(soporte);
        when(cierreDeCancelacion.cerrar(torneo)).thenReturn(new BigDecimal("3300.00"));

        ResolucionCancelacion resolucion = revisionService.rechazar(SOPORTE_ID, TORNEO_ID,
                " Los comprobantes no son del torneo ");

        assertThat(resolucion).isEqualTo(new ResolucionCancelacion(TORNEO_ID, "RECHAZADA", new BigDecimal("3300.00"),
                BigDecimal.ZERO, BigDecimal.ZERO));
        assertThat(cancelacion.getEstado()).isEqualTo(EstadoCancelacion.RECHAZADA);
        assertThat(cancelacion.getMotivoRechazo()).isEqualTo("Los comprobantes no son del torneo");
        assertThat(cancelacion.getRevisor()).isEqualTo(soporte);
        assertThat(cancelacion.getRevisadaEn()).isEqualTo(AHORA);
        assertThat(auditoria()).containsEntry("estado", EstadoCancelacion.RECHAZADA)
                .containsEntry("motivoRechazo", "Los comprobantes no son del torneo")
                .containsEntry("reintegrado", new BigDecimal("3300.00"))
                .containsEntry("alOrganizador", BigDecimal.ZERO);
        verify(eventos).publishEvent(new CancelacionResuelta(TORNEO_ID));
    }

    @Test
    void elComprobanteDeUnGastoDeOtraCancelacionNoSeEncuentra() {
        Torneo otro = DatosDePrueba.torneo(18L, null, EstadoTorneo.CANCELACION_EN_REVISION);
        Cancelacion deOtro = new Cancelacion();
        deOtro.setTorneo(otro);
        GastoCancelacion gasto = new GastoCancelacion();
        gasto.setCancelacion(deOtro);
        when(gastoCancelacionRepository.findById(5L)).thenReturn(Optional.of(gasto));

        assertThatThrownBy(() -> revisionService.comprobante(TORNEO_ID, 5L))
                .isInstanceOfSatisfying(ApiException.class,
                        error(HttpStatus.NOT_FOUND, CodigoError.COMPROBANTE_NO_ENCONTRADO));
    }

    @Test
    void unGastoQueNoExisteNoTieneComprobante() {
        when(gastoCancelacionRepository.findById(999_999L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> revisionService.comprobante(TORNEO_ID, 999_999L))
                .isInstanceOfSatisfying(ApiException.class,
                        error(HttpStatus.NOT_FOUND, CodigoError.COMPROBANTE_NO_ENCONTRADO));
    }

    /** El torneo bloqueado con su cancelación en ese estado. */
    private Cancelacion enRevision(EstadoCancelacion estado) {
        Cancelacion cancelacion = new Cancelacion();
        DatosDePrueba.id(cancelacion, 40L);
        cancelacion.setTorneo(torneo);
        cancelacion.setEstado(estado);
        when(torneoRepository.buscarBloqueado(TORNEO_ID)).thenReturn(Optional.of(torneo));
        when(cancelacionRepository.findByTorneoId(TORNEO_ID)).thenReturn(Optional.of(cancelacion));
        return cancelacion;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> auditoria() {
        ArgumentCaptor<Map<String, Object>> detalle = ArgumentCaptor.forClass(Map.class);
        verify(auditoriaService).registrar(eq(SOPORTE_ID), eq(AccionAuditoria.CANCELACION), eq(EntidadAuditoria.TORNEO),
                eq("17"), detalle.capture());
        return detalle.getValue();
    }
}
