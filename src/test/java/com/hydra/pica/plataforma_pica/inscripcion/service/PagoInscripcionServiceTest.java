package com.hydra.pica.plataforma_pica.inscripcion.service;

import static com.hydra.pica.plataforma_pica.inscripcion.service.Entidades.INSCRIPCION_ID;
import static com.hydra.pica.plataforma_pica.inscripcion.service.Entidades.JUGADOR_ID;
import static com.hydra.pica.plataforma_pica.inscripcion.service.Entidades.ORGANIZADOR_ID;
import static com.hydra.pica.plataforma_pica.inscripcion.service.Entidades.TORNEO_ID;
import static com.hydra.pica.plataforma_pica.inscripcion.service.Entidades.individual;
import static com.hydra.pica.plataforma_pica.inscripcion.service.Entidades.torneo;
import static com.hydra.pica.plataforma_pica.inscripcion.service.Entidades.usuario;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.Optional;

import com.hydra.pica.plataforma_pica.billetera.domain.TipoMovimiento;
import com.hydra.pica.plataforma_pica.billetera.service.CobroRechazadoException;
import com.hydra.pica.plataforma_pica.billetera.service.CobroService;
import com.hydra.pica.plataforma_pica.billetera.service.SolicitudCobro;
import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import com.hydra.pica.plataforma_pica.common.error.ConflictoException;
import com.hydra.pica.plataforma_pica.inscripcion.domain.EstadoInscripcion;
import com.hydra.pica.plataforma_pica.inscripcion.domain.Inscripcion;
import com.hydra.pica.plataforma_pica.inscripcion.dto.InscripcionDetalle;
import com.hydra.pica.plataforma_pica.inscripcion.repository.InscripcionRepository;
import com.hydra.pica.plataforma_pica.torneo.domain.TipoParticipante;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;
import com.hydra.pica.plataforma_pica.user.domain.Usuario;
import com.hydra.pica.plataforma_pica.user.repository.UsuarioRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;

/**
 * El pago de la inscripción con el cobro mockeado: qué se cobra, con qué clave, y que una validación que falla corte
 * antes de cobrar. El cobro de verdad, los movimientos y el cupo contado en la base siguen en la integración.
 */
@ExtendWith(MockitoExtension.class)
class PagoInscripcionServiceTest {

    @Mock private InscripcionRepository inscripcionRepository;
    @Mock private UsuarioRepository usuarioRepository;
    @Mock private CobroService cobroService;
    @Mock private InscripcionComun comun;
    @Mock private InscripcionService inscripcionService;
    @Mock private ApplicationEventPublisher eventos;

    @InjectMocks private PagoInscripcionService service;

    private final Usuario jugador = usuario(JUGADOR_ID);
    private final Torneo torneo = torneo(TipoParticipante.INDIVIDUAL);

    // --- pagar ----------------------------------------------------------------

    @Test
    void elCobroLlevaLaClaveDeLaInscripcionElMontoDelTorneoYElTipoInscripcion() {
        Inscripcion pendiente = cuandoSePaga(EstadoInscripcion.PENDIENTE_PAGO);
        conElUsuario();

        service.pagar(JUGADOR_ID, INSCRIPCION_ID);

        ArgumentCaptor<SolicitudCobro> cobro = ArgumentCaptor.forClass(SolicitudCobro.class);
        verify(cobroService).cobrar(cobro.capture());
        assertThat(cobro.getValue()).isEqualTo(new SolicitudCobro(JUGADOR_ID, TipoMovimiento.INSCRIPCION,
                new BigDecimal("1000"), TORNEO_ID, INSCRIPCION_ID, "inscripcion-20", "Inscripción al torneo Copa"));
        assertThat(pendiente.getEstado()).isEqualTo(EstadoInscripcion.CONFIRMADA);
    }

    @Test
    void losGastosAdministrativosSeCobranAparteConSuPropiaClaveYElSaldoSeExigePorElTotal() {
        torneo.setPctGastosAdministrativos(BigDecimal.TEN);
        cuandoSePaga(EstadoInscripcion.PENDIENTE_PAGO);
        conElUsuario();

        service.pagar(JUGADOR_ID, INSCRIPCION_ID);

        // 1000 de inscripción más el 10 %
        verify(cobroService).exigirSaldo(JUGADOR_ID, new BigDecimal("1100.00"));
        ArgumentCaptor<SolicitudCobro> cobros = ArgumentCaptor.forClass(SolicitudCobro.class);
        verify(cobroService, times(2)).cobrar(cobros.capture());
        assertThat(cobros.getAllValues())
                .extracting(SolicitudCobro::tipo, SolicitudCobro::monto, SolicitudCobro::claveIdempotencia)
                .containsExactly(
                        tuple(TipoMovimiento.INSCRIPCION, new BigDecimal("1000"), "inscripcion-20"),
                        tuple(TipoMovimiento.COMISION, new BigDecimal("100.00"), "gastos-inscripcion-20"));
    }

