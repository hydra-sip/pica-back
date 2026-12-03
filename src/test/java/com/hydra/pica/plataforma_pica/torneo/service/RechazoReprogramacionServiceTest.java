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
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.Optional;
import com.hydra.pica.plataforma_pica.billetera.service.Reintegrador;
import com.hydra.pica.plataforma_pica.common.error.ApiException;
import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import com.hydra.pica.plataforma_pica.control.domain.AccionAuditoria;
import com.hydra.pica.plataforma_pica.control.domain.EntidadAuditoria;
import com.hydra.pica.plataforma_pica.control.service.AuditoriaService;
import com.hydra.pica.plataforma_pica.equipo.repository.NominaRepository;
import com.hydra.pica.plataforma_pica.inscripcion.domain.EstadoInscripcion;
import com.hydra.pica.plataforma_pica.inscripcion.domain.Inscripcion;
import com.hydra.pica.plataforma_pica.inscripcion.repository.InscripcionRepository;
import com.hydra.pica.plataforma_pica.torneo.domain.EstadoTorneo;
import com.hydra.pica.plataforma_pica.torneo.domain.Reprogramacion;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;
import com.hydra.pica.plataforma_pica.torneo.dto.RechazoReprogramacion;
import com.hydra.pica.plataforma_pica.torneo.event.ReprogramacionRechazada;
import com.hydra.pica.plataforma_pica.torneo.repository.ReprogramacionRepository;
import com.hydra.pica.plataforma_pica.torneo.repository.TorneoRepository;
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
import org.springframework.test.util.ReflectionTestUtils;

/** El inscripto que no puede en la nueva fecha se baja dentro del plazo (CR-01-3, PICA-392). */
@ExtendWith(MockitoExtension.class)
class RechazoReprogramacionServiceTest {

    private static final Instant AHORA = Instant.parse("2026-12-01T12:00:00Z");
    private static final Long JUGADOR_ID = 7L;
    private static final Long TORNEO_ID = 17L;
    private static final Long INSCRIPCION_ID = 31L;

    @Mock private InscripcionRepository inscripcionRepository;
    @Mock private NominaRepository nominaRepository;
    @Mock private TorneoRepository torneoRepository;
    @Mock private ReprogramacionRepository reprogramacionRepository;
    @Mock private Reintegrador reintegrador;
    @Mock private AuditoriaService auditoriaService;
    @Mock private ApplicationEventPublisher eventos;
    @Spy private Clock clock = Clock.fixed(AHORA, ZoneOffset.UTC);

    @InjectMocks private RechazoReprogramacionService rechazoService;

    private final Torneo torneo = DatosDePrueba.torneo(TORNEO_ID, null, EstadoTorneo.INSCRIPCION_ABIERTA);
    private final Inscripcion inscripcion = new Inscripcion();
    private final Reprogramacion reprogramacion = new Reprogramacion();

    @ParameterizedTest
    @EnumSource(value = EstadoInscripcion.class, names = {"PENDIENTE_PAGO", "CANCELADA", "REINTEGRADA"})
    void soloSeRechazaLaNuevaFechaConUnaInscripcionConfirmada(EstadoInscripcion estado) {
        inscripcion.setEstado(estado);
        propia();

        assertThatThrownBy(this::rechazar)
                .isInstanceOfSatisfying(ApiException.class,
                        error(HttpStatus.CONFLICT, CodigoError.INSCRIPCION_NO_EDITABLE));
    }

    @Test
    void fueraDelPlazoNoSeRechaza() {
        propia();
        conPlazoHasta(AHORA.minus(1, ChronoUnit.MINUTES));

        assertThatThrownBy(this::rechazar)
                .isInstanceOfSatisfying(ApiException.class,
                        error(HttpStatus.CONFLICT, CodigoError.PLAZO_RECHAZO_VENCIDO));
    }

    @Test
    void quienSeInscribioConLaNuevaFechaYaPublicadaNoLaPuedeRechazar() {
        ReflectionTestUtils.setField(inscripcion, "creadoEn", AHORA.minus(1, ChronoUnit.HOURS));
        propia();
        conPlazoHasta(AHORA.plus(5, ChronoUnit.DAYS));
        reprogramacion.setCreadaEn(AHORA.minus(2, ChronoUnit.HOURS));

        assertThatThrownBy(this::rechazar)
                .isInstanceOfSatisfying(ApiException.class,
                        error(HttpStatus.CONFLICT, CodigoError.INSCRIPCION_POSTERIOR_A_REPROGRAMACION));
    }

