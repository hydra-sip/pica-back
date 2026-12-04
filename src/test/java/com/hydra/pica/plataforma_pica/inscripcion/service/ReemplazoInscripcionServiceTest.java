package com.hydra.pica.plataforma_pica.inscripcion.service;

import static com.hydra.pica.plataforma_pica.inscripcion.service.Entidades.AHORA;
import static com.hydra.pica.plataforma_pica.inscripcion.service.Entidades.CAPITAN_ID;
import static com.hydra.pica.plataforma_pica.inscripcion.service.Entidades.EQUIPO_ID;
import static com.hydra.pica.plataforma_pica.inscripcion.service.Entidades.INSCRIPCION_ID;
import static com.hydra.pica.plataforma_pica.inscripcion.service.Entidades.JUGADOR_ID;
import static com.hydra.pica.plataforma_pica.inscripcion.service.Entidades.TORNEO_ID;
import static com.hydra.pica.plataforma_pica.inscripcion.service.Entidades.deEquipo;
import static com.hydra.pica.plataforma_pica.inscripcion.service.Entidades.equipo;
import static com.hydra.pica.plataforma_pica.inscripcion.service.Entidades.individual;
import static com.hydra.pica.plataforma_pica.inscripcion.service.Entidades.torneo;
import static com.hydra.pica.plataforma_pica.inscripcion.service.Entidades.usuario;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Named.named;
import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import com.hydra.pica.plataforma_pica.common.error.ApiException;
import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import com.hydra.pica.plataforma_pica.common.error.ConflictoException;
import com.hydra.pica.plataforma_pica.common.error.ProhibidoException;
import com.hydra.pica.plataforma_pica.equipo.domain.Equipo;
import com.hydra.pica.plataforma_pica.equipo.domain.Nomina;
import com.hydra.pica.plataforma_pica.equipo.domain.NominaId;
import com.hydra.pica.plataforma_pica.equipo.repository.NominaRepository;
import com.hydra.pica.plataforma_pica.inscripcion.domain.EstadoInscripcion;
import com.hydra.pica.plataforma_pica.inscripcion.domain.Inscripcion;
import com.hydra.pica.plataforma_pica.inscripcion.domain.Reemplazo;
import com.hydra.pica.plataforma_pica.inscripcion.dto.ReemplazoRequest;
import com.hydra.pica.plataforma_pica.inscripcion.event.JugadoresInvitados;
import com.hydra.pica.plataforma_pica.inscripcion.repository.InscripcionRepository;
import com.hydra.pica.plataforma_pica.inscripcion.repository.ReemplazoRepository;
import com.hydra.pica.plataforma_pica.torneo.domain.TipoParticipante;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;
import com.hydra.pica.plataforma_pica.user.domain.Usuario;
import com.hydra.pica.plataforma_pica.user.dto.UsuarioPublico;
import com.hydra.pica.plataforma_pica.user.repository.UsuarioRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;

/**
 * El reemplazo de un jugador en la nómina de un equipo confirmado, con los repositorios mockeados: quién puede salir
 * y entrar, y qué se guarda. El cambio de la nómina contra la base y el historial siguen en la integración.
 */
@ExtendWith(MockitoExtension.class)
class ReemplazoInscripcionServiceTest {

    // el jugador de la nómina sale y entra uno nuevo
    private static final long SALE_ID = JUGADOR_ID;
    private static final long ENTRA_ID = 4;
    private static final long AUSENTE_ID = 5;
    private static final List<EstadoInscripcion> ACTIVAS =
            List.of(EstadoInscripcion.PENDIENTE_PAGO, EstadoInscripcion.CONFIRMADA);

    @Mock private InscripcionRepository inscripcionRepository;
    @Mock private UsuarioRepository usuarioRepository;
    @Mock private NominaRepository nominaRepository;
    @Mock private ReemplazoRepository reemplazoRepository;
    @Mock private InscripcionComun comun;
    @Mock private ApplicationEventPublisher eventos;
    @Spy private Clock clock = Clock.fixed(AHORA, ZoneOffset.UTC);

    @InjectMocks private ReemplazoInscripcionService service;

    private final Usuario capitan = usuario(CAPITAN_ID);
    private final Usuario sale = usuario(SALE_ID);
    private final Usuario entra = usuario(ENTRA_ID);
    private final Torneo torneo = torneo(TipoParticipante.EQUIPO);
    private final Equipo equipo = equipo(EQUIPO_ID, capitan);

    // --- el pedido ------------------------------------------------------------

    @Test
    void noPermiteReemplazarsePorElMismoUsuario() {
        assertThatThrownBy(() -> service.reemplazar(CAPITAN_ID, INSCRIPCION_ID, new ReemplazoRequest(SALE_ID, SALE_ID)))
                .extracting("status", "codigo").containsExactly(HttpStatus.BAD_REQUEST, CodigoError.VALIDACION);
        verifyNoInteractions(inscripcionRepository, nominaRepository);
    }