    @Test
    void enUnTorneoSinCostoPagarConfirmaSinCobrar() {
        torneo.setValorInscripcion(BigDecimal.ZERO);
        torneo.setPctGastosAdministrativos(BigDecimal.TEN);
        Inscripcion pendiente = cuandoSePaga(EstadoInscripcion.PENDIENTE_PAGO);
        conElUsuario();

        service.pagar(JUGADOR_ID, INSCRIPCION_ID);

        assertThat(pendiente.getEstado()).isEqualTo(EstadoInscripcion.CONFIRMADA);
        verifyNoInteractions(cobroService);
    }

    @Test
    void alPagarSeValidaTodoAntesDeCobrarYDespuesSeRevisaSiSeCompletoElCupo() {
        cuandoSePaga(EstadoInscripcion.PENDIENTE_PAGO);
        conElUsuario();

        service.pagar(JUGADOR_ID, INSCRIPCION_ID);

        verify(comun).validarTorneoAbierto(torneo);
        verify(comun).validarUsuario(jugador);
        verify(comun).validarOrganizadorNoBloqueado(torneo);
        verify(comun).validarCupo(torneo);
        verify(comun).cerrarSiSeCompletoElCupo(torneo);
    }

    @Test
    void reintentarElPagoDeUnaConfirmadaRespondeConExitoYNoCobraDeNuevo() {
        Inscripcion confirmada = cuandoSePaga(EstadoInscripcion.CONFIRMADA);
        InscripcionDetalle detalle = InscripcionDetalle.de(confirmada, null, null, JUGADOR_ID);
        when(comun.detalleDe(confirmada, JUGADOR_ID)).thenReturn(detalle);

        InscripcionDetalle reintento = service.pagar(JUGADOR_ID, INSCRIPCION_ID);

        assertThat(reintento).isSameAs(detalle);
        verifyNoInteractions(cobroService);
        // aunque el torneo ya haya cerrado o esté dado de baja: no se vuelve a mirar
        verify(comun, never()).validarTorneoAbierto(any());
    }

    @ParameterizedTest
    @EnumSource(value = EstadoInscripcion.class, names = {"BORRADOR", "CANCELADA", "REINTEGRADA"})
    void soloSePagaUnaPendienteDePago(EstadoInscripcion estado) {
        cuandoSePaga(estado);

        assertThatThrownBy(() -> service.pagar(JUGADOR_ID, INSCRIPCION_ID))
                .extracting("status", "codigo").containsExactly(HttpStatus.CONFLICT, CodigoError.INSCRIPCION_NO_EDITABLE);
        verifyNoInteractions(cobroService);
    }

    @Test
    void quienLlegaTardeSeEnteraDeQueCerroLaInscripcionAunqueLaSuyaYaEsteCancelada() {
        // el cierre cancela las pendientes: el torneo cerrado se informa antes que el estado
        cuandoSePaga(EstadoInscripcion.CANCELADA);
        doThrow(new ConflictoException(CodigoError.INSCRIPCION_NO_ABIERTA, "cerrada")).when(comun).validarTorneoAbierto(torneo);

        assertThatThrownBy(() -> service.pagar(JUGADOR_ID, INSCRIPCION_ID))
                .extracting("status", "codigo").containsExactly(HttpStatus.CONFLICT, CodigoError.INSCRIPCION_NO_ABIERTA);
        verifyNoInteractions(cobroService);
    }

    @Test
    void unUsuarioQueDejoDeEstarActivoNoPaga() {
        Inscripcion pendiente = cuandoSePaga(EstadoInscripcion.PENDIENTE_PAGO);
        conElUsuario();
        doThrow(new ConflictoException(CodigoError.USUARIO_NO_ACTIVO, "no está activo")).when(comun).validarUsuario(jugador);

        assertThatThrownBy(() -> service.pagar(JUGADOR_ID, INSCRIPCION_ID))
                .extracting("status", "codigo").containsExactly(HttpStatus.CONFLICT, CodigoError.USUARIO_NO_ACTIVO);
        assertThat(pendiente.getEstado()).isEqualTo(EstadoInscripcion.PENDIENTE_PAGO);
        verifyNoInteractions(cobroService);
    }

    @Test
    void conElOrganizadorBloqueadoNoSePagaYLaInscripcionSigueComoEstaba() {
        Inscripcion pendiente = cuandoSePaga(EstadoInscripcion.PENDIENTE_PAGO);
        conElUsuario();
        doThrow(new ConflictoException(CodigoError.ORGANIZADOR_BLOQUEADO, "organizador bloqueado"))
                .when(comun).validarOrganizadorNoBloqueado(torneo);

        assertThatThrownBy(() -> service.pagar(JUGADOR_ID, INSCRIPCION_ID))
                .extracting("status", "codigo").containsExactly(HttpStatus.CONFLICT, CodigoError.ORGANIZADOR_BLOQUEADO);
        assertThat(pendiente.getEstado()).isEqualTo(EstadoInscripcion.PENDIENTE_PAGO);
        verify(cobroService, never()).cobrar(any());
        verify(cobroService, never()).exigirSaldo(any(), any());
        verify(inscripcionRepository, never()).saveAndFlush(any());
    }

