package com.hydra.pica.plataforma_pica.torneo.service;

import static com.hydra.pica.plataforma_pica.torneo.service.DatosDePrueba.error;
import static com.hydra.pica.plataforma_pica.torneo.service.DatosDePrueba.errores;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.Optional;
import com.hydra.pica.plataforma_pica.common.config.TorneoConfig.TorneoProperties;
import com.hydra.pica.plataforma_pica.common.error.ApiException;
import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import com.hydra.pica.plataforma_pica.common.error.ErrorCampo;
import com.hydra.pica.plataforma_pica.control.domain.AccionAuditoria;
import com.hydra.pica.plataforma_pica.control.domain.EntidadAuditoria;
import com.hydra.pica.plataforma_pica.control.service.AuditoriaService;
import com.hydra.pica.plataforma_pica.control.service.ParametrosPlataforma;
import com.hydra.pica.plataforma_pica.inscripcion.domain.EstadoInscripcion;
import com.hydra.pica.plataforma_pica.inscripcion.domain.MotivoCierre;
import com.hydra.pica.plataforma_pica.inscripcion.repository.InscripcionRepository;
import com.hydra.pica.plataforma_pica.inscripcion.service.CierreInscripcion;
import com.hydra.pica.plataforma_pica.partido.service.BracketService;
import com.hydra.pica.plataforma_pica.torneo.domain.EstadoTorneo;
import com.hydra.pica.plataforma_pica.torneo.domain.Reprogramacion;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;
import com.hydra.pica.plataforma_pica.torneo.dto.ReprogramacionDetalle;
import com.hydra.pica.plataforma_pica.torneo.dto.ReprogramacionRequest;
import com.hydra.pica.plataforma_pica.torneo.event.PlazoReprogramacionVencido;
import com.hydra.pica.plataforma_pica.torneo.event.ReprogramacionPorVencer;
import com.hydra.pica.plataforma_pica.torneo.event.TorneoReprogramado;
import com.hydra.pica.plataforma_pica.torneo.repository.ReprogramacionRepository;
import com.hydra.pica.plataforma_pica.torneo.repository.TorneoRepository;
import com.hydra.pica.plataforma_pica.user.repository.UsuarioRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;

/**
 * La reprogramación de un torneo (CR-01, PICA-391): las reglas de las fechas y del estado, y el plazo para rechazar.
 * La plata en custodia y la llave descartada los cubre ReprogramacionTorneoIntegracionTest.
 */
@ExtendWith(MockitoExtension.class)
class ReprogramacionTorneoServiceTest {

    private static final Instant AHORA = Instant.parse("2026-12-01T12:00:00Z");
    private static final Instant RECHAZO = AHORA.plus(5, ChronoUnit.DAYS);
    private static final Instant CIERRE = AHORA.plus(10, ChronoUnit.DAYS);
    private static final Instant INICIO = AHORA.plus(20, ChronoUnit.DAYS);
    private static final Instant FIN = INICIO.plus(1, ChronoUnit.DAYS);
    private static final Long ORGANIZADOR_ID = 1L;
    private static final Long TORNEO_ID = 17L;

    @Mock private TorneosPropios torneosPropios;
    @Mock private TorneoRepository torneoRepository;
    @Mock private ReprogramacionRepository reprogramacionRepository;
    @Mock private InscripcionRepository inscripcionRepository;
    @Mock private UsuarioRepository usuarioRepository;
    @Mock private BracketService bracketService;
    @Mock private CierreInscripcion cierreInscripcion;
    @Mock private AuditoriaService auditoriaService;
    @Mock private ParametrosPlataforma parametrosPlataforma;
    @Mock private ApplicationEventPublisher eventos;

    private final Torneo torneo = DatosDePrueba.torneo(TORNEO_ID, DatosDePrueba.usuario(ORGANIZADOR_ID, "org_reprog"),
            EstadoTorneo.INSCRIPCION_ABIERTA);

    // --- reprogramar ----------------------------------------------------------------------------------

