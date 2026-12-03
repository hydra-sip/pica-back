package com.hydra.pica.plataforma_pica.reputacion.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import com.hydra.pica.plataforma_pica.control.domain.ClaveParametro;
import com.hydra.pica.plataforma_pica.control.service.ParametrosPlataforma;
import com.hydra.pica.plataforma_pica.reputacion.domain.EventoIndiceOrganizador;
import com.hydra.pica.plataforma_pica.reputacion.domain.IndiceOrganizador;
import com.hydra.pica.plataforma_pica.reputacion.repository.EventoIndiceOrganizadorRepository;
import com.hydra.pica.plataforma_pica.reputacion.repository.IndiceOrganizadorRepository;
import com.hydra.pica.plataforma_pica.torneo.domain.Cancelacion;
import com.hydra.pica.plataforma_pica.torneo.domain.EstadoCancelacion;
import com.hydra.pica.plataforma_pica.torneo.domain.EstadoTorneo;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;
import com.hydra.pica.plataforma_pica.torneo.repository.CancelacionRepository;
import com.hydra.pica.plataforma_pica.torneo.repository.GastoCancelacionRepository;
import com.hydra.pica.plataforma_pica.torneo.repository.TorneoRepository;
import com.hydra.pica.plataforma_pica.torneo.service.TorneoPublicoService;
import com.hydra.pica.plataforma_pica.user.domain.Usuario;
import com.hydra.pica.plataforma_pica.user.repository.UsuarioRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * La penalización del índice del organizador por cancelar un torneo (HU-806): 15 puntos sin gastos y 30 con gastos,
 * una sola vez por torneo y sin bajar de 0. El perfil con sus contadores está en
 * {@code PerfilOrganizadorIntegracionTest}.
 */
@ExtendWith(MockitoExtension.class)
class PerfilOrganizadorServiceTest {

    private static final Instant AHORA = Instant.parse("2026-11-20T15:00:00Z");
    private static final Long TORNEO = 1L;
    private static final Long ORGANIZADOR = 2L;

    @Mock private UsuarioRepository usuarioRepository;
    @Mock private TorneoRepository torneoRepository;
    @Mock private CancelacionRepository cancelacionRepository;
    @Mock private GastoCancelacionRepository gastoCancelacionRepository;
    @Mock private IndiceOrganizadorRepository indiceOrganizadorRepository;
    @Mock private EventoIndiceOrganizadorRepository eventoRepository;
    @Mock private ParametrosPlataforma parametros;
    @Mock private TorneoPublicoService torneoPublicoService;

    private PerfilOrganizadorService servicio;

    @BeforeEach
    void preparar() {
        servicio = new PerfilOrganizadorService(usuarioRepository, torneoRepository, cancelacionRepository,
                gastoCancelacionRepository, indiceOrganizadorRepository, eventoRepository, parametros,
                torneoPublicoService, Clock.fixed(AHORA, ZoneOffset.UTC));
    }

    @Test
    void unaCancelacionYaRegistradaNoDescuentaDosVeces() {
        when(eventoRepository.existsByTorneoId(TORNEO)).thenReturn(true);

        EventoIndiceOrganizador evento = servicio.registrarCancelacion(TORNEO);

        assertThat(evento).isNull();
        verifyNoInteractions(indiceOrganizadorRepository);
    }

    @Test
    void unTorneoQueNoEstaCanceladoNoDescuenta() {
        existe(EstadoTorneo.CANCELACION_EN_REVISION);

        EventoIndiceOrganizador evento = servicio.registrarCancelacion(TORNEO);

        assertThat(evento).isNull();
        verifyNoInteractions(indiceOrganizadorRepository);
    }