    @Test
    void enUnTorneoSinCostoConElCupoCompletoTampocoSePaga() {
        torneo.setValorInscripcion(BigDecimal.ZERO);
        Inscripcion pendiente = cuandoSePaga(EstadoInscripcion.PENDIENTE_PAGO);
        conElUsuario();
        doThrow(new ConflictoException(CodigoError.CUPO_COMPLETO, "sin cupo")).when(comun).validarCupo(torneo);

        assertThatThrownBy(() -> service.pagar(JUGADOR_ID, INSCRIPCION_ID))
                .extracting("status", "codigo").containsExactly(HttpStatus.CONFLICT, CodigoError.CUPO_COMPLETO);
        assertThat(pendiente.getEstado()).isEqualTo(EstadoInscripcion.PENDIENTE_PAGO);
        verify(inscripcionRepository, never()).saveAndFlush(any());
    }

    @Test
    void siElCobroSeRechazaLaInscripcionSigueEnPendienteDePago() {
        Inscripcion pendiente = cuandoSePaga(EstadoInscripcion.PENDIENTE_PAGO);
        conElUsuario();
        when(cobroService.cobrar(any())).thenThrow(new CobroRechazadoException("sin fondos"));

        assertThatThrownBy(() -> service.pagar(JUGADOR_ID, INSCRIPCION_ID))
                .extracting("status", "codigo").containsExactly(HttpStatus.CONFLICT, CodigoError.COBRO_RECHAZADO);
        assertThat(pendiente.getEstado()).isEqualTo(EstadoInscripcion.PENDIENTE_PAGO);
        verify(inscripcionRepository, never()).saveAndFlush(any());
    }

    // --- resumen de pago ------------------------------------------------------

    @Test
    void elResumenDescuentaDelCupoLasConfirmadas() {
        Inscripcion pendiente = individual(INSCRIPCION_ID, torneo, jugador, EstadoInscripcion.PENDIENTE_PAGO);
        when(comun.buscar(INSCRIPCION_ID)).thenReturn(pendiente);
        when(comun.esDe(pendiente, JUGADOR_ID)).thenReturn(true);
        when(comun.confirmadas(TORNEO_ID)).thenReturn(2L);

        assertThat(service.resumenPago(JUGADOR_ID, INSCRIPCION_ID).cupoDisponible()).isEqualTo(6);
    }

    @ParameterizedTest
    @EnumSource(value = EstadoInscripcion.class, names = "PENDIENTE_PAGO", mode = EnumSource.Mode.EXCLUDE)
    void elResumenSoloSeVeEnPendienteDePago(EstadoInscripcion estado) {
        Inscripcion inscripcion = individual(INSCRIPCION_ID, torneo, jugador, estado);
        when(comun.buscar(INSCRIPCION_ID)).thenReturn(inscripcion);
        when(comun.esDe(inscripcion, JUGADOR_ID)).thenReturn(true);

        assertThatThrownBy(() -> service.resumenPago(JUGADOR_ID, INSCRIPCION_ID))
                .extracting("status", "codigo").containsExactly(HttpStatus.CONFLICT, CodigoError.INSCRIPCION_NO_EDITABLE);
    }

    @Test
    void elResumenSoloLoVeElParticipante() {
        when(comun.buscar(INSCRIPCION_ID))
                .thenReturn(individual(INSCRIPCION_ID, torneo, jugador, EstadoInscripcion.PENDIENTE_PAGO));
        when(comun.noEncontrada(INSCRIPCION_ID)).thenCallRealMethod();

        assertThatThrownBy(() -> service.resumenPago(ORGANIZADOR_ID, INSCRIPCION_ID))
                .extracting("status", "codigo").containsExactly(HttpStatus.NOT_FOUND, CodigoError.INSCRIPCION_NO_ENCONTRADA);
    }

    // --- escenario ------------------------------------------------------------

    // la inscripción es del jugador y el torneo queda bloqueado
    private Inscripcion cuandoSePaga(EstadoInscripcion estado) {
        Inscripcion inscripcion = individual(INSCRIPCION_ID, torneo, jugador, estado);
        when(inscripcionRepository.torneoIdDeInscripcionPropia(INSCRIPCION_ID, JUGADOR_ID)).thenReturn(Optional.of(TORNEO_ID));
        when(comun.torneoBloqueado(TORNEO_ID)).thenReturn(torneo);
        when(comun.buscar(INSCRIPCION_ID)).thenReturn(inscripcion);
        return inscripcion;
    }

    // el usuario se lee recién después de validar el estado
    private void conElUsuario() {
        when(usuarioRepository.findById(JUGADOR_ID)).thenReturn(Optional.of(jugador));
    }
}
