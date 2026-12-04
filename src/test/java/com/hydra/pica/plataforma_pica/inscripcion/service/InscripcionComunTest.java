package com.hydra.pica.plataforma_pica.inscripcion.service;

import static com.hydra.pica.plataforma_pica.inscripcion.service.Entidades.AHORA;
import static com.hydra.pica.plataforma_pica.inscripcion.service.Entidades.CAPITAN_ID;
import static com.hydra.pica.plataforma_pica.inscripcion.service.Entidades.EQUIPO_ID;
import static com.hydra.pica.plataforma_pica.inscripcion.service.Entidades.INSCRIPCION_ID;
import static com.hydra.pica.plataforma_pica.inscripcion.service.Entidades.JUGADOR_ID;
import static com.hydra.pica.plataforma_pica.inscripcion.service.Entidades.ORGANIZADOR_ID;
import static com.hydra.pica.plataforma_pica.inscripcion.service.Entidades.TORNEO_ID;
import static com.hydra.pica.plataforma_pica.inscripcion.service.Entidades.deEquipo;
import static com.hydra.pica.plataforma_pica.inscripcion.service.Entidades.equipo;
import static com.hydra.pica.plataforma_pica.inscripcion.service.Entidades.individual;
import static com.hydra.pica.plataforma_pica.inscripcion.service.Entidades.torneo;
import static com.hydra.pica.plataforma_pica.inscripcion.service.Entidades.usuario;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import com.hydra.pica.plataforma_pica.control.service.BloqueoService;
import com.hydra.pica.plataforma_pica.equipo.domain.Equipo;
import com.hydra.pica.plataforma_pica.equipo.domain.Nomina;
import com.hydra.pica.plataforma_pica.equipo.domain.UsuarioEquipo;
import com.hydra.pica.plataforma_pica.equipo.domain.UsuarioEquipoId;
import com.hydra.pica.plataforma_pica.equipo.repository.NominaRepository;
import com.hydra.pica.plataforma_pica.equipo.repository.UsuarioEquipoRepository;
import com.hydra.pica.plataforma_pica.inscripcion.domain.EstadoInscripcion;
import com.hydra.pica.plataforma_pica.inscripcion.domain.Inscripcion;
import com.hydra.pica.plataforma_pica.inscripcion.domain.MotivoCierre;
import com.hydra.pica.plataforma_pica.inscripcion.dto.InscripcionDetalle;
import com.hydra.pica.plataforma_pica.inscripcion.dto.RepartoIntegrante;
import com.hydra.pica.plataforma_pica.inscripcion.repository.InscripcionRepository;
import com.hydra.pica.plataforma_pica.inscripcion.repository.ReemplazoRepository;
import com.hydra.pica.plataforma_pica.torneo.domain.EstadoTorneo;
import com.hydra.pica.plataforma_pica.torneo.domain.TipoParticipante;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;
import com.hydra.pica.plataforma_pica.torneo.repository.ReprogramacionRepository;
import com.hydra.pica.plataforma_pica.torneo.repository.TorneoRepository;
import com.hydra.pica.plataforma_pica.user.domain.EstadoUsuario;
import com.hydra.pica.plataforma_pica.user.domain.Usuario;
import com.hydra.pica.plataforma_pica.user.dto.UsuarioPublico;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

/**
 * Las validaciones que comparten crear, confirmar, pagar y reemplazar: quién se puede inscribir, cuándo está abierta
 * la inscripción y si queda cupo. Los servicios solo las llaman; las reglas se prueban acá, con el reloj fijo.
 */
@ExtendWith(MockitoExtension.class)
class InscripcionComunTest {

    @Mock private InscripcionRepository inscripcionRepository;
    @Mock private TorneoRepository torneoRepository;
    @Mock private NominaRepository nominaRepository;
    @Mock private UsuarioEquipoRepository usuarioEquipoRepository;
    @Mock private CierreInscripcion cierreInscripcion;
    @Mock private BloqueoService bloqueoService;
    @Mock private ReprogramacionRepository reprogramacionRepository;
    @Mock private ReemplazoRepository reemplazoRepository;

    private InscripcionComun comun;
    private final Torneo torneo = torneo(TipoParticipante.INDIVIDUAL);

    @BeforeEach
    void armar() {
        comun = new InscripcionComun(inscripcionRepository, torneoRepository, nominaRepository, usuarioEquipoRepository,
                cierreInscripcion, bloqueoService, reprogramacionRepository, reemplazoRepository,
                Clock.fixed(AHORA, ZoneOffset.UTC));
    }