    @Test
    void dentroDelPlazoLiberaElLugarYQuedaEnLaAuditoria() {
        dentroDelPlazo(2L);

        RechazoReprogramacion rechazo = rechazar();

        assertThat(rechazo).isEqualTo(new RechazoReprogramacion(INSCRIPCION_ID, TORNEO_ID, "REINTEGRADA",
                new BigDecimal("1000.00")));
        assertThat(inscripcion.getEstado()).isEqualTo(EstadoInscripcion.REINTEGRADA);
        assertThat(reprogramacion.getRechazos()).isEqualTo(1);
        assertThat(auditoria()).containsEntry("bajoElMinimo", false)
                .containsEntry("reintegrado", new BigDecimal("1000.00"))
                .containsEntry("confirmadas", 2L);
        verify(eventos).publishEvent(new ReprogramacionRechazada(TORNEO_ID, 50L, INSCRIPCION_ID, false));
    }

    @Test
    void siQuedanMenosQueElMinimoSeAvisaPeroNoSeCancela() {
        dentroDelPlazo(1L);

        rechazar();

        assertThat(torneo.getEstado()).isEqualTo(EstadoTorneo.INSCRIPCION_ABIERTA);
        assertThat(auditoria()).containsEntry("bajoElMinimo", true);
        verify(eventos).publishEvent(new ReprogramacionRechazada(TORNEO_ID, 50L, INSCRIPCION_ID, true));
    }

    private RechazoReprogramacion rechazar() {
        return rechazoService.rechazar(JUGADOR_ID, INSCRIPCION_ID);
    }

    /** La inscripción es del jugador, con el torneo bloqueado. */
    private void propia() {
        DatosDePrueba.id(inscripcion, INSCRIPCION_ID);
        inscripcion.setTorneo(torneo);
        when(inscripcionRepository.torneoIdDeInscripcionPropia(INSCRIPCION_ID, JUGADOR_ID))
                .thenReturn(Optional.of(TORNEO_ID));
        when(torneoRepository.buscarBloqueado(TORNEO_ID)).thenReturn(Optional.of(torneo));
        when(inscripcionRepository.findById(INSCRIPCION_ID)).thenReturn(Optional.of(inscripcion));
    }

    private void conPlazoHasta(Instant rechazoHasta) {
        DatosDePrueba.id(reprogramacion, 50L);
        reprogramacion.setTorneo(torneo);
        reprogramacion.setRechazoHasta(rechazoHasta);
        inscripcion.setEstado(EstadoInscripcion.CONFIRMADA);
        when(reprogramacionRepository.findByTorneoIdAndPlazoProcesadoEnIsNull(TORNEO_ID))
                .thenReturn(Optional.of(reprogramacion));
    }

    /** Una confirmada anterior a la reprogramación, con el plazo abierto; quedan {@code confirmadas} después. */
    private void dentroDelPlazo(long confirmadas) {
        ReflectionTestUtils.setField(inscripcion, "creadoEn", AHORA.minus(10, ChronoUnit.DAYS));
        propia();
        conPlazoHasta(AHORA.plus(5, ChronoUnit.DAYS));
        reprogramacion.setCreadaEn(AHORA.minus(1, ChronoUnit.DAYS));
        when(reintegrador.reintegrarInscripcion(eq(TORNEO_ID), eq(INSCRIPCION_ID), eq("reint-t17-reprog-31"),
                eq("Reintegro de la inscripción al torneo Torneo 17: la nueva fecha no te sirve")))
                .thenReturn(new BigDecimal("1000.00"));
        when(inscripcionRepository.countByTorneoIdAndEstado(TORNEO_ID, EstadoInscripcion.CONFIRMADA))
                .thenReturn(confirmadas);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> auditoria() {
        ArgumentCaptor<Map<String, Object>> detalle = ArgumentCaptor.forClass(Map.class);
        verify(auditoriaService).registrar(eq(JUGADOR_ID), eq(AccionAuditoria.REPROGRAMACION),
                eq(EntidadAuditoria.INSCRIPCION), eq("31"), detalle.capture());
        return detalle.getValue();
    }
}
