package com.hydra.pica.plataforma_pica.notificacion.aviso;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import com.hydra.pica.plataforma_pica.equipo.repository.NominaRepository;
import com.hydra.pica.plataforma_pica.inscripcion.domain.EstadoInscripcion;
import com.hydra.pica.plataforma_pica.inscripcion.repository.InscripcionRepository;
import com.hydra.pica.plataforma_pica.notificacion.domain.TipoNotificacion;
import com.hydra.pica.plataforma_pica.notificacion.service.NotificacionService;
import com.hydra.pica.plataforma_pica.torneo.domain.EstadoTorneo;
import com.hydra.pica.plataforma_pica.torneo.domain.Reprogramacion;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;
import com.hydra.pica.plataforma_pica.torneo.event.PlazoReprogramacionVencido;
import com.hydra.pica.plataforma_pica.torneo.event.ReprogramacionPorVencer;
import com.hydra.pica.plataforma_pica.torneo.event.ReprogramacionRechazada;
import com.hydra.pica.plataforma_pica.torneo.repository.ReprogramacionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * Los avisos de la reprogramación (CR-01-4). La fecha pasó al 30/03 a las 18:00 y se pueden bajar hasta el 14/03 a
 * las 23:59 (hora de Argentina); la inscripción reabre hasta el 20/03.
 */
@ExtendWith(MockitoExtension.class)
class AvisosDeReprogramacionTest {

    private static final Map<String, Object> DATOS =
            Map.of("torneoId", 1L, "reprogramacionId", 5L, "rechazoHasta", "2031-03-15T02:59:00Z");

    @Mock private ReprogramacionRepository reprogramacionRepository;
    @Mock private InscripcionRepository inscripcionRepository;
    @Mock private NominaRepository nominaRepository;
    @Mock private NotificacionService notificacionService;
    @Mock private PlatformTransactionManager transacciones;

    private AvisosDeReprogramacion avisos;
    private Torneo torneo;
    private Reprogramacion reprogramacion;

    @BeforeEach
    void reprogramado() {
        avisos = new AvisosDeReprogramacion(reprogramacionRepository, inscripcionRepository,
                new AvisosDePartido(nominaRepository, notificacionService), transacciones);
        torneo = Entidades.torneo(Entidades.usuario(9L, "org"));
        torneo.setEstado(EstadoTorneo.INSCRIPCION_ABIERTA);
        torneo.setCierreInscripcionEn(Instant.parse("2031-03-20T03:00:00Z"));
        reprogramacion = new Reprogramacion();
        ReflectionTestUtils.setField(reprogramacion, "id", 5L);
        reprogramacion.setTorneo(torneo);
        reprogramacion.setFechaInicioAnterior(Instant.parse("2031-03-10T21:00:00Z"));
        reprogramacion.setFechaInicioNueva(Instant.parse("2031-03-30T21:00:00Z"));
        reprogramacion.setRechazoHasta(Instant.parse("2031-03-15T02:59:00Z"));
        reprogramacion.setCierreInscripcionNuevo(Instant.parse("2031-03-20T03:00:00Z"));
        reprogramacion.setMotivo("Lluvia");
        ReflectionTestUtils.setField(reprogramacion, "creadaEn", Instant.parse("2031-03-01T12:00:00Z"));
    }