    @ParameterizedTest
    @EnumSource(value = EstadoTorneo.class, names = {"BORRADOR", "FINALIZADO", "CANCELADO", "CANCELACION_EN_REVISION"})
    void soloSeReprogramaConLaInscripcionAbiertaOCerradaOEnCurso(EstadoTorneo estado) {
        torneo.setEstado(estado);
        when(torneosPropios.buscarBloqueado(ORGANIZADOR_ID, TORNEO_ID)).thenReturn(torneo);

        assertThatThrownBy(() -> reprogramar(request()))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.TORNEO_NO_REPROGRAMABLE);
                    assertThat(e.getPropiedades()).containsEntry("estado", estado);
                });
    }

    @Test
    void alReprogramarCambianLasFechasYQuedaAuditadoConElMotivo() {
        when(torneosPropios.buscarBloqueado(ORGANIZADOR_ID, TORNEO_ID)).thenReturn(torneo);
        conMargenYGuardado();

        ReprogramacionDetalle hecha = reprogramar(request());

        assertThat(hecha.fechaInicioNueva()).isEqualTo(INICIO);
        assertThat(hecha.rechazoHasta()).isEqualTo(RECHAZO);
        assertThat(hecha.plazoAbierto()).isTrue();
        assertThat(torneo.getEstado()).isEqualTo(EstadoTorneo.INSCRIPCION_ABIERTA);
        assertThat(torneo.getFechaInicio()).isEqualTo(INICIO);
        assertThat(torneo.getCierreInscripcionEn()).isEqualTo(CIERRE);
        assertThat(auditoria()).containsEntry("motivo", "Lluvia")
                .containsEntry("estadoAnterior", EstadoTorneo.INSCRIPCION_ABIERTA);
        verify(eventos).publishEvent(new TorneoReprogramado(TORNEO_ID, 50L));
    }

    @Test
    void conLaInscripcionCerradaQuedaCerradaYSinLaListaSellada() {
        torneo.setEstado(EstadoTorneo.INSCRIPCION_CERRADA);
        torneo.setListaHash("a".repeat(64));
        torneo.setListaSelladaEn(AHORA.minus(1, ChronoUnit.DAYS));
        torneo.setSemillaRonda(123L);
        torneo.setCompromisoHash("b".repeat(64));
        when(torneosPropios.buscarBloqueado(ORGANIZADOR_ID, TORNEO_ID)).thenReturn(torneo);
        conMargenYGuardado();

        reprogramar(request());

        assertThat(torneo.getEstado()).isEqualTo(EstadoTorneo.INSCRIPCION_CERRADA);
        assertThat(torneo.getListaHash()).isNull();
        assertThat(torneo.getListaSelladaEn()).isNull();
        assertThat(torneo.getSemillaRonda()).isNull();
        assertThat(torneo.getCompromisoHash()).isNull();
        assertThat(auditoria()).containsEntry("listaHash", "a".repeat(64))
                .containsEntry("compromisoHash", "b".repeat(64));
    }

    // --- las fechas -------------------------------------------------------------------------------------

    @Test
    void elMotivoYLasFechasSonObligatorios() {
        when(torneosPropios.buscarBloqueado(ORGANIZADOR_ID, TORNEO_ID)).thenReturn(torneo);

        Throwable error = catchThrowable(() -> reprogramar(new ReprogramacionRequest(null, null, null, null, " ")));

        assertThat(errores(error))
                .containsEntry("motivo", ErrorCampo.Codigo.REQUERIDO)
                .containsEntry("fechaInicio", ErrorCampo.Codigo.REQUERIDO)
                .containsEntry("cierreInscripcion", ErrorCampo.Codigo.REQUERIDO)
                .containsEntry("rechazoHasta", ErrorCampo.Codigo.REQUERIDO);
    }

    @Test
    void elPlazoParaRechazarNoPuedeSerPasado() {
        when(torneosPropios.buscarBloqueado(ORGANIZADOR_ID, TORNEO_ID)).thenReturn(torneo);
        when(parametrosPlataforma.margenCierreInicio()).thenReturn(Duration.ofMinutes(60));

        Throwable error = catchThrowable(() -> reprogramar(new ReprogramacionRequest(INICIO, FIN, CIERRE,
                AHORA.minus(1, ChronoUnit.DAYS), "Lluvia")));

        assertThat(errores(error)).containsEntry("rechazoHasta", ErrorCampo.Codigo.FECHAS_INVALIDAS);
    }

    @Test
    void laInscripcionCierraDespuesDelPlazoParaRechazar() {
        when(torneosPropios.buscarBloqueado(ORGANIZADOR_ID, TORNEO_ID)).thenReturn(torneo);
        when(parametrosPlataforma.margenCierreInicio()).thenReturn(Duration.ofMinutes(60));

        Throwable error = catchThrowable(() -> reprogramar(new ReprogramacionRequest(INICIO, FIN, RECHAZO, RECHAZO,
                "Lluvia")));

        assertThat(errores(error)).containsEntry("cierreInscripcion", ErrorCampo.Codigo.FECHAS_INVALIDAS);
    }

    @Test
    void elFinNoPuedeSerAnteriorAlInicio() {
        when(torneosPropios.buscarBloqueado(ORGANIZADOR_ID, TORNEO_ID)).thenReturn(torneo);
        when(parametrosPlataforma.margenCierreInicio()).thenReturn(Duration.ofMinutes(60));

        Throwable error = catchThrowable(() -> reprogramar(new ReprogramacionRequest(INICIO,
                INICIO.minus(1, ChronoUnit.HOURS), CIERRE, RECHAZO, "Lluvia")));

        assertThat(errores(error)).containsEntry("fechaFin", ErrorCampo.Codigo.FECHAS_INVALIDAS);
    }

    @Test
    void elCierreRespetaElMargenAntesDelInicio() {
        when(torneosPropios.buscarBloqueado(ORGANIZADOR_ID, TORNEO_ID)).thenReturn(torneo);
        when(parametrosPlataforma.margenCierreInicio()).thenReturn(Duration.ofMinutes(60));

        Throwable error = catchThrowable(() -> reprogramar(new ReprogramacionRequest(CIERRE, null, CIERRE, RECHAZO,
                "Lluvia")));

        assertThat(errores(error)).containsEntry("cierreInscripcion", ErrorCampo.Codigo.FECHAS_INVALIDAS);
    }

    @Test
    void sinValidarFechasSeReprogramaConFechasPasadas() {
        Instant haceUnDia = AHORA.minus(1, ChronoUnit.DAYS);
        Instant haceUnaSemana = AHORA.minus(7, ChronoUnit.DAYS);
        when(torneosPropios.buscarBloqueado(ORGANIZADOR_ID, TORNEO_ID)).thenReturn(torneo);
        conMargenYGuardado();

        ReprogramacionDetalle hecha = servicio(true).reprogramar(ORGANIZADOR_ID, TORNEO_ID,
                new ReprogramacionRequest(haceUnDia, null, haceUnaSemana, haceUnaSemana, "Lluvia"));

        assertThat(hecha.fechaInicioNueva()).isEqualTo(haceUnDia);
        assertThat(hecha.rechazoHasta()).isEqualTo(haceUnaSemana);
    }

    @Test
    void sinValidarFechasElOrdenSeSigueExigiendo() {
        Instant haceUnDia = AHORA.minus(1, ChronoUnit.DAYS);
        Instant haceUnaSemana = AHORA.minus(7, ChronoUnit.DAYS);
        when(torneosPropios.buscarBloqueado(ORGANIZADOR_ID, TORNEO_ID)).thenReturn(torneo);
        when(parametrosPlataforma.margenCierreInicio()).thenReturn(Duration.ofMinutes(60));

        Throwable error = catchThrowable(() -> servicio(true).reprogramar(ORGANIZADOR_ID, TORNEO_ID,
                new ReprogramacionRequest(haceUnDia, haceUnaSemana, haceUnaSemana, haceUnaSemana, "Lluvia")));

        assertThat(errores(error)).containsEntry("fechaFin", ErrorCampo.Codigo.FECHAS_INVALIDAS);
    }

    // --- el historial ------------------------------------------------------------------------------------

    @Test
    void elHistorialDeUnBorradorNoExiste() {
        torneo.setEstado(EstadoTorneo.BORRADOR);
        when(torneoRepository.findByIdAndEliminadoEnIsNull(TORNEO_ID)).thenReturn(Optional.of(torneo));

        assertThatThrownBy(() -> servicio(false).historial(TORNEO_ID))
                .isInstanceOfSatisfying(ApiException.class, error(HttpStatus.NOT_FOUND, CodigoError.TORNEO_NO_ENCONTRADO));
    }

    // --- al vencer el plazo ----------------------------------------------------------------------------

    @Test
    void conElCupoCompletoAlVencerElPlazoSeCierraLaInscripcion() {
        torneo.setCupoMaximo(4);
        Reprogramacion reprogramacion = conPlazoHasta(AHORA.minus(1, ChronoUnit.MINUTES));
        when(inscripcionRepository.countByTorneoIdAndEstado(TORNEO_ID, EstadoInscripcion.CONFIRMADA)).thenReturn(4L);

        boolean resuelto = servicio(false).resolverPlazoSiVencio(TORNEO_ID, AHORA);

        assertThat(resuelto).isTrue();
        assertThat(reprogramacion.getPlazoProcesadoEn()).isEqualTo(AHORA);
        verify(cierreInscripcion).cerrar(torneo, MotivoCierre.CUPO, null);
        verify(eventos).publishEvent(new PlazoReprogramacionVencido(TORNEO_ID, 50L));
    }

    @Test
    void unPlazoQueNoVencioNoSeResuelve() {
        Reprogramacion reprogramacion = conPlazoHasta(AHORA.plus(1, ChronoUnit.MINUTES));

        boolean resuelto = servicio(false).resolverPlazoSiVencio(TORNEO_ID, AHORA);

        assertThat(resuelto).isFalse();
        assertThat(reprogramacion.getPlazoProcesadoEn()).isNull();
    }

    // --- el recordatorio antes del plazo -------------------------------------------------------------

    @Test
    void lejosDelPlazoNoSeMandaElRecordatorio() {
        Reprogramacion reprogramacion = conPlazoHasta(AHORA.plus(3, ChronoUnit.DAYS));

        boolean recordado = servicio(false).recordarSiFaltaPoco(TORNEO_ID, AHORA);

        assertThat(recordado).isFalse();
        assertThat(reprogramacion.getRecordatorioEnviadoEn()).isNull();
        verify(reprogramacionRepository, never()).saveAndFlush(any());
        verifyNoInteractions(eventos);
    }

    @Test
    void aMenosDeUnDiaDelPlazoSeMandaElRecordatorio() {
        Reprogramacion reprogramacion = conPlazoHasta(AHORA.plus(23, ChronoUnit.HOURS));

        boolean recordado = servicio(false).recordarSiFaltaPoco(TORNEO_ID, AHORA);

        assertThat(recordado).isTrue();
        assertThat(reprogramacion.getRecordatorioEnviadoEn()).isEqualTo(AHORA);
        verify(eventos).publishEvent(new ReprogramacionPorVencer(TORNEO_ID, 50L));
    }

    // --- ayudas -----------------------------------------------------------------------------------------

    private ReprogramacionTorneoService servicio(boolean sinValidarFechas) {
        return new ReprogramacionTorneoService(torneosPropios, torneoRepository, reprogramacionRepository,
                inscripcionRepository, usuarioRepository, bracketService, cierreInscripcion, auditoriaService,
                parametrosPlataforma, new TorneoProperties(64, sinValidarFechas), eventos,
                Clock.fixed(AHORA, ZoneOffset.UTC));
    }

    private ReprogramacionDetalle reprogramar(ReprogramacionRequest request) {
        return servicio(false).reprogramar(ORGANIZADOR_ID, TORNEO_ID, request);
    }

    private static ReprogramacionRequest request() {
        return new ReprogramacionRequest(INICIO, FIN, CIERRE, RECHAZO, "Lluvia");
    }

    /** El margen de 60 minutos y la reprogramación que se guarda con su id. */
    private void conMargenYGuardado() {
        when(parametrosPlataforma.margenCierreInicio()).thenReturn(Duration.ofMinutes(60));
        when(reprogramacionRepository.saveAndFlush(any(Reprogramacion.class))).thenAnswer(i -> {
            Reprogramacion reprogramacion = i.getArgument(0);
            DatosDePrueba.id(reprogramacion, 50L);
            return reprogramacion;
        });
    }

    private Reprogramacion conPlazoHasta(Instant rechazoHasta) {
        Reprogramacion reprogramacion = new Reprogramacion();
        DatosDePrueba.id(reprogramacion, 50L);
        reprogramacion.setTorneo(torneo);
        reprogramacion.setRechazoHasta(rechazoHasta);
        when(torneoRepository.buscarBloqueado(TORNEO_ID)).thenReturn(Optional.of(torneo));
        when(reprogramacionRepository.findByTorneoIdAndPlazoProcesadoEnIsNull(TORNEO_ID))
                .thenReturn(Optional.of(reprogramacion));
        return reprogramacion;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> auditoria() {
        ArgumentCaptor<Map<String, Object>> detalle = ArgumentCaptor.forClass(Map.class);
        verify(auditoriaService).registrar(eq(ORGANIZADOR_ID), eq(AccionAuditoria.REPROGRAMACION),
                eq(EntidadAuditoria.TORNEO), eq("17"), detalle.capture());
        return detalle.getValue();
    }
}