    @ParameterizedTest
    @MethodSource("pedidosIncompletos")
    void hayQueIndicarQuienSaleYQuienEntra(ReemplazoRequest pedido) {
        assertThatThrownBy(() -> service.reemplazar(CAPITAN_ID, INSCRIPCION_ID, pedido))
                .extracting("status", "codigo").containsExactly(HttpStatus.BAD_REQUEST, CodigoError.VALIDACION);
        verifyNoInteractions(inscripcionRepository, nominaRepository);
    }

    static Stream<Arguments> pedidosIncompletos() {
        return Stream.of(
                arguments(named("sin cuerpo", null)),
                arguments(named("sin el que sale", new ReemplazoRequest(null, ENTRA_ID))),
                arguments(named("sin el que entra", new ReemplazoRequest(SALE_ID, null))));
    }

    // --- la inscripción -------------------------------------------------------

    @Test
    void soloElCapitanReemplazaYParaLosDemasLaInscripcionNoExiste() {
        when(comun.noEncontrada(INSCRIPCION_ID)).thenCallRealMethod();

        assertThatThrownBy(() -> service.reemplazar(JUGADOR_ID, INSCRIPCION_ID, pedido()))
                .extracting("status", "codigo").containsExactly(HttpStatus.NOT_FOUND, CodigoError.INSCRIPCION_NO_ENCONTRADA);
        verifyNoInteractions(nominaRepository);
    }

    @Test
    void unaInscripcionIndividualNoTieneNominaParaReemplazar() {
        cuandoSeReemplazaEn(individual(INSCRIPCION_ID, torneo, capitan, EstadoInscripcion.CONFIRMADA));

        assertThatThrownBy(() -> service.reemplazar(CAPITAN_ID, INSCRIPCION_ID, pedido()))
                .extracting("status", "codigo").containsExactly(HttpStatus.CONFLICT, CodigoError.REEMPLAZO_INVALIDO);
    }

    @ParameterizedTest
    @EnumSource(value = EstadoInscripcion.class, names = "CONFIRMADA", mode = EnumSource.Mode.EXCLUDE)
    void soloSeReemplazaEnUnaInscripcionConfirmada(EstadoInscripcion estado) {
        cuandoSeReemplazaEn(deEquipo(INSCRIPCION_ID, torneo, equipo, estado));

        assertThatThrownBy(() -> service.reemplazar(CAPITAN_ID, INSCRIPCION_ID, pedido()))
                .extracting("status", "codigo").containsExactly(HttpStatus.CONFLICT, CodigoError.INSCRIPCION_NO_EDITABLE);
        verifyNoInteractions(nominaRepository);
    }

    @Test
    void noPermiteReemplazarConElTorneoYaCerrado() {
        cuandoSeReemplazaEnLaConfirmada();
        doThrow(new ConflictoException(CodigoError.INSCRIPCION_NO_ABIERTA, "cerrada")).when(comun).validarTorneoAbierto(torneo);

        assertThatThrownBy(() -> service.reemplazar(CAPITAN_ID, INSCRIPCION_ID, pedido()))
                .extracting("status", "codigo").containsExactly(HttpStatus.CONFLICT, CodigoError.INSCRIPCION_NO_ABIERTA);
        verifyNoInteractions(nominaRepository, reemplazoRepository);
    }

    // --- quién sale y quién entra ---------------------------------------------

    @Test
    void elJugadorQueEntraTieneQueExistir() {
        cuandoSeReemplazaEnLaConfirmada();

        assertThatThrownBy(() -> service.reemplazar(CAPITAN_ID, INSCRIPCION_ID, pedido()))
                .extracting("status", "codigo").containsExactly(HttpStatus.NOT_FOUND, CodigoError.USUARIO_NO_ENCONTRADO);
    }

    @ParameterizedTest(name = "sale: {0}")
    @ValueSource(longs = {CAPITAN_ID, AUSENTE_ID})
    void noPermiteQueElCapitanSalgaNiQueSalgaUnJugadorAusente(long saleId) {
        cuandoSeReemplazaEnLaConfirmada();
        when(usuarioRepository.findById(ENTRA_ID)).thenReturn(Optional.of(entra));

        assertThatThrownBy(() -> service.reemplazar(CAPITAN_ID, INSCRIPCION_ID, new ReemplazoRequest(saleId, ENTRA_ID)))
                .extracting("status", "codigo").containsExactly(HttpStatus.CONFLICT, CodigoError.REEMPLAZO_INVALIDO);
        verify(nominaRepository, never()).deleteById(any());
    }

