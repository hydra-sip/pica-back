package com.hydra.pica.plataforma_pica.inscripcion.service;

import static com.hydra.pica.plataforma_pica.inscripcion.service.Entidades.AHORA;
import static com.hydra.pica.plataforma_pica.inscripcion.service.Entidades.CAPITAN_ID;
import static com.hydra.pica.plataforma_pica.inscripcion.service.Entidades.EQUIPO_ID;
import static com.hydra.pica.plataforma_pica.inscripcion.service.Entidades.INSCRIPCION_ID;
import static com.hydra.pica.plataforma_pica.inscripcion.service.Entidades.JUGADOR_ID;
import static com.hydra.pica.plataforma_pica.inscripcion.service.Entidades.ORGANIZADOR_ID;
import static com.hydra.pica.plataforma_pica.inscripcion.service.Entidades.TORNEO_ID;
import static com.hydra.pica.plataforma_pica.inscripcion.service.Entidades.conId;
import static com.hydra.pica.plataforma_pica.inscripcion.service.Entidades.deEquipo;
import static com.hydra.pica.plataforma_pica.inscripcion.service.Entidades.equipo;
import static com.hydra.pica.plataforma_pica.inscripcion.service.Entidades.individual;
import static com.hydra.pica.plataforma_pica.inscripcion.service.Entidades.torneo;
import static com.hydra.pica.plataforma_pica.inscripcion.service.Entidades.usuario;
import static com.hydra.pica.plataforma_pica.inscripcion.service.Entidades.violacionDe;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.api.Named.named;
import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.Duration;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.stream.Stream;

import com.hydra.pica.plataforma_pica.common.error.ApiException;
import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import com.hydra.pica.plataforma_pica.common.error.ConflictoException;
import com.hydra.pica.plataforma_pica.common.error.ProhibidoException;
import com.hydra.pica.plataforma_pica.control.domain.AccionAuditoria;
import com.hydra.pica.plataforma_pica.control.domain.Auditoria;
import com.hydra.pica.plataforma_pica.control.repository.AuditoriaRepository;
import com.hydra.pica.plataforma_pica.equipo.domain.Equipo;
import com.hydra.pica.plataforma_pica.equipo.domain.Nomina;
import com.hydra.pica.plataforma_pica.equipo.domain.NominaId;
import com.hydra.pica.plataforma_pica.equipo.repository.EquipoRepository;
import com.hydra.pica.plataforma_pica.equipo.repository.NominaRepository;
import com.hydra.pica.plataforma_pica.inscripcion.domain.EstadoInscripcion;
import com.hydra.pica.plataforma_pica.inscripcion.domain.Inscripcion;
import com.hydra.pica.plataforma_pica.inscripcion.dto.InscripcionDetalle;
import com.hydra.pica.plataforma_pica.inscripcion.dto.InscripcionEquipoRequest;
import com.hydra.pica.plataforma_pica.inscripcion.dto.InscripcionResumen;
import com.hydra.pica.plataforma_pica.inscripcion.dto.RepartoIntegrante;
import com.hydra.pica.plataforma_pica.inscripcion.event.JugadoresInvitados;
import com.hydra.pica.plataforma_pica.inscripcion.repository.InscripcionRepository;
import com.hydra.pica.plataforma_pica.inscripcion.repository.ReemplazoRepository;
import com.hydra.pica.plataforma_pica.torneo.domain.TipoParticipante;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;
import com.hydra.pica.plataforma_pica.torneo.repository.TorneoRepository;
import com.hydra.pica.plataforma_pica.user.domain.Usuario;
import com.hydra.pica.plataforma_pica.user.dto.UsuarioPublico;
import com.hydra.pica.plataforma_pica.user.repository.UsuarioRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.springframework.context.ApplicationEventPublisher;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;

/**
 * Las reglas de {@link InscripcionService} que se deciden en Java, con los repositorios mockeados. Lo común
 * (usuario, torneo abierto, cupo, organizador y árbitros) también está mockeado: sus reglas se prueban en
 * {@link InscripcionComunTest}, y acá que se apliquen a quien corresponde y que, si fallan, no quede nada guardado.
 * Lo que depende de las consultas y de la base sigue en los tests de integración.
 */
@ExtendWith(MockitoExtension.class)
class InscripcionServiceTest {

    private static final long OTRO_ID = 9;
    private static final List<EstadoInscripcion> ACTIVAS =
            List.of(EstadoInscripcion.PENDIENTE_PAGO, EstadoInscripcion.CONFIRMADA);

    @Mock private InscripcionRepository inscripcionRepository;
    @Mock private TorneoRepository torneoRepository;
    @Mock private UsuarioRepository usuarioRepository;
    @Mock private EquipoRepository equipoRepository;
    @Mock private NominaRepository nominaRepository;
    @Mock private AuditoriaRepository auditoriaRepository;
    @Mock private InscripcionComun comun;
    @Mock private ReemplazoRepository reemplazoRepository;
    @Mock private ApplicationEventPublisher eventos;

    private InscripcionService service;

    private final Usuario jugador = usuario(JUGADOR_ID);
    private final Usuario capitan = usuario(CAPITAN_ID);
    private final Torneo torneoIndividual = torneo(TipoParticipante.INDIVIDUAL);
    private final Torneo porEquipos = torneo(TipoParticipante.EQUIPO);
    private final Equipo equipo = equipo(EQUIPO_ID, capitan);

    @BeforeEach
    void armar() {
        service = new InscripcionService(inscripcionRepository, torneoRepository, usuarioRepository, equipoRepository,
                nominaRepository, reemplazoRepository, auditoriaRepository, comun, eventos,
                Clock.fixed(AHORA, ZoneOffset.UTC));
    }

    // --- crear ----------------------------------------------------------------

    @Test
    void unTorneoInexistenteGanaSobreUnUsuarioNoActivo() {
        assertThatThrownBy(() -> service.crear(JUGADOR_ID, TORNEO_ID, null))
                .extracting("status", "codigo").containsExactly(HttpStatus.NOT_FOUND, CodigoError.TORNEO_NO_ENCONTRADO);

        // ni se llegó a mirar al usuario
        verifyNoInteractions(usuarioRepository, comun);
    }

    @Test
    void unTorneoPorEquiposPideElEquipoYLaNomina() {
        cuandoSeCrea(porEquipos, jugador);

        assertThatThrownBy(() -> service.crear(JUGADOR_ID, TORNEO_ID, null))
                .extracting("status", "codigo").containsExactly(HttpStatus.BAD_REQUEST, CodigoError.VALIDACION);
    }

    @Test
    void unTorneoIndividualNoLlevaEquipoNiNomina() {
        cuandoSeCrea(torneoIndividual, jugador);

        assertThatThrownBy(() -> service.crear(JUGADOR_ID, TORNEO_ID, existente()))
                .extracting("status", "codigo").containsExactly(HttpStatus.BAD_REQUEST, CodigoError.VALIDACION);
    }