    @Test
    void elRecordatorioNoLlegaAQuienSeInscribioDespues() {
        when(reprogramacionRepository.findById(5L)).thenReturn(Optional.of(reprogramacion));
        when(inscripcionRepository.findByTorneoIdAndEstadoInOrderByIdAsc(1L, List.of(EstadoInscripcion.CONFIRMADA)))
                .thenReturn(List.of(
                        Entidades.inscripcion(101L, torneo, Entidades.usuario(1L, "antes"),
                                Instant.parse("2031-02-20T12:00:00Z")),
                        Entidades.inscripcion(102L, torneo, Entidades.usuario(2L, "despues"),
                                Instant.parse("2031-03-02T12:00:00Z"))));

        avisos.alFaltarPoco(new ReprogramacionPorVencer(1L, 5L));

        verify(notificacionService).notificar(1L, TipoNotificacion.REPROGRAMACION_POR_VENCER,
                "Último día para bajarte de Copa Test", "El plazo para bajarte de Copa Test vence el 14/03 a las 23:59."
                        + " Si la nueva fecha (30/03 a las 18:00) no te sirve, quien hizo la inscripción puede bajarse"
                        + " desde PICA hasta entonces. Si no hacés nada, seguís inscripto.", "/torneos/copa-test", DATOS);
        verifyNoMoreInteractions(notificacionService);
    }

    @Test
    void bajoElMinimoAvisaAlOrganizador() {
        when(reprogramacionRepository.findById(5L)).thenReturn(Optional.of(reprogramacion));
        when(inscripcionRepository.countByTorneoIdAndEstado(1L, EstadoInscripcion.CONFIRMADA)).thenReturn(1L);

        avisos.alRechazar(new ReprogramacionRechazada(1L, 5L, 101L, true));

        verify(notificacionService).notificar(9L, TipoNotificacion.INSCRIPTOS_BAJO_EL_MINIMO,
                "Copa Test quedó por debajo del mínimo", "Con las bajas por la nueva fecha, Copa Test quedó por debajo"
                        + " del mínimo para jugar: inscripciones confirmadas, 1; hacen falta 2. El torneo no se cancela"
                        + " solo: cuando venza el plazo (14/03 a las 23:59) la inscripción se abre hasta el 20/03 a las"
                        + " 00:00 para que se anote más gente, o podés cancelarlo.", "/torneos/copa-test", DATOS);
    }

    @Test
    void unaBajaQueNoLoDejaBajoElMinimoNoAvisa() {
        avisos.alRechazar(new ReprogramacionRechazada(1L, 5L, 101L, false));

        verifyNoInteractions(notificacionService, reprogramacionRepository);
    }

    @ParameterizedTest
    @MethodSource("plazosVencidos")
    void alVencerElPlazoAvisaAlOrganizador(int rechazos, EstadoTorneo estado, String cuerpo) {
        when(reprogramacionRepository.findById(5L)).thenReturn(Optional.of(reprogramacion));
        reprogramacion.setRechazos(rechazos);
        torneo.setEstado(estado);
        when(inscripcionRepository.countByTorneoIdAndEstado(1L, EstadoInscripcion.CONFIRMADA)).thenReturn(1L);

        avisos.alVencerElPlazo(new PlazoReprogramacionVencido(1L, 5L));

        verify(notificacionService).notificar(9L, TipoNotificacion.REPROGRAMACION_RESUELTA,
                "Terminó el plazo de la nueva fecha de Copa Test", cuerpo, "/torneos/copa-test", DATOS);
    }

    static Stream<Arguments> plazosVencidos() {
        String vencio = "Venció el plazo para rechazar la nueva fecha de Copa Test. ";
        return Stream.of(
                Arguments.of(1, EstadoTorneo.INSCRIPCION_ABIERTA, vencio + "Se bajó 1 inscripción por la nueva fecha."
                        + " Inscripciones confirmadas: 1. La inscripción está abierta hasta el 20/03 a las 00:00 para"
                        + " ocupar los lugares libres."),
                Arguments.of(0, EstadoTorneo.INSCRIPCION_CERRADA, vencio + "Nadie se bajó por la nueva fecha."
                        + " Inscripciones confirmadas: 1. El cupo está completo: la inscripción quedó cerrada y ya"
                        + " podés generar la llave."),
                Arguments.of(3, EstadoTorneo.EN_CURSO, vencio + "Se bajaron 3 inscripciones por la nueva fecha."
                        + " Inscripciones confirmadas: 1."));
    }
}