    @Test
    void elQueEntraNoPuedeFigurarEnOtraInscripcionActivaDelTorneo() {
        cuandoSeReemplazaEnLaConfirmada();
        conLosDosJugadores();
        when(nominaRepository.figuraEnOtraInscripcion(TORNEO_ID, ENTRA_ID, ACTIVAS, INSCRIPCION_ID)).thenReturn(true);

        assertThatThrownBy(() -> service.reemplazar(CAPITAN_ID, INSCRIPCION_ID, pedido()))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.JUGADOR_YA_INSCRIPTO);
                    assertThat(e.getPropiedades())
                            .containsEntry("jugador", new UsuarioPublico(ENTRA_ID, "usuario4", "Nombre4", "Apellido4"));
                });
        verify(comun, never()).sumarAlEquipo(any(), any());
        verify(nominaRepository, never()).deleteById(any());
    }

    @Test
    void elQueEntraConUnBloqueoVigenteSeRechazaYNoSeSumaAlEquipo() {
        cuandoSeReemplazaEnLaConfirmada();
        conLosDosJugadores();
        doThrow(new ProhibidoException(CodigoError.USUARIO_BLOQUEADO, "bloqueado")).when(comun).validarUsuario(entra);

        assertThatThrownBy(() -> service.reemplazar(CAPITAN_ID, INSCRIPCION_ID, pedido()))
                .extracting("status", "codigo").containsExactly(HttpStatus.FORBIDDEN, CodigoError.USUARIO_BLOQUEADO);
        verify(comun, never()).sumarAlEquipo(any(), any());
    }

    @Test
    void elOrganizadorOUnArbitroDelTorneoNoEntraEnUnaNomina() {
        cuandoSeReemplazaEnLaConfirmada();
        conLosDosJugadores();
        doThrow(new ProhibidoException(CodigoError.INSCRIPCION_NO_PERMITIDA_EN_TORNEO, "arbitra"))
                .when(comun).validarQueNoOrganiza(torneo, ENTRA_ID);

        assertThatThrownBy(() -> service.reemplazar(CAPITAN_ID, INSCRIPCION_ID, pedido()))
                .extracting("status", "codigo")
                .containsExactly(HttpStatus.FORBIDDEN, CodigoError.INSCRIPCION_NO_PERMITIDA_EN_TORNEO);
        verify(comun, never()).sumarAlEquipo(any(), any());
    }

    // --- lo que se guarda -----------------------------------------------------

    @Test
    void elReemplazoQuedaPendienteSinTocarLaNominaYSeInvitaAlQueEntra() {
        Inscripcion confirmada = cuandoSeReemplazaEnLaConfirmada();
        conLosDosJugadores();

        service.reemplazar(CAPITAN_ID, INSCRIPCION_ID, pedido());

        verify(nominaRepository, never()).deleteById(any());
        verify(nominaRepository, never()).saveAndFlush(any());
        verify(comun, never()).sumarAlEquipo(any(), any());
        verify(comun).invitarAlEquipo(equipo, entra);
        ArgumentCaptor<Reemplazo> reemplazo = ArgumentCaptor.forClass(Reemplazo.class);
        verify(reemplazoRepository).saveAndFlush(reemplazo.capture());
        assertThat(reemplazo.getValue())
                .extracting(Reemplazo::getInscripcion, Reemplazo::getEquipo, Reemplazo::getSale, Reemplazo::getEntra,
                        Reemplazo::getRealizadoPor, Reemplazo::getAceptadoEn)
                .containsExactly(confirmada, equipo, sale, entra, capitan, null);
        verify(eventos).publishEvent(new JugadoresInvitados(INSCRIPCION_ID, List.of(ENTRA_ID), true));
    }

    @Test
    void alAceptarElQueEntraHeredaElPorcentajeDelQueSaleYQuedaAceptado() {
        Inscripcion confirmada = deEquipo(INSCRIPCION_ID, torneo, equipo, EstadoInscripcion.CONFIRMADA);
        Reemplazo pendiente = new Reemplazo(confirmada, equipo, sale, entra, capitan);
        conElQueSaleEnLaNomina();
        when(nominaRepository.findById(new NominaId(SALE_ID, EQUIPO_ID, INSCRIPCION_ID)))
                .thenReturn(Optional.of(new Nomina(SALE_ID, EQUIPO_ID, INSCRIPCION_ID, new BigDecimal("30.00"))));

        service.aplicar(confirmada, pendiente, torneo);

        verify(nominaRepository).deleteById(new NominaId(SALE_ID, EQUIPO_ID, INSCRIPCION_ID));
        Nomina nueva = nominaGuardada();
        assertThat(nueva.getId()).isEqualTo(new NominaId(ENTRA_ID, EQUIPO_ID, INSCRIPCION_ID));
        assertThat(nueva.getPctPremio()).isEqualTo(new BigDecimal("30.00"));
        assertThat(nueva.getAceptadaEn()).isEqualTo(AHORA);
        verify(comun).sumarAlEquipo(equipo, List.of(entra));
        assertThat(pendiente.getAceptadoEn()).isEqualTo(AHORA);
    }

    @Test
    void enUnaInscripcionSinRepartoElQueEntraTambienQuedaSinPorcentaje() {
        Inscripcion confirmada = deEquipo(INSCRIPCION_ID, torneo, equipo, EstadoInscripcion.CONFIRMADA);
        conElQueSaleEnLaNomina();
        when(nominaRepository.findById(new NominaId(SALE_ID, EQUIPO_ID, INSCRIPCION_ID)))
                .thenReturn(Optional.of(new Nomina(SALE_ID, EQUIPO_ID, INSCRIPCION_ID, null)));

        service.aplicar(confirmada, new Reemplazo(confirmada, equipo, sale, entra, capitan), torneo);

        assertThat(nominaGuardada().getPctPremio()).isNull();
    }

    @Test
    void siMientrasTantoElQueEntraSeAnotoEnOtroEquipoNoSeAplica() {
        Inscripcion confirmada = deEquipo(INSCRIPCION_ID, torneo, equipo, EstadoInscripcion.CONFIRMADA);
        conElQueSaleEnLaNomina();
        when(nominaRepository.figuraEnOtraInscripcion(TORNEO_ID, ENTRA_ID, ACTIVAS, INSCRIPCION_ID)).thenReturn(true);

        assertThatThrownBy(() -> service.aplicar(confirmada, new Reemplazo(confirmada, equipo, sale, entra, capitan), torneo))
                .extracting("status", "codigo").containsExactly(HttpStatus.CONFLICT, CodigoError.JUGADOR_YA_INSCRIPTO);
        verify(nominaRepository, never()).deleteById(any());
    }

    // --- historial ------------------------------------------------------------

    @Test
    void paraQuienNoEstaEnLaInscripcionElHistorialNoExiste() {
        when(comun.buscar(INSCRIPCION_ID)).thenReturn(deEquipo(INSCRIPCION_ID, torneo, equipo, EstadoInscripcion.CONFIRMADA));
        when(comun.noEncontrada(INSCRIPCION_ID)).thenCallRealMethod();

        assertThatThrownBy(() -> service.reemplazos(AUSENTE_ID, INSCRIPCION_ID))
                .extracting("status", "codigo").containsExactly(HttpStatus.NOT_FOUND, CodigoError.INSCRIPCION_NO_ENCONTRADA);
        verifyNoInteractions(reemplazoRepository);
    }

    // --- escenario ------------------------------------------------------------

    private static ReemplazoRequest pedido() {
        return new ReemplazoRequest(SALE_ID, ENTRA_ID);
    }

    // la inscripción es del capitán y el torneo queda bloqueado
    private Inscripcion cuandoSeReemplazaEn(Inscripcion inscripcion) {
        when(inscripcionRepository.torneoIdDeInscripcionPropia(INSCRIPCION_ID, CAPITAN_ID)).thenReturn(Optional.of(TORNEO_ID));
        when(comun.torneoBloqueado(TORNEO_ID)).thenReturn(torneo);
        when(comun.buscar(INSCRIPCION_ID)).thenReturn(inscripcion);
        return inscripcion;
    }

    private Inscripcion cuandoSeReemplazaEnLaConfirmada() {
        return cuandoSeReemplazaEn(deEquipo(INSCRIPCION_ID, torneo, equipo, EstadoInscripcion.CONFIRMADA));
    }

    // los dos existen, el que sale está en la nómina y el que entra todavía no
    private void conLosDosJugadores() {
        when(usuarioRepository.findById(ENTRA_ID)).thenReturn(Optional.of(entra));
        when(usuarioRepository.findById(SALE_ID)).thenReturn(Optional.of(sale));
        when(nominaRepository.existsByIdInscripcionIdAndIdUsuarioId(INSCRIPCION_ID, SALE_ID)).thenReturn(true);
        when(nominaRepository.existsByIdInscripcionIdAndIdUsuarioId(INSCRIPCION_ID, ENTRA_ID)).thenReturn(false);
    }

    private void conElQueSaleEnLaNomina() {
        when(usuarioRepository.findById(SALE_ID)).thenReturn(Optional.of(sale));
        when(nominaRepository.existsByIdInscripcionIdAndIdUsuarioId(INSCRIPCION_ID, SALE_ID)).thenReturn(true);
        when(nominaRepository.existsByIdInscripcionIdAndIdUsuarioId(INSCRIPCION_ID, ENTRA_ID)).thenReturn(false);
    }

    private Nomina nominaGuardada() {
        ArgumentCaptor<Nomina> fila = ArgumentCaptor.forClass(Nomina.class);
        verify(nominaRepository).saveAndFlush(fila.capture());
        return fila.getValue();
    }
}