    @Test
    void sinGastosRestaLaPenalizacionComun() {
        existe(EstadoTorneo.CANCELADO);
        when(cancelacionRepository.findByTorneoId(TORNEO)).thenReturn(Optional.empty());
        IndiceOrganizador indice = indiceActual(100);
        when(parametros.puntos(ClaveParametro.INDICE_ORGANIZADOR_CANCELACION)).thenReturn(15);

        EventoIndiceOrganizador evento = servicio.registrarCancelacion(TORNEO);

        assertThat(evento.isConGastos()).isFalse();
        assertThat(evento.getDelta()).isEqualTo(-15);
        assertThat(evento.getValorResultante()).isEqualTo(85);
        assertThat(evento.getUsuarioId()).isEqualTo(ORGANIZADOR);
        assertThat(indice.getValor()).isEqualTo(85);
        assertThat(indice.getActualizadoEn()).isEqualTo(AHORA);
    }

    @Test
    void conLaCancelacionAprobadaRestaLaDeConGastos() {
        existe(EstadoTorneo.CANCELADO);
        when(cancelacionRepository.findByTorneoId(TORNEO)).thenReturn(Optional.of(cancelacion(EstadoCancelacion.APROBADA)));
        indiceActual(100);
        when(parametros.puntos(ClaveParametro.INDICE_ORGANIZADOR_CANCELACION_CON_GASTOS)).thenReturn(30);

        EventoIndiceOrganizador evento = servicio.registrarCancelacion(TORNEO);

        assertThat(evento.isConGastos()).isTrue();
        assertThat(evento.getValorResultante()).isEqualTo(70);
    }

    @Test
    void conGastosCargadosRestaLaDeConGastos() {
        existe(EstadoTorneo.CANCELADO);
        when(cancelacionRepository.findByTorneoId(TORNEO)).thenReturn(Optional.of(cancelacion(EstadoCancelacion.AUTOMATICA)));
        when(gastoCancelacionRepository.totalDeLaCancelacion(9L)).thenReturn(new BigDecimal("500.00"));
        indiceActual(100);
        when(parametros.puntos(ClaveParametro.INDICE_ORGANIZADOR_CANCELACION_CON_GASTOS)).thenReturn(30);

        EventoIndiceOrganizador evento = servicio.registrarCancelacion(TORNEO);

        assertThat(evento.isConGastos()).isTrue();
        assertThat(evento.getDelta()).isEqualTo(-30);
    }

    @Test
    void nuncaBajaDeCero() {
        existe(EstadoTorneo.CANCELADO);
        when(cancelacionRepository.findByTorneoId(TORNEO)).thenReturn(Optional.empty());
        indiceActual(10);
        when(parametros.puntos(ClaveParametro.INDICE_ORGANIZADOR_CANCELACION)).thenReturn(15);

        EventoIndiceOrganizador evento = servicio.registrarCancelacion(TORNEO);

        assertThat(evento.getValorResultante()).isZero();
        assertThat(evento.getDelta()).isEqualTo(-10);
    }

    // --- ayudas ------------------------------------------------------------------

    private void existe(EstadoTorneo estado) {
        Usuario organizador = new Usuario();
        ReflectionTestUtils.setField(organizador, "id", ORGANIZADOR);
        Torneo torneo = new Torneo();
        ReflectionTestUtils.setField(torneo, "id", TORNEO);
        torneo.setOrganizador(organizador);
        torneo.setEstado(estado);
        when(torneoRepository.findById(TORNEO)).thenReturn(Optional.of(torneo));
    }

    /** El índice que devuelve el bloqueo de la fila; el evento se guarda tal cual. */
    private IndiceOrganizador indiceActual(int valor) {
        IndiceOrganizador indice = new IndiceOrganizador(ORGANIZADOR, valor, AHORA.minusSeconds(3600));
        when(parametros.puntos(ClaveParametro.INDICE_ORGANIZADOR_INICIAL)).thenReturn(100);
        when(indiceOrganizadorRepository.bloquear(ORGANIZADOR)).thenReturn(Optional.of(indice));
        when(eventoRepository.save(any(EventoIndiceOrganizador.class))).thenAnswer(inv -> inv.getArgument(0));
        return indice;
    }

    private static Cancelacion cancelacion(EstadoCancelacion estado) {
        Cancelacion cancelacion = new Cancelacion();
        ReflectionTestUtils.setField(cancelacion, "id", 9L);
        cancelacion.setEstado(estado);
        return cancelacion;
    }
}
