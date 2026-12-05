package com.hydra.pica.plataforma_pica.realtime.listener;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.stream.Stream;

import com.hydra.pica.plataforma_pica.partido.dto.BracketTorneo;
import com.hydra.pica.plataforma_pica.partido.event.ResultadoConfirmado;
import com.hydra.pica.plataforma_pica.inscripcion.event.InscripcionPagada;
import com.hydra.pica.plataforma_pica.partido.event.CheckinHecho;
import com.hydra.pica.plataforma_pica.partido.event.PartidoSinPresentes;
import com.hydra.pica.plataforma_pica.partido.event.ResultadoCargado;
import com.hydra.pica.plataforma_pica.partido.event.ResultadoObjetado;
import com.hydra.pica.plataforma_pica.partido.service.BracketService;
import com.hydra.pica.plataforma_pica.realtime.dto.EventoRifaMessage;
import com.hydra.pica.plataforma_pica.realtime.dto.EventoTorneoMessage;
import com.hydra.pica.plataforma_pica.realtime.service.RealtimeNotifier;
import com.hydra.pica.plataforma_pica.rifa.domain.EstadoNumero;
import com.hydra.pica.plataforma_pica.rifa.domain.EstadoRifa;
import com.hydra.pica.plataforma_pica.rifa.domain.Rifa;
import com.hydra.pica.plataforma_pica.rifa.dto.DecisionReclamo;
import com.hydra.pica.plataforma_pica.rifa.domain.EstadoReclamo;
import com.hydra.pica.plataforma_pica.rifa.event.FondosReclamoLiberados;
import com.hydra.pica.plataforma_pica.rifa.event.NumerosVendidos;
import com.hydra.pica.plataforma_pica.rifa.event.ReclamoRifaResuelto;
import com.hydra.pica.plataforma_pica.rifa.event.ReservaRifaCambiada;
import com.hydra.pica.plataforma_pica.rifa.event.RifaCancelada;
import com.hydra.pica.plataforma_pica.rifa.event.RifaSorteada;
import com.hydra.pica.plataforma_pica.rifa.event.VentaRifaCerrada;
import com.hydra.pica.plataforma_pica.rifa.repository.NumeroRepository;
import com.hydra.pica.plataforma_pica.rifa.repository.RifaRepository;
import com.hydra.pica.plataforma_pica.torneo.domain.EstadoDesignacion;
import com.hydra.pica.plataforma_pica.torneo.domain.EstadoTorneo;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;
import com.hydra.pica.plataforma_pica.torneo.event.DesignacionRespondida;
import com.hydra.pica.plataforma_pica.torneo.event.ReprogramacionRechazada;
import com.hydra.pica.plataforma_pica.torneo.event.TorneoEstadoCambiado;
import com.hydra.pica.plataforma_pica.torneo.event.TorneoReprogramado;
import com.hydra.pica.plataforma_pica.torneo.repository.TorneoRepository;
import com.hydra.pica.plataforma_pica.torneo.service.PozoTorneoService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RealtimeEventListenerTest {

    @Mock private RealtimeNotifier realtimeNotifier;
    @Mock private BracketService bracketService;
    @Mock private TorneoRepository torneoRepository;
    @Mock private PozoTorneoService pozoTorneoService;
    @Mock private RifaRepository rifaRepository;
    @Mock private NumeroRepository numeroRepository;

    @InjectMocks
    private RealtimeEventListener listener;

    private Torneo torneo;
    private BracketTorneo bracket;

    @BeforeEach
    void setUp() {
        torneo = new Torneo();
        torneo.setNombre("Torneo CS2");
        torneo.setEstado(EstadoTorneo.EN_CURSO);

        bracket = new BracketTorneo(1L, "semilla-test", "hash-test", List.of(), 0L);
    }

    @Test
    @DisplayName("Confirmar resultado de partido publica avance de llave a /topic/torneos/{id}")
    void confirmarResultadoPublicaEnTopicTorneos() {
        when(torneoRepository.findById(1L)).thenReturn(Optional.of(torneo));
        when(bracketService.ver(1L)).thenReturn(bracket);
        when(pozoTorneoService.calcularPozo(1L)).thenReturn(new BigDecimal("50000.00"));

        ResultadoConfirmado evento = new ResultadoConfirmado(1L, 10L, 100L, false);
        listener.onResultadoConfirmado(evento);

        ArgumentCaptor<EventoTorneoMessage> captor = ArgumentCaptor.forClass(EventoTorneoMessage.class);
        verify(realtimeNotifier).publicarTorneo(eq(1L), captor.capture());

        EventoTorneoMessage msg = captor.getValue();
        assertThat(msg.tipo()).isEqualTo("RESULTADO_CONFIRMADO");
        assertThat(msg.torneoId()).isEqualTo(1L);
        assertThat(msg.partidoId()).isEqualTo(10L);
        assertThat(msg.ganadorId()).isEqualTo(100L);
        assertThat(msg.torneoFinalizado()).isFalse();
        assertThat(msg.estado()).isEqualTo(EstadoTorneo.EN_CURSO);
        assertThat(msg.bracket()).isEqualTo(bracket);
        assertThat(msg.pozo()).isEqualByComparingTo("50000.00");
    }

    @Test
    @DisplayName("Confirmar la final publica estado FINALIZADO a /topic/torneos/{id}")
    void confirmarFinalPublicaTorneoFinalizado() {
        when(bracketService.ver(1L)).thenReturn(bracket);
        when(pozoTorneoService.calcularPozo(1L)).thenReturn(new BigDecimal("60000.00"));

        ResultadoConfirmado evento = new ResultadoConfirmado(1L, 15L, 100L, true);
        listener.onResultadoConfirmado(evento);

        ArgumentCaptor<EventoTorneoMessage> captor = ArgumentCaptor.forClass(EventoTorneoMessage.class);
        verify(realtimeNotifier).publicarTorneo(eq(1L), captor.capture());

        EventoTorneoMessage msg = captor.getValue();
        assertThat(msg.tipo()).isEqualTo("RESULTADO_CONFIRMADO");
        assertThat(msg.torneoFinalizado()).isTrue();
        assertThat(msg.estado()).isEqualTo(EstadoTorneo.FINALIZADO);
    }

    @Test
    @DisplayName("Cambio de estado general de torneo se publica a /topic/torneos/{id}")
    void cambioEstadoTorneoPublicaEnTopic() {
        when(bracketService.ver(1L)).thenReturn(bracket);
        when(pozoTorneoService.calcularPozo(1L)).thenReturn(new BigDecimal("40000.00"));

        TorneoEstadoCambiado evento = new TorneoEstadoCambiado(1L, EstadoTorneo.INSCRIPCION_CERRADA, EstadoTorneo.EN_CURSO);
        listener.onTorneoEstadoCambiado(evento);

        ArgumentCaptor<EventoTorneoMessage> captor = ArgumentCaptor.forClass(EventoTorneoMessage.class);
        verify(realtimeNotifier).publicarTorneo(eq(1L), captor.capture());

        EventoTorneoMessage msg = captor.getValue();
        assertThat(msg.tipo()).isEqualTo("ESTADO_CAMBIADO");
        assertThat(msg.estado()).isEqualTo(EstadoTorneo.EN_CURSO);
        assertThat(msg.torneoFinalizado()).isFalse();
    }

    @ParameterizedTest
    @EnumSource(value = EstadoDesignacion.class, names = {"ACEPTADO", "RECHAZADO"})
    @DisplayName("El árbitro que responde la designación (PICA-490) publica DESIGNACION_RESPONDIDA, sin decir quién ni qué")
    void designacionRespondidaPublicaEnTopic(EstadoDesignacion respuesta) {
        torneo.setEstado(EstadoTorneo.INSCRIPCION_CERRADA);
        when(torneoRepository.findById(1L)).thenReturn(Optional.of(torneo));

        listener.onDesignacionRespondida(new DesignacionRespondida(1L, 11L, respuesta));

        ArgumentCaptor<EventoTorneoMessage> captor = ArgumentCaptor.forClass(EventoTorneoMessage.class);
        verify(realtimeNotifier).publicarTorneo(eq(1L), captor.capture());
        EventoTorneoMessage msg = captor.getValue();
        assertThat(msg.tipo()).isEqualTo("DESIGNACION_RESPONDIDA");
        assertThat(msg.torneoId()).isEqualTo(1L);
        assertThat(msg.estado()).isEqualTo(EstadoTorneo.INSCRIPCION_CERRADA);
        assertThat(msg.partidoId()).isNull();
        assertThat(msg.ganadorId()).isNull();
        assertThat(msg.bracket()).isNull();
        assertThat(msg.pozo()).isNull();
        verifyNoInteractions(bracketService, pozoTorneoService);
    }

    @Test
    @DisplayName("Quien se baja por la nueva fecha (CR-01-3) publica INSCRIPCION_REINTEGRADA con el pozo nuevo")
    void bajaPorReprogramacionPublicaEnTopic() {
        torneo.setEstado(EstadoTorneo.INSCRIPCION_CERRADA);
        when(torneoRepository.findById(1L)).thenReturn(Optional.of(torneo));
        when(pozoTorneoService.calcularPozo(1L)).thenReturn(new BigDecimal("30000.00"));

        listener.onReprogramacionRechazada(new ReprogramacionRechazada(1L, 5L, 9L, false));

        ArgumentCaptor<EventoTorneoMessage> captor = ArgumentCaptor.forClass(EventoTorneoMessage.class);
        verify(realtimeNotifier).publicarTorneo(eq(1L), captor.capture());
        EventoTorneoMessage msg = captor.getValue();
        assertThat(msg.tipo()).isEqualTo("INSCRIPCION_REINTEGRADA");
        assertThat(msg.estado()).isEqualTo(EstadoTorneo.INSCRIPCION_CERRADA);
        assertThat(msg.pozo()).isEqualByComparingTo("30000.00");
    }

    @Test
    @DisplayName("Venta de números publica en /topic/rifas/{id} y actualiza el pozo en /topic/torneos/{id}")
    void ventaNumerosPublicaEnRifaYTorneo() {
        Rifa rifa = new Rifa();
        rifa.setTitulo("Rifa de Oro");
        rifa.setEstado(EstadoRifa.EN_VENTA);
        rifa.setPrecioNumero(new BigDecimal("100.00"));
        rifa.setTorneo(torneo);
        rifa.setPctDestinadoTorneo(10);

        when(rifaRepository.findById(5L)).thenReturn(Optional.of(rifa));
        when(numeroRepository.countByIdRifaIdAndEstado(5L, EstadoNumero.VENDIDO)).thenReturn(25L);
        when(torneoRepository.findById(1L)).thenReturn(Optional.of(torneo));
        when(bracketService.ver(1L)).thenReturn(bracket);

        NumerosVendidos evento = new NumerosVendidos(
                5L,
                1L,
                List.of(7, 8, 9),
                42L,
                new BigDecimal("300.00"),
                new BigDecimal("2500.00"),
                new BigDecimal("52500.00")
        );

        listener.onNumerosVendidos(evento);

        // Verificamos publicación a /topic/rifas/5
        ArgumentCaptor<EventoRifaMessage> rifaCaptor = ArgumentCaptor.forClass(EventoRifaMessage.class);
        verify(realtimeNotifier).publicarRifa(eq(5L), rifaCaptor.capture());
        EventoRifaMessage rifaMsg = rifaCaptor.getValue();
        assertThat(rifaMsg.tipo()).isEqualTo("NUMEROS_VENDIDOS");
        assertThat(rifaMsg.rifaId()).isEqualTo(5L);
        assertThat(rifaMsg.torneoId()).isEqualTo(1L);
        assertThat(rifaMsg.numeros()).containsExactly(7, 8, 9);
        assertThat(rifaMsg.cantidadVendidos()).isEqualTo(25);
        assertThat(rifaMsg.pozoRifa()).isEqualByComparingTo("2500.00");
        // el 10 % que la rifa destina al torneo
        assertThat(rifaMsg.aporteTorneo()).isEqualByComparingTo("250.00");

        // Verificamos publicación a /topic/torneos/1
        ArgumentCaptor<EventoTorneoMessage> torneoCaptor = ArgumentCaptor.forClass(EventoTorneoMessage.class);
        verify(realtimeNotifier).publicarTorneo(eq(1L), torneoCaptor.capture());
        EventoTorneoMessage torneoMsg = torneoCaptor.getValue();
        assertThat(torneoMsg.tipo()).isEqualTo("POZO_ACTUALIZADO");
        assertThat(torneoMsg.torneoId()).isEqualTo(1L);
        assertThat(torneoMsg.pozo()).isEqualByComparingTo("52500.00");
    }

    @Test
    @DisplayName("Resultado objetado se publica en /topic/torneos/{id}")
    void resultadoObjetadoPublicaEnTopic() {
        when(torneoRepository.findById(1L)).thenReturn(Optional.of(torneo));
        when(bracketService.ver(1L)).thenReturn(bracket);
        when(pozoTorneoService.calcularPozo(1L)).thenReturn(new BigDecimal("50000.00"));

        ResultadoObjetado evento = new ResultadoObjetado(1L, 10L);
        listener.onResultadoObjetado(evento);

        ArgumentCaptor<EventoTorneoMessage> captor = ArgumentCaptor.forClass(EventoTorneoMessage.class);
        verify(realtimeNotifier).publicarTorneo(eq(1L), captor.capture());

        EventoTorneoMessage msg = captor.getValue();
        assertThat(msg.tipo()).isEqualTo("RESULTADO_OBJETADO");
        assertThat(msg.partidoId()).isEqualTo(10L);
    }

    @Test
    @DisplayName("La carga del resultado y el check-in se publican en /topic/torneos/{id} para el rival")
    void cargaDeResultadoYCheckinPublicanEnTopic() {
        when(torneoRepository.findById(1L)).thenReturn(Optional.of(torneo));
        when(bracketService.ver(1L)).thenReturn(bracket);
        when(pozoTorneoService.calcularPozo(1L)).thenReturn(new BigDecimal("50000.00"));

        listener.onCheckinHecho(new CheckinHecho(1L, 10L, 5L));
        listener.onResultadoCargado(new ResultadoCargado(1L, 10L));

        ArgumentCaptor<EventoTorneoMessage> captor = ArgumentCaptor.forClass(EventoTorneoMessage.class);
        verify(realtimeNotifier, times(2)).publicarTorneo(eq(1L), captor.capture());
        assertThat(captor.getAllValues()).extracting(EventoTorneoMessage::tipo, EventoTorneoMessage::partidoId,
                        EventoTorneoMessage::bracket)
                .containsExactly(tuple("CHECKIN_HECHO", 10L, bracket), tuple("RESULTADO_CARGADO", 10L, bracket));
    }

    @Test
    @DisplayName("Reservar y cancelar una reserva se publican en /topic/rifas/{id} sin consultar la base")
    void reservaYCancelacionPublicanEnTopicRifas() {
        listener.onReservaRifaCambiada(new ReservaRifaCambiada(5L, 1L, EstadoRifa.EN_VENTA, List.of(7, 8), false));
        listener.onReservaRifaCambiada(new ReservaRifaCambiada(5L, 1L, EstadoRifa.EN_VENTA, List.of(), true));

        ArgumentCaptor<EventoRifaMessage> captor = ArgumentCaptor.forClass(EventoRifaMessage.class);
        verify(realtimeNotifier, times(2)).publicarRifa(eq(5L), captor.capture());
        assertThat(captor.getAllValues()).extracting(EventoRifaMessage::tipo, EventoRifaMessage::numeros)
                .containsExactly(tuple("NUMEROS_RESERVADOS", List.of(7, 8)), tuple("RESERVA_CANCELADA", List.of()));
        verifyNoInteractions(rifaRepository, numeroRepository, torneoRepository);
    }

    @Test
    @DisplayName("Un partido sin presentes publica el bracket en /topic/torneos/{id}")
    void partidoSinPresentesPublicaEnTopic() {
        when(torneoRepository.findById(1L)).thenReturn(Optional.of(torneo));
        when(bracketService.ver(1L)).thenReturn(bracket);
        when(pozoTorneoService.calcularPozo(1L)).thenReturn(new BigDecimal("50000.00"));

        listener.onPartidoSinPresentes(new PartidoSinPresentes(1L, 10L));

        ArgumentCaptor<EventoTorneoMessage> captor = ArgumentCaptor.forClass(EventoTorneoMessage.class);
        verify(realtimeNotifier).publicarTorneo(eq(1L), captor.capture());
        assertThat(captor.getValue()).extracting(EventoTorneoMessage::tipo, EventoTorneoMessage::partidoId,
                EventoTorneoMessage::bracket).containsExactly("PARTIDO_SIN_PRESENTES", 10L, bracket);
    }

    @Test
    @DisplayName("Una inscripción pagada publica el pozo nuevo en /topic/torneos/{id} (PICA-543)")
    void inscripcionPagadaPublicaElPozo() {
        torneo.setEstado(EstadoTorneo.INSCRIPCION_ABIERTA);
        when(torneoRepository.findById(1L)).thenReturn(Optional.of(torneo));
        when(bracketService.ver(1L)).thenReturn(bracket);
        when(pozoTorneoService.calcularPozo(1L)).thenReturn(new BigDecimal("4500.00"));

        listener.onInscripcionPagada(new InscripcionPagada(1L, 30L));

        ArgumentCaptor<EventoTorneoMessage> captor = ArgumentCaptor.forClass(EventoTorneoMessage.class);
        verify(realtimeNotifier).publicarTorneo(eq(1L), captor.capture());
        assertThat(captor.getValue()).extracting(EventoTorneoMessage::tipo, EventoTorneoMessage::pozo)
                .containsExactly("POZO_ACTUALIZADO", new BigDecimal("4500.00"));
    }

    @Test
    @DisplayName("Reclamo registrado de rifa publica estado EN_REVISION a /topic/rifas/{id}")
    void reclamoRegistradoPublicaEnTopicRifas() {
        Rifa rifa = new Rifa();
        rifa.setEstado(EstadoRifa.EN_REVISION);
        rifa.setPrecioNumero(new BigDecimal("100.00"));
        when(rifaRepository.findById(5L)).thenReturn(Optional.of(rifa));
        when(numeroRepository.countByIdRifaIdAndEstado(5L, EstadoNumero.VENDIDO)).thenReturn(10L);

        com.hydra.pica.plataforma_pica.rifa.event.ReclamoRifaRegistrado evento =
                new com.hydra.pica.plataforma_pica.rifa.event.ReclamoRifaRegistrado(
                        5L, 1L, 42L, "Error en el cálculo"
                );
        listener.onReclamoRifaRegistrado(evento);

        ArgumentCaptor<EventoRifaMessage> captor = ArgumentCaptor.forClass(EventoRifaMessage.class);
        verify(realtimeNotifier).publicarRifa(eq(5L), captor.capture());

        EventoRifaMessage msg = captor.getValue();
        assertThat(msg.tipo()).isEqualTo("RECLAMO_REGISTRADO");
        assertThat(msg.rifaId()).isEqualTo(5L);
        assertThat(msg.estado()).isEqualTo(EstadoRifa.EN_REVISION);
        assertThat(msg.pozoRifa()).isEqualByComparingTo("1000.00");
    }

    @Test
    @DisplayName("Reprogramar el torneo (CR-01-4) publica TORNEO_REPROGRAMADO con el bracket y el pozo")
    void torneoReprogramadoPublicaEnTopic() {
        torneo.setEstado(EstadoTorneo.INSCRIPCION_ABIERTA);
        when(torneoRepository.findById(1L)).thenReturn(Optional.of(torneo));
        when(bracketService.ver(1L)).thenReturn(bracket);
        when(pozoTorneoService.calcularPozo(1L)).thenReturn(new BigDecimal("20000.00"));

        listener.onTorneoReprogramado(new TorneoReprogramado(1L, 5L));

        ArgumentCaptor<EventoTorneoMessage> captor = ArgumentCaptor.forClass(EventoTorneoMessage.class);
        verify(realtimeNotifier).publicarTorneo(eq(1L), captor.capture());
        assertThat(captor.getValue()).extracting(EventoTorneoMessage::tipo, EventoTorneoMessage::estado,
                        EventoTorneoMessage::bracket)
                .containsExactly("TORNEO_REPROGRAMADO", EstadoTorneo.INSCRIPCION_ABIERTA, bracket);
        assertThat(captor.getValue().pozo()).isEqualByComparingTo("20000.00");
    }

    @Test
    @DisplayName("Si no se puede armar el bracket, el mensaje sale igual sin bracket")
    void sinBracketElMensajeSaleIgual() {
        when(torneoRepository.findById(1L)).thenReturn(Optional.of(torneo));
        when(bracketService.ver(1L)).thenThrow(new IllegalStateException("sin partidos"));
        when(pozoTorneoService.calcularPozo(1L)).thenReturn(BigDecimal.ZERO);

        listener.onTorneoReprogramado(new TorneoReprogramado(1L, 5L));

        ArgumentCaptor<EventoTorneoMessage> captor = ArgumentCaptor.forClass(EventoTorneoMessage.class);
        verify(realtimeNotifier).publicarTorneo(eq(1L), captor.capture());
        assertThat(captor.getValue().bracket()).isNull();
    }

    @ParameterizedTest(name = "{1}")
    @MethodSource("cambiosDeEstadoDeLaRifa")
    @DisplayName("Cada cambio de estado de la rifa publica ESTADO_CAMBIADO en /topic/rifas/{id} con lo recaudado")
    void cadaCambioDeEstadoDeLaRifaSePublica(Consumer<RealtimeEventListener> evento, EstadoRifa estado) {
        Rifa rifa = new Rifa();
        rifa.setPrecioNumero(new BigDecimal("100.00"));
        rifa.setPctDestinadoTorneo(10);
        when(rifaRepository.findById(5L)).thenReturn(Optional.of(rifa));
        when(numeroRepository.countByIdRifaIdAndEstado(5L, EstadoNumero.VENDIDO)).thenReturn(10L);

        evento.accept(listener);

        ArgumentCaptor<EventoRifaMessage> captor = ArgumentCaptor.forClass(EventoRifaMessage.class);
        verify(realtimeNotifier).publicarRifa(eq(5L), captor.capture());
        EventoRifaMessage msg = captor.getValue();
        assertThat(msg).extracting(EventoRifaMessage::tipo, EventoRifaMessage::torneoId, EventoRifaMessage::estado,
                        EventoRifaMessage::cantidadVendidos)
                .containsExactly("ESTADO_CAMBIADO", 1L, estado, 10);
        assertThat(msg.pozoRifa()).isEqualByComparingTo("900.00");
        assertThat(msg.aporteTorneo()).isEqualByComparingTo("100.00");
    }

    static Stream<Arguments> cambiosDeEstadoDeLaRifa() {
        return Stream.of(
                Arguments.of((Consumer<RealtimeEventListener>) l -> l.onVentaRifaCerrada(new VentaRifaCerrada(5L, 1L)),
                        EstadoRifa.CERRADA),
                Arguments.of((Consumer<RealtimeEventListener>) l -> l.onRifaSorteada(new RifaSorteada(5L, 1L)),
                        EstadoRifa.SORTEADA),
                Arguments.of((Consumer<RealtimeEventListener>) l -> l.onRifaCancelada(new RifaCancelada(5L, 1L)),
                        EstadoRifa.CANCELADA),
                Arguments.of((Consumer<RealtimeEventListener>) l -> l.onFondosReclamoLiberados(
                        new FondosReclamoLiberados(3L, 5L, 1L, EstadoRifa.LIQUIDADA, null)), EstadoRifa.LIQUIDADA),
                Arguments.of((Consumer<RealtimeEventListener>) l -> l.onReclamoRifaResuelto(new ReclamoRifaResuelto(
                        3L, 5L, 1L, DecisionReclamo.SIN_FRAUDE, EstadoReclamo.RECHAZADO, "Todo en orden", true)),
                        EstadoRifa.SORTEADA));
    }

    @Test
    @DisplayName("Un reclamo resuelto con otros todavía abiertos no cambia el estado de la rifa")
    void reclamoResueltoSinSalirDeRevisionNoPublica() {
        listener.onReclamoRifaResuelto(new ReclamoRifaResuelto(3L, 5L, 1L, DecisionReclamo.SIN_FRAUDE,
                EstadoReclamo.RECHAZADO, "Todo en orden", false));

        verifyNoInteractions(realtimeNotifier, rifaRepository);
    }

    @Test
    @DisplayName("Una rifa sin torneo no aporta al pozo")
    void unaRifaSinTorneoNoAportaAlPozo() {
        Rifa rifa = new Rifa();
        rifa.setPrecioNumero(new BigDecimal("100.00"));
        when(rifaRepository.findById(5L)).thenReturn(Optional.of(rifa));
        when(numeroRepository.countByIdRifaIdAndEstado(5L, EstadoNumero.VENDIDO)).thenReturn(10L);

        listener.onRifaSorteada(new RifaSorteada(5L, null));

        ArgumentCaptor<EventoRifaMessage> captor = ArgumentCaptor.forClass(EventoRifaMessage.class);
        verify(realtimeNotifier).publicarRifa(eq(5L), captor.capture());
        assertThat(captor.getValue().aporteTorneo()).isEqualByComparingTo("0");
        assertThat(captor.getValue().pozoRifa()).isEqualByComparingTo("1000.00");
    }

    @Test
    @DisplayName("Si la rifa ya no existe no se publica nada")
    void sinRifaNoSePublica() {
        when(rifaRepository.findById(5L)).thenReturn(Optional.empty());

        listener.onRifaCancelada(new RifaCancelada(5L, 1L));

        verifyNoInteractions(realtimeNotifier);
    }
}