    @Test
    void conUnaConfirmadaTampocoSeInscribeDeNuevoYElErrorTraeSuId() {
        cuandoSeCrea(torneoIndividual, jugador);
        when(inscripcionRepository.existsByTorneoIdAndUsuarioIdAndEstadoIn(TORNEO_ID, JUGADOR_ID, ACTIVAS)).thenReturn(true);
        when(inscripcionRepository.findFirstByTorneoIdAndUsuarioIdAndEstadoIn(TORNEO_ID, JUGADOR_ID, ACTIVAS))
                .thenReturn(Optional.of(individual(21, torneoIndividual, jugador, EstadoInscripcion.CONFIRMADA)));

        assertThatThrownBy(() -> service.crear(JUGADOR_ID, TORNEO_ID, null))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.INSCRIPCION_DUPLICADA);
                    assertThat(e.getPropiedades()).containsEntry("inscripcionId", 21L);
                });
        verify(inscripcionRepository, never()).saveAndFlush(any());
    }

    @Test
    void elErrorPorUnBorradorExistenteTraeSuIdEnUnCampoAparte() {
        cuandoSeCrea(torneoIndividual, jugador);
        when(inscripcionRepository.borradoresDe(TORNEO_ID, JUGADOR_ID)).thenReturn(List.of(15L, 18L));

        assertThatThrownBy(() -> service.crear(JUGADOR_ID, TORNEO_ID, null))
                .hasMessageContaining("borrador 15")
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.INSCRIPCION_DUPLICADA);
                    assertThat(e.getPropiedades()).containsEntry("inscripcionId", 15L);
                });
    }

    // --- crear el borrador de un equipo ---------------------------------------

    @Test
    void elNombreDelEquipoNuevoNoPuedeEstarEnBlanco() {
        cuandoSeCrea(porEquipos, capitan);

        assertThatThrownBy(() -> service.crear(CAPITAN_ID, TORNEO_ID, nuevo("   ")))
                .extracting("status", "codigo").containsExactly(HttpStatus.BAD_REQUEST, CodigoError.VALIDACION);
        verifyNoInteractions(equipoRepository);
    }

    @ParameterizedTest
    @MethodSource("equipoYNombreALaVezONinguno")
    void hayQueMandarUnEquipoOElNombreDeUnoNuevoPeroNoLosDos(InscripcionEquipoRequest pedido) {
        cuandoSeCrea(porEquipos, capitan);

        assertThatThrownBy(() -> service.crear(CAPITAN_ID, TORNEO_ID, pedido))
                .extracting("status", "codigo").containsExactly(HttpStatus.BAD_REQUEST, CodigoError.VALIDACION);
    }

    static Stream<Arguments> equipoYNombreALaVezONinguno() {
        return Stream.of(
                arguments(named("los dos", new InscripcionEquipoRequest(EQUIPO_ID, "Los Zorros", List.of()))),
                arguments(named("ninguno", new InscripcionEquipoRequest(null, null, List.of()))));
    }

    @Test
    void unaNominaConUnJugadorSinIdEsUn400() {
        cuandoSeCrea(porEquipos, capitan);

        assertThatThrownBy(() -> service.crear(CAPITAN_ID, TORNEO_ID,
                new InscripcionEquipoRequest(EQUIPO_ID, null, Arrays.asList(JUGADOR_ID, null))))
                .extracting("status", "codigo").containsExactly(HttpStatus.BAD_REQUEST, CodigoError.VALIDACION);
    }

    @Test
    void laNominaTieneAlCapitanPrimeroYACadaJugadorUnaVezConElPremioEnPartesIguales() {
        cuandoSeCrea(porEquipos, capitan);
        conElEquipo(equipo);
        when(usuarioRepository.findById(JUGADOR_ID)).thenReturn(Optional.of(jugador));
        guardaConId();

        service.crear(CAPITAN_ID, TORNEO_ID, existente(JUGADOR_ID, CAPITAN_ID, JUGADOR_ID));

        assertThat(nominaGuardada()).extracting(Nomina::getId, Nomina::getPctPremio).containsExactly(
                tuple(new NominaId(CAPITAN_ID, EQUIPO_ID, INSCRIPCION_ID), new BigDecimal("50.00")),
                tuple(new NominaId(JUGADOR_ID, EQUIPO_ID, INSCRIPCION_ID), new BigDecimal("50.00")));
        // el capitán entra aceptado; el jugador queda invitado hasta que acepte
        assertThat(nominaGuardada()).extracting(Nomina::getAceptadaEn).containsExactly(AHORA, null);
        verify(comun).sumarAlEquipo(equipo, List.of(capitan));
        verify(comun).invitarAlEquipo(equipo, jugador);
        verify(eventos).publishEvent(new JugadoresInvitados(INSCRIPCION_ID, List.of(JUGADOR_ID), false));
    }

    @Test
    void sinNominaCargadaElBorradorTieneSoloAlCapitanConTodoElPremio() {
        cuandoSeCrea(porEquipos, capitan);
        conElEquipo(equipo);
        guardaConId();

        service.crear(CAPITAN_ID, TORNEO_ID, new InscripcionEquipoRequest(EQUIPO_ID, null, null));

        assertThat(nominaGuardada()).extracting(Nomina::getId, Nomina::getPctPremio).containsExactly(
                tuple(new NominaId(CAPITAN_ID, EQUIPO_ID, INSCRIPCION_ID), new BigDecimal("100.00")));
    }

    @Test
    void unJugadorQueNoExisteSeRechaza() {
        cuandoSeCrea(porEquipos, capitan);
        conElEquipo(equipo);
        when(usuarioRepository.findById(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.crear(CAPITAN_ID, TORNEO_ID, existente(99L)))
                .extracting("status", "codigo").containsExactly(HttpStatus.NOT_FOUND, CodigoError.USUARIO_NO_ENCONTRADO);
        verify(inscripcionRepository, never()).saveAndFlush(any());
    }

    @Test
    void siUnJugadorEsInvalidoNoSeCreaElEquipoNuevoNiSeSumaANadie() {
        cuandoSeCrea(porEquipos, capitan);
        when(usuarioRepository.findById(JUGADOR_ID)).thenReturn(Optional.of(jugador));
        lenient().doThrow(new ConflictoException(CodigoError.USUARIO_NO_ACTIVO, "no está activo"))
                .when(comun).validarUsuario(jugador);

        assertThatThrownBy(() -> service.crear(CAPITAN_ID, TORNEO_ID, nuevo("Los Zorros", JUGADOR_ID)))
                .extracting("status", "codigo").containsExactly(HttpStatus.CONFLICT, CodigoError.USUARIO_NO_ACTIVO);
        verify(equipoRepository, never()).save(any());
        verify(comun, never()).sumarAlEquipo(any(), any());
        verifyNoInteractions(nominaRepository);
    }

    @Test
    void elOrganizadorNoSeCargaEnLaNominaDelBorradorYNoQuedaNadaGuardado() {
        cuandoSeCrea(porEquipos, capitan);
        when(usuarioRepository.findById(ORGANIZADOR_ID)).thenReturn(Optional.of(porEquipos.getOrganizador()));
        lenient().doThrow(new ProhibidoException(CodigoError.INSCRIPCION_NO_PERMITIDA_EN_TORNEO, "organiza"))
                .when(comun).validarQueNoOrganiza(porEquipos, ORGANIZADOR_ID);

        assertThatThrownBy(() -> service.crear(CAPITAN_ID, TORNEO_ID, nuevo("Los Zorros", ORGANIZADOR_ID)))
                .extracting("status", "codigo")
                .containsExactly(HttpStatus.FORBIDDEN, CodigoError.INSCRIPCION_NO_PERMITIDA_EN_TORNEO);
        verify(equipoRepository, never()).save(any());
        verify(inscripcionRepository, never()).saveAndFlush(any());
    }

    @Test
    void unArbitroQueAdemasFiguraEnOtraInscripcionActivaRecibeElErrorDeArbitro() {
        cuandoSeCrea(porEquipos, capitan);
        conElEquipo(equipo);
        when(usuarioRepository.findById(JUGADOR_ID)).thenReturn(Optional.of(jugador));
        lenient().doThrow(new ProhibidoException(CodigoError.INSCRIPCION_NO_PERMITIDA_EN_TORNEO, "arbitra"))
                .when(comun).validarQueNoOrganiza(porEquipos, JUGADOR_ID);
        lenient().when(nominaRepository.figuraEnOtraInscripcion(TORNEO_ID, JUGADOR_ID, ACTIVAS, null)).thenReturn(true);

        assertThatThrownBy(() -> service.crear(CAPITAN_ID, TORNEO_ID, existente(JUGADOR_ID)))
                .extracting("status", "codigo")
                .containsExactly(HttpStatus.FORBIDDEN, CodigoError.INSCRIPCION_NO_PERMITIDA_EN_TORNEO);
    }

    @Test
    void elBorradorRechazadoNoDejaUnEquipoNuevoCreado() {
        cuandoSeCrea(porEquipos, capitan);
        when(inscripcionRepository.borradoresDe(TORNEO_ID, CAPITAN_ID)).thenReturn(List.of(15L));

        assertThatThrownBy(() -> service.crear(CAPITAN_ID, TORNEO_ID, nuevo("Los Zorros")))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.INSCRIPCION_DUPLICADA);
                    assertThat(e.getPropiedades()).containsEntry("inscripcionId", 15L);
                });
        verify(equipoRepository, never()).save(any());
    }

    @Test
    void elErrorPorUnaCanceladaDelEquipoTraeSuIdEnUnCampoAparte() {
        cuandoSeCrea(porEquipos, capitan);
        conElEquipo(equipo);
        when(inscripcionRepository.findByTorneoIdAndEquipoId(TORNEO_ID, EQUIPO_ID))
                .thenReturn(Optional.of(deEquipo(16, porEquipos, equipo, EstadoInscripcion.CANCELADA)));

        assertThatThrownBy(() -> service.crear(CAPITAN_ID, TORNEO_ID, existente()))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.INSCRIPCION_DUPLICADA);
                    assertThat(e.getPropiedades()).containsEntry("inscripcionId", 16L);
                });
    }

    @Test
    void siElQueYaFiguraEsElCapitanElErrorLoNombraAEl() {
        cuandoSeCrea(porEquipos, capitan);
        conElEquipo(equipo);
        when(nominaRepository.figuraEnOtraInscripcion(TORNEO_ID, CAPITAN_ID, ACTIVAS, null)).thenReturn(true);

        assertThatThrownBy(() -> service.crear(CAPITAN_ID, TORNEO_ID, existente()))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.JUGADOR_YA_INSCRIPTO);
                    assertThat(e.getPropiedades())
                            .containsEntry("jugador", new UsuarioPublico(CAPITAN_ID, "usuario3", "Nombre3", "Apellido3"));
                });
        verify(inscripcionRepository, never()).saveAndFlush(any());
    }

    // --- editar ---------------------------------------------------------------

    @Test
    void alEditarSeVuelvenAChequearElTorneoElCapitanYCadaJugador() {
        Inscripcion borrador = cuandoSeEdita(EstadoInscripcion.BORRADOR);
        conElEquipo(equipo);
        when(usuarioRepository.findById(JUGADOR_ID)).thenReturn(Optional.of(jugador));
        when(inscripcionRepository.saveAndFlush(borrador)).thenReturn(borrador);

        service.editar(CAPITAN_ID, INSCRIPCION_ID, existente(JUGADOR_ID));

        verify(comun).validarTorneoAbierto(porEquipos);
        verify(comun, atLeastOnce()).validarQueNoOrganiza(porEquipos, CAPITAN_ID);
        verify(comun).validarUsuario(jugador);
        verify(comun).validarQueNoOrganiza(porEquipos, JUGADOR_ID);
    }

    @Test
    void editarSumaAlEquipoALosJugadoresNuevos() {
        Inscripcion borrador = cuandoSeEdita(EstadoInscripcion.BORRADOR);
        conElEquipo(equipo);
        when(usuarioRepository.findById(JUGADOR_ID)).thenReturn(Optional.of(jugador));
        when(inscripcionRepository.saveAndFlush(borrador)).thenReturn(borrador);

        service.editar(CAPITAN_ID, INSCRIPCION_ID, existente(JUGADOR_ID));

        verify(comun).sumarAlEquipo(equipo, List.of(capitan));
        verify(comun).invitarAlEquipo(equipo, jugador);
        assertThat(nominaGuardada()).extracting(Nomina::getId).containsExactly(
                new NominaId(CAPITAN_ID, EQUIPO_ID, INSCRIPCION_ID), new NominaId(JUGADOR_ID, EQUIPO_ID, INSCRIPCION_ID));
        verify(eventos).publishEvent(new JugadoresInvitados(INSCRIPCION_ID, List.of(JUGADOR_ID), false));
    }

    @Test
    void alEditarLosQueSiguenConservanSuRespuestaYSoloSeInvitaALosNuevos() {
        Inscripcion borrador = cuandoSeEdita(EstadoInscripcion.BORRADOR);
        Instant acepto = AHORA.minusSeconds(3600);
        Nomina delCapitan = new Nomina(CAPITAN_ID, EQUIPO_ID, INSCRIPCION_ID, new BigDecimal("50.00"));
        delCapitan.setAceptadaEn(acepto);
        Nomina delJugador = new Nomina(JUGADOR_ID, EQUIPO_ID, INSCRIPCION_ID, new BigDecimal("50.00"));
        delJugador.setAceptadaEn(acepto);
        when(nominaRepository.findAllByIdInscripcionId(INSCRIPCION_ID)).thenReturn(List.of(delCapitan, delJugador));
        conElEquipo(equipo);
        Usuario otro = usuario(OTRO_ID);
        when(usuarioRepository.findById(JUGADOR_ID)).thenReturn(Optional.of(jugador));
        when(usuarioRepository.findById(OTRO_ID)).thenReturn(Optional.of(otro));
        when(inscripcionRepository.saveAndFlush(borrador)).thenReturn(borrador);

        service.editar(CAPITAN_ID, INSCRIPCION_ID, existente(JUGADOR_ID, OTRO_ID));

        assertThat(nominaGuardada()).extracting(fila -> fila.getId().getUsuarioId(), Nomina::getAceptadaEn)
                .containsExactly(tuple(CAPITAN_ID, acepto), tuple(JUGADOR_ID, acepto), tuple(OTRO_ID, null));
        verify(comun).sumarAlEquipo(equipo, List.of(capitan, jugador));
        verify(comun).invitarAlEquipo(equipo, otro);
        verify(eventos).publishEvent(new JugadoresInvitados(INSCRIPCION_ID, List.of(OTRO_ID), false));
    }

    @Test
    void editarPuedeCambiarElEquipoPorUnoNuevo() {
        Inscripcion borrador = cuandoSeEdita(EstadoInscripcion.BORRADOR);
        Nomina vieja = new Nomina(CAPITAN_ID, EQUIPO_ID, INSCRIPCION_ID, new BigDecimal("100.00"));
        when(nominaRepository.findAllByIdInscripcionId(INSCRIPCION_ID)).thenReturn(List.of(vieja));
        when(equipoRepository.save(any(Equipo.class))).thenAnswer(pedido -> conId(pedido.getArgument(0), 31));
        when(inscripcionRepository.saveAndFlush(borrador)).thenReturn(borrador);

        service.editar(CAPITAN_ID, INSCRIPCION_ID, nuevo("  Los Zorros  "));

        assertThat(borrador.getEquipo().getNombre()).isEqualTo("Los Zorros");
        assertThat(borrador.getEquipo().getCapitan()).isSameAs(capitan);
        verify(nominaRepository).deleteAll(List.of(vieja));
        assertThat(nominaGuardada()).extracting(Nomina::getId).containsExactly(new NominaId(CAPITAN_ID, 31L, INSCRIPCION_ID));
    }

    @Test
    void editarElBorradorConElMismoEquipoNoEsUnDuplicadoDeSiMismo() {
        Inscripcion borrador = cuandoSeEdita(EstadoInscripcion.BORRADOR);
        conElEquipo(equipo);
        when(inscripcionRepository.findByTorneoIdAndEquipoId(TORNEO_ID, EQUIPO_ID)).thenReturn(Optional.of(borrador));
        when(inscripcionRepository.saveAndFlush(borrador)).thenReturn(borrador);

        assertThatCode(() -> service.editar(CAPITAN_ID, INSCRIPCION_ID, existente())).doesNotThrowAnyException();
    }

    @Test
    void editarHaciaUnEquipoQueYaTieneOtraInscripcionEsDuplicada() {
        cuandoSeEdita(EstadoInscripcion.BORRADOR);
        Equipo otroEquipo = equipo(31, capitan);
        when(equipoRepository.findByIdAndCapitanIdAndEliminadoEnIsNull(31L, CAPITAN_ID)).thenReturn(Optional.of(otroEquipo));
        when(inscripcionRepository.findByTorneoIdAndEquipoId(TORNEO_ID, 31L))
                .thenReturn(Optional.of(deEquipo(21, porEquipos, otroEquipo, EstadoInscripcion.BORRADOR)));

        assertThatThrownBy(() -> service.editar(CAPITAN_ID, INSCRIPCION_ID, new InscripcionEquipoRequest(31L, null, null)))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.INSCRIPCION_DUPLICADA);
                    assertThat(e.getPropiedades()).containsEntry("inscripcionId", 21L);
                });
        verify(nominaRepository, never()).deleteAll(any());
    }

    @Test
    void editarSiGanaOtroPedidoSimultaneoDelEquipoDestinoRespondeDuplicada() {
        Inscripcion borrador = cuandoSeEdita(EstadoInscripcion.BORRADOR);
        conElEquipo(equipo);
        when(inscripcionRepository.saveAndFlush(borrador)).thenThrow(violacionDe("uq_inscripcion_torneo_equipo"));

        assertThatThrownBy(() -> service.editar(CAPITAN_ID, INSCRIPCION_ID, existente()))
                .extracting("status", "codigo").containsExactly(HttpStatus.CONFLICT, CodigoError.INSCRIPCION_DUPLICADA);
    }

    @Test
    void otraViolacionDeLaBaseAlGuardarNoSeDisfrazaDeDuplicada() {
        Inscripcion borrador = cuandoSeEdita(EstadoInscripcion.BORRADOR);
        conElEquipo(equipo);
        when(inscripcionRepository.saveAndFlush(borrador)).thenThrow(violacionDe("fk_inscripcion_equipo"));

        assertThatThrownBy(() -> service.editar(CAPITAN_ID, INSCRIPCION_ID, existente()))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void alEditarNoSeSumaUnArbitroYLaNominaAnteriorQuedaIgual() {
        cuandoSeEdita(EstadoInscripcion.BORRADOR);
        conElEquipo(equipo);
        when(usuarioRepository.findById(JUGADOR_ID)).thenReturn(Optional.of(jugador));
        lenient().doThrow(new ProhibidoException(CodigoError.INSCRIPCION_NO_PERMITIDA_EN_TORNEO, "arbitra"))
                .when(comun).validarQueNoOrganiza(porEquipos, JUGADOR_ID);

        assertThatThrownBy(() -> service.editar(CAPITAN_ID, INSCRIPCION_ID, existente(JUGADOR_ID)))
                .extracting("status", "codigo")
                .containsExactly(HttpStatus.FORBIDDEN, CodigoError.INSCRIPCION_NO_PERMITIDA_EN_TORNEO);
        verify(nominaRepository, never()).deleteAll(any());
        verify(comun, never()).sumarAlEquipo(any(), any());
    }

    @Test
    void alEditarSiUnJugadorEsInvalidoNoSeEscribeNada() {
        cuandoSeEdita(EstadoInscripcion.BORRADOR);
        when(usuarioRepository.findById(JUGADOR_ID)).thenReturn(Optional.of(jugador));
        lenient().doThrow(new ConflictoException(CodigoError.USUARIO_NO_ACTIVO, "no está activo"))
                .when(comun).validarUsuario(jugador);

        assertThatThrownBy(() -> service.editar(CAPITAN_ID, INSCRIPCION_ID, nuevo("Los Zorros", JUGADOR_ID)))
                .extracting("status", "codigo").containsExactly(HttpStatus.CONFLICT, CodigoError.USUARIO_NO_ACTIVO);
        verify(equipoRepository, never()).save(any());
        verifyNoInteractions(nominaRepository);
    }

    @Test
    void alEditarElChequeoDeOtraInscripcionActivaDejaAfueraLaQueSeEdita() {
        cuandoSeEdita(EstadoInscripcion.BORRADOR);
        conElEquipo(equipo);
        when(usuarioRepository.findById(JUGADOR_ID)).thenReturn(Optional.of(jugador));
        lenient().when(nominaRepository.figuraEnOtraInscripcion(TORNEO_ID, JUGADOR_ID, ACTIVAS, INSCRIPCION_ID)).thenReturn(true);

        assertThatThrownBy(() -> service.editar(CAPITAN_ID, INSCRIPCION_ID, existente(JUGADOR_ID)))
                .extracting("status", "codigo").containsExactly(HttpStatus.CONFLICT, CodigoError.JUGADOR_YA_INSCRIPTO);
    }

    @ParameterizedTest
    @EnumSource(value = EstadoInscripcion.class, names = "BORRADOR", mode = EnumSource.Mode.EXCLUDE)
    void soloSeEditaUnBorrador(EstadoInscripcion estado) {
        cuandoSeEdita(estado);

        assertThatThrownBy(() -> service.editar(CAPITAN_ID, INSCRIPCION_ID, existente()))
                .extracting("status", "codigo").containsExactly(HttpStatus.CONFLICT, CodigoError.INSCRIPCION_NO_EDITABLE);
        verifyNoInteractions(nominaRepository);
    }

    @Test
    void unaInscripcionIndividualNoTieneEquipoNiNomina() {
        when(inscripcionRepository.torneoIdDeInscripcionPropia(INSCRIPCION_ID, JUGADOR_ID)).thenReturn(Optional.of(TORNEO_ID));
        when(comun.buscar(INSCRIPCION_ID))
                .thenReturn(individual(INSCRIPCION_ID, torneoIndividual, jugador, EstadoInscripcion.BORRADOR));

        assertThatThrownBy(() -> service.editar(JUGADOR_ID, INSCRIPCION_ID, existente()))
                .extracting("status", "codigo").containsExactly(HttpStatus.BAD_REQUEST, CodigoError.VALIDACION);
    }

    // --- quién opera la inscripción -------------------------------------------

    @ParameterizedTest
    @MethodSource("operacionesDelTitular")
    void paraQuienNoEsElTitularLaInscripcionNoExiste(Consumer<InscripcionService> operacion) {
        when(comun.noEncontrada(INSCRIPCION_ID)).thenCallRealMethod();

        assertThatThrownBy(() -> operacion.accept(service))
                .extracting("status", "codigo").containsExactly(HttpStatus.NOT_FOUND, CodigoError.INSCRIPCION_NO_ENCONTRADA);
        verify(comun, never()).buscar(any());
    }

    static Stream<Arguments> operacionesDelTitular() {
        return Stream.of(
                arguments(named("cancelar", (Consumer<InscripcionService>) s -> s.cancelar(OTRO_ID, INSCRIPCION_ID))),
                arguments(named("editar", (Consumer<InscripcionService>) s -> s.editar(OTRO_ID, INSCRIPCION_ID,
                        new InscripcionEquipoRequest(EQUIPO_ID, null, null)))),
                arguments(named("reabrir", (Consumer<InscripcionService>) s -> s.reabrir(OTRO_ID, INSCRIPCION_ID))),
                arguments(named("cambiar el reparto",
                        (Consumer<InscripcionService>) s -> s.cambiarReparto(OTRO_ID, INSCRIPCION_ID, List.of()))));
    }

    // --- ver ------------------------------------------------------------------

    @Test
    void elOrganizadorDelTorneoVeLaInscripcion() {
        Inscripcion inscripcion = individual(INSCRIPCION_ID, torneoIndividual, jugador, EstadoInscripcion.BORRADOR);
        InscripcionDetalle detalle = InscripcionDetalle.de(inscripcion, null, null, ORGANIZADOR_ID);
        when(comun.buscar(INSCRIPCION_ID)).thenReturn(inscripcion);
        when(comun.detalleDe(inscripcion, ORGANIZADOR_ID)).thenReturn(detalle);

        assertThat(service.detalle(ORGANIZADOR_ID, INSCRIPCION_ID)).isSameAs(detalle);
    }

    @Test
    void unJugadorDeLaNominaVeLaInscripcion() {
        Inscripcion inscripcion = deEquipo(INSCRIPCION_ID, porEquipos, equipo, EstadoInscripcion.BORRADOR);
        InscripcionDetalle detalle = InscripcionDetalle.de(inscripcion, null, null, JUGADOR_ID);
        when(comun.buscar(INSCRIPCION_ID)).thenReturn(inscripcion);
        when(comun.figuraEnLaNomina(inscripcion, JUGADOR_ID)).thenReturn(true);
        when(comun.detalleDe(inscripcion, JUGADOR_ID)).thenReturn(detalle);

        assertThat(service.detalle(JUGADOR_ID, INSCRIPCION_ID)).isSameAs(detalle);
    }

    @Test
    void otroUsuarioNoVeLaInscripcion() {
        when(comun.buscar(INSCRIPCION_ID)).thenReturn(deEquipo(INSCRIPCION_ID, porEquipos, equipo, EstadoInscripcion.BORRADOR));
        when(comun.noEncontrada(INSCRIPCION_ID)).thenCallRealMethod();

        assertThatThrownBy(() -> service.detalle(OTRO_ID, INSCRIPCION_ID))
                .extracting("status", "codigo").containsExactly(HttpStatus.NOT_FOUND, CodigoError.INSCRIPCION_NO_ENCONTRADA);
    }

    // --- cancelar -------------------------------------------------------------

    @ParameterizedTest
    @EnumSource(value = EstadoInscripcion.class, names = {"BORRADOR", "PENDIENTE_PAGO"})
    void cancelaUnBorradorOUnaPendienteDePago(EstadoInscripcion estado) {
        Inscripcion inscripcion = cuandoSeOperaLaIndividual(estado);

        service.cancelar(JUGADOR_ID, INSCRIPCION_ID);

        assertThat(inscripcion.getEstado()).isEqualTo(EstadoInscripcion.CANCELADA);
    }

    @ParameterizedTest
    @EnumSource(value = EstadoInscripcion.class, names = {"CONFIRMADA", "CANCELADA", "REINTEGRADA"})
    void soloSeCancelaUnBorradorOUnaPendienteDePago(EstadoInscripcion estado) {
        Inscripcion inscripcion = cuandoSeOperaLaIndividual(estado);

        assertThatThrownBy(() -> service.cancelar(JUGADOR_ID, INSCRIPCION_ID))
                .extracting("status", "codigo").containsExactly(HttpStatus.CONFLICT, CodigoError.INSCRIPCION_NO_EDITABLE);
        assertThat(inscripcion.getEstado()).isEqualTo(estado);
    }

    // --- confirmar ------------------------------------------------------------

    @Test
    void confirmarGuardaLaPendienteDePagoConLaHoraEnQueSeAceptoElReglamento() {
        cuandoSeConfirma(individual(INSCRIPCION_ID, torneoIndividual, jugador, EstadoInscripcion.BORRADOR), JUGADOR_ID);

        service.confirmar(JUGADOR_ID, INSCRIPCION_ID, true);

        Inscripcion guardada = inscripcionGuardada();
        assertThat(guardada.getEstado()).isEqualTo(EstadoInscripcion.PENDIENTE_PAGO);
        assertThat(guardada.getReglamentoAceptadoEn()).isEqualTo(AHORA);
    }

    @Test
    void alConfirmarSeVuelvenAValidarElParticipanteElTorneoYElCupo() {
        cuandoSeConfirma(individual(INSCRIPCION_ID, torneoIndividual, jugador, EstadoInscripcion.BORRADOR), JUGADOR_ID);

        service.confirmar(JUGADOR_ID, INSCRIPCION_ID, true);

        verify(comun).validarUsuario(jugador);
        verify(comun).validarTorneoAbierto(torneoIndividual);
        verify(comun).validarOrganizadorNoBloqueado(torneoIndividual);
        verify(comun).validarCupo(torneoIndividual);
    }

    @Test
    void sinAceptarElReglamentoNoSeConfirmaYSigueEnBorrador() {
        Inscripcion borrador = cuandoSeConfirma(
                individual(INSCRIPCION_ID, torneoIndividual, jugador, EstadoInscripcion.BORRADOR), JUGADOR_ID);

        assertThatThrownBy(() -> service.confirmar(JUGADOR_ID, INSCRIPCION_ID, false))
                .extracting("status", "codigo").containsExactly(HttpStatus.CONFLICT, CodigoError.REGLAMENTO_NO_ACEPTADO);
        assertThat(borrador.getEstado()).isEqualTo(EstadoInscripcion.BORRADOR);
        assertThat(borrador.getReglamentoAceptadoEn()).isNull();
        verify(inscripcionRepository, never()).saveAndFlush(any());
    }

    @ParameterizedTest
    @EnumSource(value = EstadoInscripcion.class, names = "BORRADOR", mode = EnumSource.Mode.EXCLUDE)
    void soloSeConfirmaUnBorrador(EstadoInscripcion estado) {
        cuandoSeConfirma(individual(INSCRIPCION_ID, torneoIndividual, jugador, estado), JUGADOR_ID);

        assertThatThrownBy(() -> service.confirmar(JUGADOR_ID, INSCRIPCION_ID, true))
                .extracting("status", "codigo").containsExactly(HttpStatus.CONFLICT, CodigoError.INSCRIPCION_NO_EDITABLE);
    }

    @Test
    void soloElParticipanteConfirmaSuInscripcion() {
        when(comun.buscar(INSCRIPCION_ID))
                .thenReturn(individual(INSCRIPCION_ID, torneoIndividual, jugador, EstadoInscripcion.BORRADOR));
        when(comun.noEncontrada(INSCRIPCION_ID)).thenCallRealMethod();

        assertThatThrownBy(() -> service.confirmar(ORGANIZADOR_ID, INSCRIPCION_ID, true))
                .extracting("status", "codigo").containsExactly(HttpStatus.NOT_FOUND, CodigoError.INSCRIPCION_NO_ENCONTRADA);
        verify(inscripcionRepository, never()).saveAndFlush(any());
    }

    @Test
    void unUsuarioBloqueadoDespuesDelBorradorNoConfirma() {
        Inscripcion borrador = cuandoSeConfirma(
                individual(INSCRIPCION_ID, torneoIndividual, jugador, EstadoInscripcion.BORRADOR), JUGADOR_ID);
        doThrow(new ProhibidoException(CodigoError.USUARIO_BLOQUEADO, "bloqueado")).when(comun).validarUsuario(jugador);

        assertThatThrownBy(() -> service.confirmar(JUGADOR_ID, INSCRIPCION_ID, true))
                .extracting("status", "codigo").containsExactly(HttpStatus.FORBIDDEN, CodigoError.USUARIO_BLOQUEADO);
        assertThat(borrador.getEstado()).isEqualTo(EstadoInscripcion.BORRADOR);
        verify(inscripcionRepository, never()).saveAndFlush(any());
    }

    @Test
    void alConfirmarElTorneoTieneQueSeguirAbierto() {
        Inscripcion borrador = cuandoSeConfirma(
                individual(INSCRIPCION_ID, torneoIndividual, jugador, EstadoInscripcion.BORRADOR), JUGADOR_ID);
        doThrow(new ConflictoException(CodigoError.INSCRIPCION_NO_ABIERTA, "cerrada"))
                .when(comun).validarTorneoAbierto(torneoIndividual);

        assertThatThrownBy(() -> service.confirmar(JUGADOR_ID, INSCRIPCION_ID, true))
                .extracting("status", "codigo").containsExactly(HttpStatus.CONFLICT, CodigoError.INSCRIPCION_NO_ABIERTA);
        assertThat(borrador.getEstado()).isEqualTo(EstadoInscripcion.BORRADOR);
        verify(inscripcionRepository, never()).saveAndFlush(any());
    }

    @Test
    void conElCupoCompletoNoSeConfirmaYSigueEnBorrador() {
        Inscripcion borrador = cuandoSeConfirma(
                individual(INSCRIPCION_ID, torneoIndividual, jugador, EstadoInscripcion.BORRADOR), JUGADOR_ID);
        doThrow(new ConflictoException(CodigoError.CUPO_COMPLETO, "sin cupo")).when(comun).validarCupo(torneoIndividual);

        assertThatThrownBy(() -> service.confirmar(JUGADOR_ID, INSCRIPCION_ID, true))
                .extracting("status", "codigo").containsExactly(HttpStatus.CONFLICT, CodigoError.CUPO_COMPLETO);
        assertThat(borrador.getEstado()).isEqualTo(EstadoInscripcion.BORRADOR);
        assertThat(borrador.getReglamentoAceptadoEn()).isNull();
    }

    // PICA-539: lo designaron árbitro después de crear el borrador; la designación solo mira las activas
    @Test
    void unArbitroDesignadoDespuesDelBorradorNoConfirma() {
        Inscripcion borrador = cuandoSeConfirma(
                individual(INSCRIPCION_ID, torneoIndividual, jugador, EstadoInscripcion.BORRADOR), JUGADOR_ID);
        doThrow(new ProhibidoException(CodigoError.INSCRIPCION_NO_PERMITIDA_EN_TORNEO, "árbitro"))
                .when(comun).validarQueNoOrganiza(torneoIndividual, JUGADOR_ID);

        assertThatThrownBy(() -> service.confirmar(JUGADOR_ID, INSCRIPCION_ID, true))
                .extracting("status", "codigo")
                .containsExactly(HttpStatus.FORBIDDEN, CodigoError.INSCRIPCION_NO_PERMITIDA_EN_TORNEO);
        assertThat(borrador.getEstado()).isEqualTo(EstadoInscripcion.BORRADOR);
        verify(inscripcionRepository, never()).saveAndFlush(any());
    }

    @Test
    void conOtraInscripcionActivaEnElTorneoNoSeConfirma() {
        Inscripcion borrador = cuandoSeConfirma(
                individual(INSCRIPCION_ID, torneoIndividual, jugador, EstadoInscripcion.BORRADOR), JUGADOR_ID);
        when(inscripcionRepository.existsByTorneoIdAndUsuarioIdAndEstadoIn(TORNEO_ID, JUGADOR_ID, ACTIVAS)).thenReturn(true);
        when(inscripcionRepository.findFirstByTorneoIdAndUsuarioIdAndEstadoIn(TORNEO_ID, JUGADOR_ID, ACTIVAS))
                .thenReturn(Optional.of(individual(21, torneoIndividual, jugador, EstadoInscripcion.PENDIENTE_PAGO)));

        assertThatThrownBy(() -> service.confirmar(JUGADOR_ID, INSCRIPCION_ID, true))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.INSCRIPCION_DUPLICADA);
                    assertThat(e.getPropiedades()).containsEntry("inscripcionId", 21L);
                });
        assertThat(borrador.getEstado()).isEqualTo(EstadoInscripcion.BORRADOR);
    }

    @Test
    void enUnTorneoGratisQuedaConfirmadaYSeRevisaSiSeCompletoElCupo() {
        torneoIndividual.setValorInscripcion(BigDecimal.ZERO);
        Inscripcion borrador = cuandoSeConfirmaConElTorneoBloqueado(
                individual(INSCRIPCION_ID, torneoIndividual, jugador, EstadoInscripcion.BORRADOR), JUGADOR_ID, torneoIndividual);

        service.confirmar(JUGADOR_ID, INSCRIPCION_ID, true);

        assertThat(borrador.getEstado()).isEqualTo(EstadoInscripcion.CONFIRMADA);
        verify(comun).cerrarSiSeCompletoElCupo(torneoIndividual);
    }

    @Test
    void enUnTorneoGratisConElCupoCompletoTampocoSeConfirma() {
        torneoIndividual.setValorInscripcion(BigDecimal.ZERO);
        Inscripcion borrador = cuandoSeConfirmaConElTorneoBloqueado(
                individual(INSCRIPCION_ID, torneoIndividual, jugador, EstadoInscripcion.BORRADOR), JUGADOR_ID, torneoIndividual);
        doThrow(new ConflictoException(CodigoError.CUPO_COMPLETO, "sin cupo")).when(comun).validarCupo(torneoIndividual);

        assertThatThrownBy(() -> service.confirmar(JUGADOR_ID, INSCRIPCION_ID, true))
                .extracting("status", "codigo").containsExactly(HttpStatus.CONFLICT, CodigoError.CUPO_COMPLETO);
        assertThat(borrador.getEstado()).isEqualTo(EstadoInscripcion.BORRADOR);
        verify(comun, never()).cerrarSiSeCompletoElCupo(any());
    }

    @Test
    void siOtroPedidoLaConfirmoMientrasEsperabaElBloqueoNoSeConfirmaDeNuevo() {
        torneoIndividual.setValorInscripcion(BigDecimal.ZERO);
        cuandoSeConfirma(individual(INSCRIPCION_ID, torneoIndividual, jugador, EstadoInscripcion.BORRADOR), JUGADOR_ID);
        when(comun.torneoBloqueado(TORNEO_ID)).thenReturn(torneoIndividual);
        // la inscripción se leyó en BORRADOR; después del bloqueo la base ya la tiene confirmada
        when(inscripcionRepository.estadoDe(INSCRIPCION_ID)).thenReturn(Optional.of(EstadoInscripcion.CONFIRMADA));

        assertThatThrownBy(() -> service.confirmar(JUGADOR_ID, INSCRIPCION_ID, true))
                .extracting("status", "codigo").containsExactly(HttpStatus.CONFLICT, CodigoError.INSCRIPCION_NO_EDITABLE);
        verify(inscripcionRepository, never()).saveAndFlush(any());
    }

    // --- confirmar el borrador de un equipo -----------------------------------

    @ParameterizedTest(name = "{0} jugadores, con nóminas de 2 a 3")
    @ValueSource(ints = {2, 3})
    void unaNominaDentroDeLoQuePideElTorneoSeConfirma(int jugadores) {
        borradorDeEquipoConNomina(2, 3, nominaDe(jugadores));

        service.confirmar(CAPITAN_ID, INSCRIPCION_ID, true);

        assertThat(inscripcionGuardada().getEstado()).isEqualTo(EstadoInscripcion.PENDIENTE_PAGO);
    }

    @ParameterizedTest(name = "{0} jugadores, con nóminas de 2 a 3")
    @ValueSource(ints = {1, 4})
    void unaNominaFueraDeLoQuePideElTorneoNoSeConfirma(int jugadores) {
        Inscripcion borrador = borradorDeEquipoConNomina(2, 3, nominaDe(jugadores));

        assertThatThrownBy(() -> service.confirmar(CAPITAN_ID, INSCRIPCION_ID, true))
                .extracting("status", "codigo").containsExactly(HttpStatus.CONFLICT, CodigoError.NOMINA_INVALIDA);
        assertThat(borrador.getEstado()).isEqualTo(EstadoInscripcion.BORRADOR);
    }

    @Test
    void elCapitanCuentaDentroDeLaNomina() {
        borradorDeEquipoConNomina(1, 1, capitan);

        service.confirmar(CAPITAN_ID, INSCRIPCION_ID, true);

        assertThat(inscripcionGuardada().getEstado()).isEqualTo(EstadoInscripcion.PENDIENTE_PAGO);
    }

    @Test
    void unaNominaSinElCapitanNoSeConfirma() {
        borradorDeEquipoConNomina(1, 2, jugador, usuario(OTRO_ID));

        assertThatThrownBy(() -> service.confirmar(CAPITAN_ID, INSCRIPCION_ID, true))
                .extracting("status", "codigo").containsExactly(HttpStatus.CONFLICT, CodigoError.NOMINA_INVALIDA);
    }

    @Test
    void conAlguienQueNoAceptoLaInvitacionNoSeConfirmaYDiceQuien() {
        Inscripcion borrador = borradorDeEquipoConNomina(2, 3, capitan, jugador);
        Nomina delCapitan = new Nomina(CAPITAN_ID, EQUIPO_ID, INSCRIPCION_ID);
        delCapitan.setAceptadaEn(AHORA);
        when(nominaRepository.findAllByIdInscripcionId(INSCRIPCION_ID))
                .thenReturn(List.of(delCapitan, new Nomina(JUGADOR_ID, EQUIPO_ID, INSCRIPCION_ID)));

        assertThatThrownBy(() -> service.confirmar(CAPITAN_ID, INSCRIPCION_ID, true))
                .isInstanceOfSatisfying(ApiException.class, error -> {
                    assertThat(error.getCodigo()).isEqualTo(CodigoError.NOMINA_PENDIENTE);
                    assertThat(error.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(error.getPropiedades().get("pendientes")).isEqualTo(List.of(UsuarioPublico.desde(jugador)));
                });
        assertThat(borrador.getEstado()).isEqualTo(EstadoInscripcion.BORRADOR);
    }

    @Test
    void alConfirmarSeVuelveAChequearACadaJugadorDeLaNomina() {
        borradorDeEquipoConNomina(2, 3, capitan, jugador);

        service.confirmar(CAPITAN_ID, INSCRIPCION_ID, true);

        verify(comun).validarUsuario(jugador);
        verify(comun).validarQueNoOrganiza(porEquipos, CAPITAN_ID);
        verify(comun).validarQueNoOrganiza(porEquipos, JUGADOR_ID);
        verify(comun).validarTorneoAbierto(porEquipos);
        verify(comun).validarCupo(porEquipos);
    }

    @Test
    void unJugadorBloqueadoDespuesDelBorradorNoDejaConfirmar() {
        Inscripcion borrador = borradorDeEquipoConNomina(2, 3, capitan, jugador);
        lenient().doThrow(new ProhibidoException(CodigoError.USUARIO_BLOQUEADO, "bloqueado")).when(comun).validarUsuario(jugador);

        assertThatThrownBy(() -> service.confirmar(CAPITAN_ID, INSCRIPCION_ID, true))
                .extracting("status", "codigo").containsExactly(HttpStatus.FORBIDDEN, CodigoError.USUARIO_BLOQUEADO);
        assertThat(borrador.getEstado()).isEqualTo(EstadoInscripcion.BORRADOR);
        verify(inscripcionRepository, never()).saveAndFlush(any());
    }

    @ParameterizedTest(name = "designado: {0}")
    @ValueSource(longs = {CAPITAN_ID, JUGADOR_ID})
    void unJugadorDesignadoArbitroDespuesDelBorradorNoDejaConfirmar(long designado) {
        Inscripcion borrador = borradorDeEquipoConNomina(2, 3, capitan, jugador);
        lenient().doThrow(new ProhibidoException(CodigoError.INSCRIPCION_NO_PERMITIDA_EN_TORNEO, "arbitra"))
                .when(comun).validarQueNoOrganiza(porEquipos, designado);

        assertThatThrownBy(() -> service.confirmar(CAPITAN_ID, INSCRIPCION_ID, true))
                .extracting("status", "codigo")
                .containsExactly(HttpStatus.FORBIDDEN, CodigoError.INSCRIPCION_NO_PERMITIDA_EN_TORNEO);
        assertThat(borrador.getEstado()).isEqualTo(EstadoInscripcion.BORRADOR);
        assertThat(borrador.getReglamentoAceptadoEn()).isNull();
    }

    @Test
    void alConfirmarElChequeoDeOtraInscripcionActivaDejaAfueraLaQueSeConfirma() {
        borradorDeEquipoConNomina(2, 3, capitan, jugador);
        lenient().when(nominaRepository.figuraEnOtraInscripcion(TORNEO_ID, JUGADOR_ID, ACTIVAS, INSCRIPCION_ID)).thenReturn(true);

        assertThatThrownBy(() -> service.confirmar(CAPITAN_ID, INSCRIPCION_ID, true))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.JUGADOR_YA_INSCRIPTO);
                    assertThat(e.getPropiedades())
                            .containsEntry("jugador", new UsuarioPublico(JUGADOR_ID, "usuario2", "Nombre2", "Apellido2"));
                });
    }

    // --- reabrir --------------------------------------------------------------

    @Test
    void reabrirVuelveABorradorSinReglamentoYSinTocarElEquipoNiLaNominaNiElCupo() {
        Inscripcion pendiente = deEquipo(INSCRIPCION_ID, porEquipos, equipo, EstadoInscripcion.PENDIENTE_PAGO);
        pendiente.setReglamentoAceptadoEn(AHORA.minus(Duration.ofHours(1)));
        when(inscripcionRepository.torneoIdDeInscripcionPropia(INSCRIPCION_ID, CAPITAN_ID)).thenReturn(Optional.of(TORNEO_ID));
        when(comun.buscar(INSCRIPCION_ID)).thenReturn(pendiente);

        service.reabrir(CAPITAN_ID, INSCRIPCION_ID);

        Inscripcion guardada = inscripcionGuardada();
        assertThat(guardada.getEstado()).isEqualTo(EstadoInscripcion.BORRADOR);
        assertThat(guardada.getReglamentoAceptadoEn()).isNull();
        assertThat(guardada.getEquipo()).isSameAs(equipo);
        verifyNoInteractions(nominaRepository);
        verify(comun, never()).validarCupo(any());
    }

    @ParameterizedTest
    @EnumSource(value = EstadoInscripcion.class, names = "PENDIENTE_PAGO", mode = EnumSource.Mode.EXCLUDE)
    void soloSeReabreUnaPendienteDePagoYLasDemasQuedanComoEstaban(EstadoInscripcion estado) {
        Inscripcion inscripcion = cuandoSeOperaLaIndividual(estado);

        assertThatThrownBy(() -> service.reabrir(JUGADOR_ID, INSCRIPCION_ID))
                .extracting("status", "codigo").containsExactly(HttpStatus.CONFLICT, CodigoError.INSCRIPCION_NO_EDITABLE);
        assertThat(inscripcion.getEstado()).isEqualTo(estado);
        verify(inscripcionRepository, never()).saveAndFlush(any());
    }

    // --- reparto del premio ---------------------------------------------------

    @Test
    void elCambioDeRepartoSeGuardaConDosDecimalesYQuedaAuditadoConElAntesYElDespues() {
        cuandoSeCambiaElReparto(EstadoInscripcion.CONFIRMADA);
        List<Nomina> nomina = conLaNomina("60.00", "40.00");
        when(usuarioRepository.getReferenceById(CAPITAN_ID)).thenReturn(capitan);

        service.cambiarReparto(CAPITAN_ID, INSCRIPCION_ID, List.of(parte(JUGADOR_ID, "25.5"), parte(CAPITAN_ID, "74.5")));

        assertThat(nomina).extracting(Nomina::getPctPremio).containsExactly(new BigDecimal("74.50"), new BigDecimal("25.50"));
        Auditoria auditoria = auditoriaGuardada();
        assertThat(auditoria.getUsuario()).isSameAs(capitan);
        assertThat(auditoria.getAccion()).isEqualTo(AccionAuditoria.MODIFICACION);
        assertThat(auditoria.getEntidad()).isEqualTo("INSCRIPCION");
        assertThat(auditoria.getEntidadId()).isEqualTo("20");
        assertThat(auditoria.getDetalle()).isEqualTo(Map.of(
                "campo", "reparto",
                "antes", Map.of("2", "40.00", "3", "60.00"),
                "despues", Map.of("2", "25.50", "3", "74.50")));
    }

    @Test
    void unRepartoQueNoCambiaNadaNoDejaEntradaEnLaAuditoria() {
        cuandoSeCambiaElReparto(EstadoInscripcion.CONFIRMADA);
        List<Nomina> nomina = conLaNomina("60.00", "40.00");

        service.cambiarReparto(CAPITAN_ID, INSCRIPCION_ID, List.of(parte(JUGADOR_ID, "40"), parte(CAPITAN_ID, "60")));

        assertThat(nomina).extracting(Nomina::getPctPremio).containsExactly(new BigDecimal("60.00"), new BigDecimal("40.00"));
        verifyNoInteractions(auditoriaRepository);
    }

    @Test
    void unRepartoViejoSinPorcentajesSeAuditaConElAntesVacio() {
        cuandoSeCambiaElReparto(EstadoInscripcion.CONFIRMADA);
        conLaNomina(null, null);

        service.cambiarReparto(CAPITAN_ID, INSCRIPCION_ID, List.of(parte(CAPITAN_ID, "50"), parte(JUGADOR_ID, "50")));

        Map<String, String> sinPorcentajes = new HashMap<>();
        sinPorcentajes.put("2", null);
        sinPorcentajes.put("3", null);
        assertThat(auditoriaGuardada().getDetalle()).containsEntry("antes", sinPorcentajes);
    }

    @Test
    void unSuplenteConCeroPorCientoEsValido() {
        cuandoSeCambiaElReparto(EstadoInscripcion.CONFIRMADA);
        List<Nomina> nomina = conLaNomina("60.00", "40.00");

        service.cambiarReparto(CAPITAN_ID, INSCRIPCION_ID, List.of(parte(CAPITAN_ID, "100"), parte(JUGADOR_ID, "0")));

        assertThat(nomina).extracting(Nomina::getPctPremio).containsExactly(new BigDecimal("100.00"), new BigDecimal("0.00"));
    }

    @Test
    void unPorcentajeConCerosDeMasAlFinalEsValido() {
        cuandoSeCambiaElReparto(EstadoInscripcion.CONFIRMADA);
        List<Nomina> nomina = conLaNomina("60.00", "40.00");

        service.cambiarReparto(CAPITAN_ID, INSCRIPCION_ID, List.of(parte(CAPITAN_ID, "60.100"), parte(JUGADOR_ID, "39.900")));

        assertThat(nomina).extracting(Nomina::getPctPremio).containsExactly(new BigDecimal("60.10"), new BigDecimal("39.90"));
    }

    @ParameterizedTest
    @MethodSource("repartosInvalidos")
    void unRepartoInvalidoEsUn400YNoCambiaNada(List<RepartoIntegrante> pedido) {
        cuandoSeCambiaElReparto(EstadoInscripcion.CONFIRMADA);
        List<Nomina> nomina = conLaNomina("60.00", "40.00");

        assertThatThrownBy(() -> service.cambiarReparto(CAPITAN_ID, INSCRIPCION_ID, pedido))
                .extracting("status", "codigo").containsExactly(HttpStatus.BAD_REQUEST, CodigoError.VALIDACION);
        assertThat(nomina).extracting(Nomina::getPctPremio).containsExactly(new BigDecimal("60.00"), new BigDecimal("40.00"));
        verifyNoInteractions(auditoriaRepository);
    }

    static Stream<Arguments> repartosInvalidos() {
        return Stream.of(
                arguments(named("la suma no da 100", List.of(parte(CAPITAN_ID, "60"), parte(JUGADOR_ID, "39")))),
                arguments(named("alguien de afuera de la nómina", List.of(parte(CAPITAN_ID, "60"), parte(OTRO_ID, "40")))),
                arguments(named("falta un integrante", List.of(parte(CAPITAN_ID, "100")))),
                arguments(named("un integrante repetido",
                        List.of(parte(CAPITAN_ID, "60"), parte(CAPITAN_ID, "40"), parte(JUGADOR_ID, "0")))),
                arguments(named("más de dos decimales", List.of(parte(CAPITAN_ID, "60.001"), parte(JUGADOR_ID, "39.999")))),
                arguments(named("fuera de rango", List.of(parte(CAPITAN_ID, "110"), parte(JUGADOR_ID, "-10")))),
                arguments(named("un integrante sin %",
                        Arrays.asList(parte(CAPITAN_ID, "100"), new RepartoIntegrante(JUGADOR_ID, null)))));
    }

    @Test
    void conLaInscripcionDelTorneoCerradaElRepartoNoSeCambia() {
        cuandoSeCambiaElReparto(EstadoInscripcion.CONFIRMADA);
        doThrow(new ConflictoException(CodigoError.INSCRIPCION_NO_ABIERTA, "cerrada"))
                .when(comun).validarTorneoAbierto(porEquipos);

        assertThatThrownBy(() -> service.cambiarReparto(CAPITAN_ID, INSCRIPCION_ID,
                List.of(parte(CAPITAN_ID, "10"), parte(JUGADOR_ID, "90"))))
                .extracting("status", "codigo").containsExactly(HttpStatus.CONFLICT, CodigoError.INSCRIPCION_NO_ABIERTA);
        verifyNoInteractions(nominaRepository, auditoriaRepository);
    }

    @ParameterizedTest
    @EnumSource(value = EstadoInscripcion.class, names = {"CANCELADA", "REINTEGRADA"})
    void unaInscripcionCanceladaNoCambiaElReparto(EstadoInscripcion estado) {
        cuandoSeCambiaElReparto(estado);

        assertThatThrownBy(() -> service.cambiarReparto(CAPITAN_ID, INSCRIPCION_ID,
                List.of(parte(CAPITAN_ID, "10"), parte(JUGADOR_ID, "90"))))
                .extracting("status", "codigo").containsExactly(HttpStatus.CONFLICT, CodigoError.INSCRIPCION_NO_EDITABLE);
        verifyNoInteractions(nominaRepository, auditoriaRepository);
    }

    @Test
    void laInscripcionIndividualNoTieneRepartoDelPremio() {
        cuandoSeOperaLaIndividual(EstadoInscripcion.CONFIRMADA);

        assertThatThrownBy(() -> service.cambiarReparto(JUGADOR_ID, INSCRIPCION_ID, List.of(parte(JUGADOR_ID, "100"))))
                .extracting("status", "codigo").containsExactly(HttpStatus.BAD_REQUEST, CodigoError.VALIDACION);
        verifyNoInteractions(nominaRepository);
    }

    // --- mis inscripciones ----------------------------------------------------

    @Test
    void sinInscripcionesDevuelveUnaPaginaVacia() {
        when(inscripcionRepository.buscarMias(eq(JUGADOR_ID), isNull(), any())).thenReturn(Page.empty());

        Page<InscripcionResumen> mias = service.listarMias(JUGADOR_ID, null, PageRequest.of(0, 20));

        assertThat(mias.getContent()).isEmpty();
        assertThat(mias.getTotalElements()).isZero();
    }

    @Test
    void misInscripcionesVanDeLaMasNuevaALaMasViejaAunqueSePidaOtroOrden() {
        when(inscripcionRepository.buscarMias(eq(JUGADOR_ID), isNull(), any())).thenReturn(Page.empty());

        service.listarMias(JUGADOR_ID, null, PageRequest.of(1, 5, Sort.by("estado")));

        ArgumentCaptor<Pageable> pedida = ArgumentCaptor.forClass(Pageable.class);
        verify(inscripcionRepository).buscarMias(eq(JUGADOR_ID), isNull(), pedida.capture());
        assertThat(pedida.getValue()).isEqualTo(PageRequest.of(1, 5, Sort.by(Sort.Direction.DESC, "id")));
    }

    // --- escenario ------------------------------------------------------------

    private void cuandoSeCrea(Torneo torneo, Usuario usuario) {
        when(torneoRepository.findByIdAndEliminadoEnIsNull(TORNEO_ID)).thenReturn(Optional.of(torneo));
        when(usuarioRepository.findById(usuario.getId())).thenReturn(Optional.of(usuario));
    }

    private void conElEquipo(Equipo equipoDelCapitan) {
        when(equipoRepository.findByIdAndCapitanIdAndEliminadoEnIsNull(equipoDelCapitan.getId(), CAPITAN_ID))
                .thenReturn(Optional.of(equipoDelCapitan));
    }

    // el insert del borrador nuevo le pone el id
    private void guardaConId() {
        when(inscripcionRepository.saveAndFlush(any(Inscripcion.class)))
                .thenAnswer(pedido -> conId(pedido.getArgument(0), INSCRIPCION_ID));
    }

    private Inscripcion cuandoSeEdita(EstadoInscripcion estado) {
        Inscripcion inscripcion = deEquipo(INSCRIPCION_ID, porEquipos, equipo, estado);
        when(inscripcionRepository.torneoIdDeInscripcionPropia(INSCRIPCION_ID, CAPITAN_ID)).thenReturn(Optional.of(TORNEO_ID));
        when(comun.buscar(INSCRIPCION_ID)).thenReturn(inscripcion);
        return inscripcion;
    }

    private Inscripcion cuandoSeOperaLaIndividual(EstadoInscripcion estado) {
        Inscripcion inscripcion = individual(INSCRIPCION_ID, torneoIndividual, jugador, estado);
        when(inscripcionRepository.torneoIdDeInscripcionPropia(INSCRIPCION_ID, JUGADOR_ID)).thenReturn(Optional.of(TORNEO_ID));
        when(comun.buscar(INSCRIPCION_ID)).thenReturn(inscripcion);
        return inscripcion;
    }

    private Inscripcion cuandoSeConfirma(Inscripcion inscripcion, long titular) {
        when(comun.buscar(INSCRIPCION_ID)).thenReturn(inscripcion);
        when(comun.esDe(inscripcion, titular)).thenReturn(true);
        return inscripcion;
    }

    // el gratis y el de equipo confirman con la fila del torneo bloqueada y releen el estado
    private Inscripcion cuandoSeConfirmaConElTorneoBloqueado(Inscripcion inscripcion, long titular, Torneo torneo) {
        cuandoSeConfirma(inscripcion, titular);
        when(comun.torneoBloqueado(TORNEO_ID)).thenReturn(torneo);
        when(inscripcionRepository.estadoDe(INSCRIPCION_ID)).thenReturn(Optional.of(EstadoInscripcion.BORRADOR));
        return inscripcion;
    }

    private Inscripcion borradorDeEquipoConNomina(int tamanio, int maxima, Usuario... nomina) {
        porEquipos.setTamanioEquipo(tamanio);
        porEquipos.setNominaMaxima(maxima);
        Inscripcion borrador = cuandoSeConfirmaConElTorneoBloqueado(
                deEquipo(INSCRIPCION_ID, porEquipos, equipo, EstadoInscripcion.BORRADOR), CAPITAN_ID, porEquipos);
        when(nominaRepository.jugadoresDe(INSCRIPCION_ID)).thenReturn(List.of(nomina));
        return borrador;
    }

    // el capitán y los que hagan falta para llegar a esa cantidad
    private Usuario[] nominaDe(int jugadores) {
        Usuario[] nomina = new Usuario[jugadores];
        nomina[0] = capitan;
        for (int i = 1; i < jugadores; i++) {
            nomina[i] = usuario(10 + i);
        }
        return nomina;
    }

    private void cuandoSeCambiaElReparto(EstadoInscripcion estado) {
        when(inscripcionRepository.torneoIdDeInscripcionPropia(INSCRIPCION_ID, CAPITAN_ID)).thenReturn(Optional.of(TORNEO_ID));
        when(comun.torneoBloqueado(TORNEO_ID)).thenReturn(porEquipos);
        when(comun.buscar(INSCRIPCION_ID)).thenReturn(deEquipo(INSCRIPCION_ID, porEquipos, equipo, estado));
    }

    // el capitán y el jugador, con su % (nulo: un reparto de antes de CR-05)
    private List<Nomina> conLaNomina(String pctCapitan, String pctJugador) {
        List<Nomina> nomina = List.of(
                new Nomina(CAPITAN_ID, EQUIPO_ID, INSCRIPCION_ID, pctCapitan == null ? null : new BigDecimal(pctCapitan)),
                new Nomina(JUGADOR_ID, EQUIPO_ID, INSCRIPCION_ID, pctJugador == null ? null : new BigDecimal(pctJugador)));
        when(nominaRepository.findAllByIdInscripcionId(INSCRIPCION_ID)).thenReturn(nomina);
        return nomina;
    }

    private static RepartoIntegrante parte(long usuarioId, String pct) {
        return new RepartoIntegrante(usuarioId, new BigDecimal(pct));
    }

    private static InscripcionEquipoRequest existente(Long... nomina) {
        return new InscripcionEquipoRequest(EQUIPO_ID, null, List.of(nomina));
    }

    private static InscripcionEquipoRequest nuevo(String nombre, Long... nomina) {
        return new InscripcionEquipoRequest(null, nombre, List.of(nomina));
    }

    private Inscripcion inscripcionGuardada() {
        ArgumentCaptor<Inscripcion> guardada = ArgumentCaptor.forClass(Inscripcion.class);
        verify(inscripcionRepository).saveAndFlush(guardada.capture());
        return guardada.getValue();
    }

    private List<Nomina> nominaGuardada() {
        ArgumentCaptor<Nomina> fila = ArgumentCaptor.forClass(Nomina.class);
        verify(nominaRepository, atLeastOnce()).save(fila.capture());
        return fila.getAllValues();
    }

    private Auditoria auditoriaGuardada() {
        ArgumentCaptor<Auditoria> auditoria = ArgumentCaptor.forClass(Auditoria.class);
        verify(auditoriaRepository).save(auditoria.capture());
        return auditoria.getValue();
    }
}