    // --- el usuario -----------------------------------------------------------

    @Test
    void unUsuarioActivoSeInscribe() {
        Usuario activo = usuario(JUGADOR_ID);

        assertThatCode(() -> comun.validarUsuario(activo)).doesNotThrowAnyException();
    }

    @Test
    void unUsuarioConUnBloqueoVigenteNoSeInscribe() {
        Usuario bloqueado = usuario(JUGADOR_ID);
        bloqueado.setEstado(EstadoUsuario.BLOQUEADO);

        assertThatThrownBy(() -> comun.validarUsuario(bloqueado))
                .extracting("status", "codigo").containsExactly(HttpStatus.FORBIDDEN, CodigoError.USUARIO_BLOQUEADO);
    }

    @Test
    void unUsuarioQueNoEstaActivoNoSeInscribe() {
        Usuario sinVerificar = usuario(JUGADOR_ID);
        sinVerificar.setEstado(EstadoUsuario.PENDIENTE_VERIFICACION);

        assertThatThrownBy(() -> comun.validarUsuario(sinVerificar))
                .extracting("status", "codigo").containsExactly(HttpStatus.CONFLICT, CodigoError.USUARIO_NO_ACTIVO);
    }

    // --- el torneo ------------------------------------------------------------

    @Test
    void conLaInscripcionAbiertaYElCierreFuturoSePuedeInscribir() {
        assertThatCode(() -> comun.validarTorneoAbierto(torneo)).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @EnumSource(value = EstadoTorneo.class, names = "INSCRIPCION_ABIERTA", mode = EnumSource.Mode.EXCLUDE)
    void sinLaInscripcionAbiertaNoSePuedeCrear(EstadoTorneo estado) {
        torneo.setEstado(estado);

        assertThatThrownBy(() -> comun.validarTorneoAbierto(torneo))
                .extracting("status", "codigo").containsExactly(HttpStatus.CONFLICT, CodigoError.INSCRIPCION_NO_ABIERTA);
    }

    @Test
    void conLaFechaDeCierrePasadaNoSePuedeCrear() {
        torneo.setCierreInscripcionEn(AHORA.minus(Duration.ofMinutes(1)));

        assertThatThrownBy(() -> comun.validarTorneoAbierto(torneo))
                .extracting("status", "codigo").containsExactly(HttpStatus.CONFLICT, CodigoError.INSCRIPCION_NO_ABIERTA);
    }

    @Test
    void justoEnLaFechaDeCierreLaInscripcionYaEstaCerrada() {
        torneo.setCierreInscripcionEn(AHORA);

        assertThatThrownBy(() -> comun.validarTorneoAbierto(torneo))
                .extracting("status", "codigo").containsExactly(HttpStatus.CONFLICT, CodigoError.INSCRIPCION_NO_ABIERTA);
    }

    @Test
    void unTorneoDadoDeBajaNoSeEncuentraAunqueSigaAbierto() {
        torneo.setEliminadoEn(AHORA.minus(Duration.ofHours(1)));

        assertThatThrownBy(() -> comun.validarTorneoAbierto(torneo))
                .extracting("status", "codigo").containsExactly(HttpStatus.NOT_FOUND, CodigoError.TORNEO_NO_ENCONTRADO);
    }

    @Test
    void conElOrganizadorBloqueadoLaInscripcionQuedaSuspendida() {
        when(bloqueoService.estaBloqueado(torneo.getOrganizador())).thenReturn(true);

        assertThatThrownBy(() -> comun.validarOrganizadorNoBloqueado(torneo))
                .extracting("status", "codigo").containsExactly(HttpStatus.CONFLICT, CodigoError.ORGANIZADOR_BLOQUEADO);
    }

    @Test
    void conElOrganizadorSinBloqueoLaInscripcionSigue() {
        assertThatCode(() -> comun.validarOrganizadorNoBloqueado(torneo)).doesNotThrowAnyException();
    }

    // --- quién no se inscribe en el torneo ------------------------------------

    @Test
    void elOrganizadorNoSeInscribeEnSuTorneo() {
        assertThatThrownBy(() -> comun.validarQueNoOrganiza(torneo, ORGANIZADOR_ID))
                .extracting("status", "codigo")
                .containsExactly(HttpStatus.FORBIDDEN, CodigoError.INSCRIPCION_NO_PERMITIDA_EN_TORNEO);
    }

    @Test
    void unArbitroDesignadoNoSeInscribeEnElTorneo() {
        when(torneoRepository.esArbitro(TORNEO_ID, JUGADOR_ID)).thenReturn(true);

        assertThatThrownBy(() -> comun.validarQueNoOrganiza(torneo, JUGADOR_ID))
                .extracting("status", "codigo")
                .containsExactly(HttpStatus.FORBIDDEN, CodigoError.INSCRIPCION_NO_PERMITIDA_EN_TORNEO);
    }

    @Test
    void quienNoOrganizaNiArbitraSeInscribe() {
        assertThatCode(() -> comun.validarQueNoOrganiza(torneo, JUGADOR_ID)).doesNotThrowAnyException();
    }

    // --- el cupo --------------------------------------------------------------

    @Test
    void conElCupoCompletoNoHayLugar() {
        when(inscripcionRepository.countByTorneoIdAndEstado(TORNEO_ID, EstadoInscripcion.CONFIRMADA)).thenReturn(8L);

        assertThatThrownBy(() -> comun.validarCupo(torneo))
                .extracting("status", "codigo").containsExactly(HttpStatus.CONFLICT, CodigoError.CUPO_COMPLETO);
    }

    @Test
    void lasPendientesDePagoNoOcupanCupoAlPagar() {
        // solo se cuentan las confirmadas: si contara otro estado, Mockito corta por el argumento distinto
        when(inscripcionRepository.countByTorneoIdAndEstado(TORNEO_ID, EstadoInscripcion.CONFIRMADA)).thenReturn(7L);

        assertThatCode(() -> comun.validarCupo(torneo)).doesNotThrowAnyException();
    }

    @Test
    void laConfirmacionQueCompletaElCupoCierraLaInscripcion() {
        when(inscripcionRepository.countByTorneoIdAndEstado(TORNEO_ID, EstadoInscripcion.CONFIRMADA)).thenReturn(8L);

        comun.cerrarSiSeCompletoElCupo(torneo);

        verify(cierreInscripcion).cerrar(torneo, MotivoCierre.CUPO, null);
    }

    @Test
    void conLugaresLibresLaInscripcionSigueAbierta() {
        when(inscripcionRepository.countByTorneoIdAndEstado(TORNEO_ID, EstadoInscripcion.CONFIRMADA)).thenReturn(7L);

        comun.cerrarSiSeCompletoElCupo(torneo);

        verifyNoInteractions(cierreInscripcion);
    }

    @Test
    void mientrasCorreElPlazoDeUnaReprogramacionNoSeCierraAunqueSeCompleteElCupo() {
        when(inscripcionRepository.countByTorneoIdAndEstado(TORNEO_ID, EstadoInscripcion.CONFIRMADA)).thenReturn(8L);
        when(reprogramacionRepository.existsByTorneoIdAndPlazoProcesadoEnIsNull(TORNEO_ID)).thenReturn(true);

        comun.cerrarSiSeCompletoElCupo(torneo);

        verifyNoInteractions(cierreInscripcion);
    }

    // --- de quién es ----------------------------------------------------------

    @Test
    void unaInscripcionInexistenteNoSeEncuentra() {
        assertThatThrownBy(() -> comun.buscar(INSCRIPCION_ID))
                .extracting("status", "codigo").containsExactly(HttpStatus.NOT_FOUND, CodigoError.INSCRIPCION_NO_ENCONTRADA);
    }

    @Test
    void laIndividualEsSoloDeSuParticipante() {
        Inscripcion inscripcion = individual(INSCRIPCION_ID, torneo, usuario(JUGADOR_ID), EstadoInscripcion.BORRADOR);

        assertThat(comun.esDe(inscripcion, JUGADOR_ID)).isTrue();
        assertThat(comun.esDe(inscripcion, ORGANIZADOR_ID)).isFalse();
    }

    @Test
    void laDeEquipoEsDeSuCapitanYNoDeLosJugadores() {
        Inscripcion inscripcion = deEquipo(INSCRIPCION_ID, torneo, equipo(EQUIPO_ID, usuario(CAPITAN_ID)),
                EstadoInscripcion.BORRADOR);

        assertThat(comun.esDe(inscripcion, CAPITAN_ID)).isTrue();
        assertThat(comun.esDe(inscripcion, JUGADOR_ID)).isFalse();
    }

    @Test
    void sinTitularLaInscripcionNoEsDeNadie() {
        Inscripcion inscripcion = individual(INSCRIPCION_ID, torneo, null, EstadoInscripcion.BORRADOR);

        assertThat(comun.esDe(inscripcion, JUGADOR_ID)).isFalse();
    }

    // --- sumar al equipo ------------------------------------------------------

    @Test
    void losJugadoresQueTodaviaNoSonIntegrantesSeSumanAlEquipo() {
        Equipo equipo = equipo(EQUIPO_ID, usuario(CAPITAN_ID));

        comun.sumarAlEquipo(equipo, List.of(usuario(JUGADOR_ID)));

        ArgumentCaptor<UsuarioEquipo> integrante = ArgumentCaptor.forClass(UsuarioEquipo.class);
        verify(usuarioEquipoRepository).save(integrante.capture());
        assertThat(integrante.getValue().getId()).isEqualTo(new UsuarioEquipoId(JUGADOR_ID, EQUIPO_ID));
        assertThat(integrante.getValue().getEliminadoEn()).isNull();
    }

    @Test
    void elIntegranteDadoDeBajaQueEntraSeReactiva() {
        Equipo equipo = equipo(EQUIPO_ID, usuario(CAPITAN_ID));
        Usuario exIntegrante = usuario(JUGADOR_ID);
        UsuarioEquipo dadoDeBaja = new UsuarioEquipo(exIntegrante, equipo);
        dadoDeBaja.setEliminadoEn(AHORA.minus(Duration.ofDays(3)));
        when(usuarioEquipoRepository.findById(new UsuarioEquipoId(JUGADOR_ID, EQUIPO_ID))).thenReturn(Optional.of(dadoDeBaja));

        comun.sumarAlEquipo(equipo, List.of(exIntegrante));

        assertThat(dadoDeBaja.getEliminadoEn()).isNull();
        verify(usuarioEquipoRepository, never()).save(any());
    }

    // --- el detalle -----------------------------------------------------------

    @Test
    void laInscripcionIndividualNoTieneNominaNiReparto() {
        Inscripcion inscripcion = individual(INSCRIPCION_ID, torneo, usuario(JUGADOR_ID), EstadoInscripcion.BORRADOR);

        InscripcionDetalle detalle = comun.detalleDe(inscripcion, JUGADOR_ID);

        assertThat(detalle.nomina()).isNull();
        assertThat(detalle.reparto()).isNull();
    }

    @Test
    void elRepartoVaEnElOrdenDeLaNomina() {
        Usuario capitan = usuario(CAPITAN_ID);
        Inscripcion inscripcion = deEquipo(INSCRIPCION_ID, torneo, equipo(EQUIPO_ID, capitan), EstadoInscripcion.CONFIRMADA);
        when(nominaRepository.jugadoresDe(INSCRIPCION_ID)).thenReturn(List.of(capitan, usuario(JUGADOR_ID)));
        when(nominaRepository.findAllByIdInscripcionId(INSCRIPCION_ID)).thenReturn(List.of(
                new Nomina(JUGADOR_ID, EQUIPO_ID, INSCRIPCION_ID, new BigDecimal("40.00")),
                new Nomina(CAPITAN_ID, EQUIPO_ID, INSCRIPCION_ID, new BigDecimal("60.00"))));

        InscripcionDetalle detalle = comun.detalleDe(inscripcion, CAPITAN_ID);

        assertThat(detalle.nomina()).extracting(UsuarioPublico::id).containsExactly(CAPITAN_ID, JUGADOR_ID);
        assertThat(detalle.reparto()).containsExactly(
                new RepartoIntegrante(CAPITAN_ID, new BigDecimal("60.00")),
                new RepartoIntegrante(JUGADOR_ID, new BigDecimal("40.00")));
    }

    @Test
    void conAlguienSinPorcentajeElEquipoSeLiquidaConTodoAlCapitanYNoHayReparto() {
        Usuario capitan = usuario(CAPITAN_ID);
        Inscripcion inscripcion = deEquipo(INSCRIPCION_ID, torneo, equipo(EQUIPO_ID, capitan), EstadoInscripcion.CONFIRMADA);
        when(nominaRepository.jugadoresDe(INSCRIPCION_ID)).thenReturn(List.of(capitan, usuario(JUGADOR_ID)));
        when(nominaRepository.findAllByIdInscripcionId(INSCRIPCION_ID)).thenReturn(List.of(
                new Nomina(CAPITAN_ID, EQUIPO_ID, INSCRIPCION_ID, new BigDecimal("100.00")),
                new Nomina(JUGADOR_ID, EQUIPO_ID, INSCRIPCION_ID, null)));

        InscripcionDetalle detalle = comun.detalleDe(inscripcion, CAPITAN_ID);

        assertThat(detalle.nomina()).extracting(UsuarioPublico::id).containsExactly(CAPITAN_ID, JUGADOR_ID);
        assertThat(detalle.reparto()).isNull();
    }
}
