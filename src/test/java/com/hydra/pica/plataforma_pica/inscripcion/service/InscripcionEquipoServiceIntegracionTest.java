package com.hydra.pica.plataforma_pica.inscripcion.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doReturn;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.hydra.pica.plataforma_pica.TestcontainersConfiguration;
import com.hydra.pica.plataforma_pica.billetera.service.CobroService;
import com.hydra.pica.plataforma_pica.common.error.ApiException;
import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import com.hydra.pica.plataforma_pica.inscripcion.domain.EstadoInscripcion;
import com.hydra.pica.plataforma_pica.inscripcion.dto.InscripcionDetalle;
import com.hydra.pica.plataforma_pica.inscripcion.dto.InscripcionEquipoRequest;
import com.hydra.pica.plataforma_pica.inscripcion.dto.ReemplazoDetalle;
import com.hydra.pica.plataforma_pica.inscripcion.dto.ReemplazoRequest;
import com.hydra.pica.plataforma_pica.inscripcion.dto.RepartoIntegrante;
import com.hydra.pica.plataforma_pica.inscripcion.repository.InscripcionRepository;
import com.hydra.pica.plataforma_pica.user.domain.EstadoGeneral;
import com.hydra.pica.plataforma_pica.user.domain.EstadoUsuario;
import com.hydra.pica.plataforma_pica.user.domain.Persona;
import com.hydra.pica.plataforma_pica.user.domain.Usuario;
import com.hydra.pica.plataforma_pica.user.dto.UsuarioPublico;
import com.hydra.pica.plataforma_pica.user.repository.PersonaRepository;
import com.hydra.pica.plataforma_pica.user.repository.UsuarioRepository;
import org.assertj.core.api.InstanceOfAssertFactories;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.annotation.Transactional;

/**
 * Borrador de inscripción de equipo con su nómina (PICA-208) contra Postgres, con V16: las reglas que pone
 * la base (el máximo de nómina del torneo y las FK compuestas de la nómina), las consultas de duplicados y de la
 * nómina, y el camino de cada operación con la base. Lo que se decide en Java está en {@link InscripcionServiceTest},
 * {@link ReemplazoInscripcionServiceTest} e {@link InscripcionComunTest}. Cada test hace rollback al terminar.
 */
@SpringBootTest
@ActiveProfiles("dev")
@Import(TestcontainersConfiguration.class)
@Transactional
class InscripcionEquipoServiceIntegracionTest {

    @Autowired private InscripcionService inscripcionService;
    @Autowired private PagoInscripcionService pagoInscripcionService;
    @Autowired private ReemplazoInscripcionService reemplazoInscripcionService;
    @Autowired private InvitacionInscripcionService invitaciones;
    @MockitoSpyBean private InscripcionRepository inscripcionRepository;
    // sin uso acá: la misma configuración que InscripcionServiceIntegracionTest, así comparten el contexto de Spring
    @MockitoSpyBean private CobroService cobroService;
    @Autowired private UsuarioRepository usuarioRepository;
    @Autowired private PersonaRepository personaRepository;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private EntityManager entityManager;

    private Long organizador;
    private Long capitan;
    private Long equipo;
    private Long torneo;

    @BeforeEach
    void escenario() {
        organizador = usuario("org_eq").getId();
        capitan = usuario("cap_eq").getId();
        equipo = equipo("Los Halcones", capitan);
        torneo = torneoPorEquipos(5, 8);
    }

    // --- reglas de la base --------------------------------------------------

    @Test
    void unTorneoPorEquiposExigeElMaximoDeNomina() {
        assertThatThrownBy(() -> torneoPorEquipos(5, null))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_torneo_nomina_maxima");
    }

    @Test
    void elMaximoDeNominaNoPuedeSerMenorQueElTamanioDeEquipo() {
        assertThatThrownBy(() -> torneoPorEquipos(5, 4))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_torneo_nomina_maxima");
    }

    @Test
    void elMaximoDeNominaPuedeSerIgualAlTamanioDeEquipo() {
        assertThat(torneoPorEquipos(5, 5)).isNotNull();
    }

    @Test
    void unTorneoIndividualNoTieneMaximoDeNomina() {
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO torneo (organizador_id, nombre, reglamento_url, disciplina, formato, modalidad,
                                    tipo_participante, cupo_maximo, cupo_minimo, nomina_maxima, valor_inscripcion,
                                    pct_pozo_competidores, pct_premio_rifa, cierre_inscripcion_en, fecha_inicio, estado)
                VALUES (?, 'Torneo', 'https://r', 'Ajedrez', 'ELIMINACION_DIRECTA', 'ONLINE', 'INDIVIDUAL', 8, 2, 8,
                        1000, 50, 10, now() + interval '1 day', now() + interval '7 days', 'INSCRIPCION_ABIERTA')
                """, organizador))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_torneo_nomina_maxima");
    }

    @Test
    void laNominaSoloAceptaIntegrantesDelEquipo() {
        long inscripcion = inscripcionDeEquipo(torneo, equipo, "BORRADOR");
        Long ajeno = usuario("ajeno_eq").getId();

        assertThatThrownBy(() -> enNomina(inscripcion, ajeno, equipo))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("fk_nomina_integrante");
    }

    @Test
    void laNominaSoloAceptaElEquipoDeLaInscripcion() {
        long inscripcion = inscripcionDeEquipo(torneo, equipo, "BORRADOR");
        Long otroCapitan = usuario("cap2_eq").getId();
        Long otroEquipo = equipo("Los Gavilanes", otroCapitan);

        // el integrante es del otro equipo, pero la inscripción es de Los Halcones
        assertThatThrownBy(() -> enNomina(inscripcion, otroCapitan, otroEquipo))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("fk_nomina_inscripcion");
    }

    @Test
    void darDeBajaAUnIntegranteNoLoSacaDeLaNominaYaInscripta() {
        Long jugador = usuario("jug_eq").getId();
        integrante(equipo, jugador);
        long inscripcion = inscripcionDeEquipo(torneo, equipo, "BORRADOR");
        enNomina(inscripcion, capitan, equipo);
        enNomina(inscripcion, jugador, equipo);

        jdbc.update("UPDATE usuario_equipo SET eliminado_en = now() WHERE usuario_id = ? AND equipo_id = ?", jugador, equipo);

        assertThat(jdbc.queryForObject("SELECT count(*) FROM nomina WHERE inscripcion_id = ?", Integer.class, inscripcion))
                .isEqualTo(2);
    }

    // --- crear --------------------------------------------------------------

    @Test
    void creaElBorradorDeUnEquipoExistenteConElCapitanEnLaNomina() {
        InscripcionDetalle borrador = inscripcionService.crear(capitan, torneo, existente(equipo));

        assertThat(borrador.id()).isNotNull();
        assertThat(borrador.estado()).isEqualTo(EstadoInscripcion.BORRADOR);
        assertThat(borrador.torneoId()).isEqualTo(torneo);
        assertThat(borrador.usuarioId()).isNull();
        assertThat(borrador.equipo().id()).isEqualTo(equipo);
        assertThat(borrador.equipo().nombre()).isEqualTo("Los Halcones");
        assertThat(borrador.nomina()).extracting(UsuarioPublico::id).containsExactly(capitan);
        assertThat(borrador.reglamentoAceptadoEn()).isNull();
    }

    @Test
    void conUnNombreNuevoCreaElEquipoConElCapitanComoCapitanEIntegrante() {
        InscripcionDetalle borrador = inscripcionService.crear(capitan, torneo, nuevo("Los Zorros"));

        Map<String, Object> creado = jdbc.queryForMap("SELECT id, capitan_id, eliminado_en FROM equipo WHERE nombre = 'Los Zorros'");
        assertThat(creado).containsEntry("capitan_id", capitan);
        assertThat(creado.get("eliminado_en")).isNull();
        assertThat(borrador.equipo().id()).isEqualTo(creado.get("id"));
        assertThat(borrador.equipo().nombre()).isEqualTo("Los Zorros");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM usuario_equipo WHERE equipo_id = ? AND usuario_id = ? AND eliminado_en IS NULL",
                Integer.class, creado.get("id"), capitan)).isEqualTo(1);
        assertThat(borrador.nomina()).extracting(UsuarioPublico::id).containsExactly(capitan);
    }

    // --- nómina -------------------------------------------------------------

    @Test
    void unIntegranteDadoDeBajaQueSeVuelveACargarSeReactiva() {
        Long exIntegrante = integranteNuevo("ex_eq");
        jdbc.update("UPDATE usuario_equipo SET eliminado_en = now() WHERE usuario_id = ? AND equipo_id = ?", exIntegrante, equipo);
        assertThat(integranteActivo(exIntegrante, equipo)).isFalse();

        InscripcionDetalle borrador = inscripcionService.crear(capitan, torneo, existente(equipo, exIntegrante));

        // invitado: vuelve a ser integrante recién cuando acepta
        assertThat(integranteActivo(exIntegrante, equipo)).isFalse();
        assertThat(borrador.nomina()).extracting(UsuarioPublico::id).contains(exIntegrante);
        invitaciones.aceptar(exIntegrante, borrador.id());
        assertThat(integranteActivo(exIntegrante, equipo)).isTrue();
    }

    @Test
    void reemplazaUnJugadorDeUnaInscripcionConfirmada() {
        Long sale = integranteNuevo("sale_reemplazo_eq");
        Long entra = integranteNuevo("entra_reemplazo_eq");
        long id = inscripcionDeEquipo(torneo, equipo, "CONFIRMADA");
        enNomina(id, capitan, equipo);
        enNomina(id, sale, equipo);

        InscripcionDetalle propuesta = reemplazoInscripcionService.reemplazar(capitan, id, new ReemplazoRequest(sale, entra));
        // hasta que el que entra acepta, la nómina no cambia
        assertThat(propuesta.nomina()).extracting(UsuarioPublico::id).containsExactlyInAnyOrder(capitan, sale);
        assertThat(integranteActivo(entra, equipo)).isTrue();

        InscripcionDetalle reemplazada = invitaciones.aceptar(entra, id);

        assertThat(reemplazada.estado()).isEqualTo(EstadoInscripcion.CONFIRMADA);
        assertThat(reemplazada.nomina()).extracting(UsuarioPublico::id)
                .containsExactlyInAnyOrder(capitan, entra);
        assertThat(integranteActivo(entra, equipo)).isTrue();
        assertThat(integranteActivo(sale, equipo)).isTrue();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM nomina WHERE inscripcion_id = ?", Integer.class, id))
                .isEqualTo(2);
    }

    @Test
    void registraYDevuelveElHistorialDelMasViejoAlMasNuevo() {
        Long primero = integranteNuevo("primero_reemplazo_eq");
        Long segundo = integranteNuevo("segundo_reemplazo_eq");
        Long tercero = integranteNuevo("tercero_reemplazo_eq");
        long id = inscripcionDeEquipo(torneo, equipo, "CONFIRMADA");
        enNomina(id, capitan, equipo);
        enNomina(id, primero, equipo);

        reemplazoInscripcionService.reemplazar(capitan, id, new ReemplazoRequest(primero, segundo));
        invitaciones.aceptar(segundo, id);
        reemplazoInscripcionService.reemplazar(capitan, id, new ReemplazoRequest(segundo, tercero));
        invitaciones.aceptar(tercero, id);

        List<ReemplazoDetalle> historial = reemplazoInscripcionService.reemplazos(capitan, id);

        assertThat(historial).hasSize(2);
        assertThat(historial.get(0).sale().id()).isEqualTo(primero);
        assertThat(historial.get(0).entra().id()).isEqualTo(segundo);
        assertThat(historial.get(0).realizadoPor().id()).isEqualTo(capitan);
        assertThat(historial.get(0).reemplazadoEn()).isNotNull();
        assertThat(historial.get(1).sale().id()).isEqualTo(segundo);
        assertThat(historial.get(1).entra().id()).isEqualTo(tercero);
    }

    @Test
    void elQueEntraNoPuedeEstarYaEnLaNomina() {
        Long sale = integranteNuevo("sale_repetido_reemplazo_eq");
        Long entra = integranteNuevo("entra_repetido_reemplazo_eq");
        long id = inscripcionDeEquipo(torneo, equipo, "CONFIRMADA");
        enNomina(id, capitan, equipo);
        enNomina(id, sale, equipo);
        enNomina(id, entra, equipo);

        assertError(() -> reemplazoInscripcionService.reemplazar(capitan, id, new ReemplazoRequest(sale, entra)),
                HttpStatus.CONFLICT, CodigoError.REEMPLAZO_INVALIDO);
    }

    @Test
    void unReemplazoRechazadoNoTocaLaNominaNiElEquipoNiElHistorial() {
        Long sale = integranteNuevo("sale_rechazo_reemplazo_eq");
        Long entra = usuario("entra_rechazo_reemplazo_eq").getId();
        long id = inscripcionDeEquipo(torneo, equipo, "CONFIRMADA");
        enNomina(id, capitan, equipo);
        enNomina(id, sale, equipo);
        inscripcionActivaDeOtroEquipoCon(entra, "CONFIRMADA");

        assertError(() -> reemplazoInscripcionService.reemplazar(capitan, id, new ReemplazoRequest(sale, entra)),
                HttpStatus.CONFLICT, CodigoError.JUGADOR_YA_INSCRIPTO);

        assertThat(jdbc.queryForList("SELECT usuario_id FROM nomina WHERE inscripcion_id = ?", Long.class, id))
                .containsExactlyInAnyOrder(capitan, sale);
        assertThat(integranteActivo(entra, equipo)).isFalse();
        assertThat(reemplazoInscripcionService.reemplazos(capitan, id)).isEmpty();
    }

    @Test
    void elOrganizadorYLosDeLaNominaVenElHistorial() {
        Long jugador = integranteNuevo("jugador_historial_eq");
        Long sale = integranteNuevo("sale_historial_eq");
        Long entra = integranteNuevo("entra_historial_eq");
        long id = inscripcionDeEquipo(torneo, equipo, "CONFIRMADA");
        enNomina(id, capitan, equipo);
        enNomina(id, jugador, equipo);
        enNomina(id, sale, equipo);
        reemplazoInscripcionService.reemplazar(capitan, id, new ReemplazoRequest(sale, entra));
        invitaciones.aceptar(entra, id);

        assertThat(reemplazoInscripcionService.reemplazos(organizador, id)).extracting(r -> r.entra().id()).containsExactly(entra);
        assertThat(reemplazoInscripcionService.reemplazos(jugador, id)).extracting(r -> r.entra().id()).containsExactly(entra);
        assertThat(reemplazoInscripcionService.reemplazos(entra, id)).extracting(r -> r.entra().id()).containsExactly(entra);
    }

    @Test
    void sinReemplazosElHistorialEstaVacioAunqueOtraInscripcionLosTenga() {
        long id = inscripcionDeEquipo(torneo, equipo, "CONFIRMADA");
        enNomina(id, capitan, equipo);
        Long otroCapitan = usuario("cap_otro_historial_eq").getId();
        Long otroEquipo = equipo("Otro historial", otroCapitan);
        Long sale = usuario("sale_otro_historial_eq").getId();
        Long entra = usuario("entra_otro_historial_eq").getId();
        integrante(otroEquipo, sale);
        long otra = inscripcionDeEquipo(torneo, otroEquipo, "CONFIRMADA");
        enNomina(otra, otroCapitan, otroEquipo);
        enNomina(otra, sale, otroEquipo);
        reemplazoInscripcionService.reemplazar(otroCapitan, otra, new ReemplazoRequest(sale, entra));

        assertThat(reemplazoInscripcionService.reemplazos(capitan, id)).isEmpty();
    }

    @Test
    void unEquipoNuevoSumaALosJugadoresDeLaNomina() {
        Long jugador = usuario("jug_nuevo_eq").getId();

        InscripcionDetalle borrador = inscripcionService.crear(capitan, torneo, nuevo("Los Zorros", jugador));

        assertThat(borrador.nomina()).extracting(UsuarioPublico::id).containsExactlyInAnyOrder(capitan, jugador);
        assertThat(integranteActivo(jugador, borrador.equipo().id())).isFalse();
        invitaciones.aceptar(jugador, borrador.id());
        assertThat(integranteActivo(jugador, borrador.equipo().id())).isTrue();
    }

    // --- organizador y árbitros en la nómina (PICA-280) ---------------------

    @Test
    void unArbitroQueTodaviaNoAceptoTampocoSeCargaEnLaNomina() {
        Long arbitro = integranteNuevo("arbitro_pend_borrador_eq");
        jdbc.update("INSERT INTO torneo_arbitro (torneo_id, usuario_id, estado) VALUES (?, ?, 'PENDIENTE')", torneo, arbitro);

        assertError(() -> inscripcionService.crear(capitan, torneo, existente(equipo, arbitro)),
                HttpStatus.FORBIDDEN, CodigoError.INSCRIPCION_NO_PERMITIDA_EN_TORNEO);
    }

    // --- duplicados ---------------------------------------------------------

    @Test
    void elMismoEquipoConUnaInscripcionActivaEnElTorneoNoSeInscribeDeNuevo() {
        for (String estado : new String[] {"PENDIENTE_PAGO", "CONFIRMADA"}) {
            long otroTorneo = torneoPorEquipos(5, 8);
            inscripcionDeEquipo(otroTorneo, equipo, estado);

            assertError(() -> inscripcionService.crear(capitan, otroTorneo, existente(equipo)), HttpStatus.CONFLICT, CodigoError.INSCRIPCION_DUPLICADA);
        }
    }

    @Test
    void unCapitanConUnBorradorEnElTorneoNoCreaOtroConUnEquipoDistinto() {
        Long otroEquipo = equipo("Los Gavilanes", capitan);
        long idDelBorrador = inscripcionDeEquipo(torneo, equipo, "BORRADOR");

        ApiException error = catchThrowableOfType(ApiException.class,
                () -> inscripcionService.crear(capitan, torneo, existente(otroEquipo)));

        assertThat(error).isNotNull();
        assertThat(error.getStatus()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(error.getCodigo()).isEqualTo(CodigoError.INSCRIPCION_DUPLICADA);
        assertThat(error.getMessage()).contains("borrador " + idDelBorrador);
    }

    @Test
    void elBorradorDelCapitanEnOtroTorneoNoImpideCrearEnEste() {
        inscripcionDeEquipo(torneoPorEquipos(5, 8), equipo, "BORRADOR");
        Long otroEquipo = equipo("Los Gavilanes", capitan);

        assertThat(inscripcionService.crear(capitan, torneo, existente(otroEquipo)).estado()).isEqualTo(EstadoInscripcion.BORRADOR);
    }

    @Test
    void unJugadorQueYaFiguraEnLaNominaDeOtraInscripcionActivaSeRechaza() {
        Long compartido = usuario("compartido_eq").getId();
        integrante(equipo, compartido);
        inscripcionActivaDeOtroEquipoCon(compartido, "PENDIENTE_PAGO");

        assertJugadorYaInscripto(() -> inscripcionService.crear(capitan, torneo, existente(equipo, compartido)), compartido);
    }

    @Test
    void losBorradoresYLasCanceladasDeOtrosEquiposNoCuentanComoInscripcion() {
        Long compartido = usuario("compartido3_eq").getId();
        integrante(equipo, compartido);
        inscripcionActivaDeOtroEquipoCon(compartido, "BORRADOR");
        inscripcionActivaDeOtroEquipoCon(compartido, "CANCELADA");

        assertThat(inscripcionService.crear(capitan, torneo, existente(equipo, compartido)).nomina())
                .extracting(UsuarioPublico::id).contains(compartido);
    }

    @Test
    void laInscripcionActivaDeOtroTorneoNoImpideInscribirseAcaso() {
        Long compartido = usuario("compartido4_eq").getId();
        integrante(equipo, compartido);
        long otroTorneo = torneoPorEquipos(5, 8);
        Long otroEquipo = equipo("Los Gavilanes", usuario("cap3_eq").getId());
        integrante(otroEquipo, compartido);
        long activa = inscripcionDeEquipo(otroTorneo, otroEquipo, "CONFIRMADA");
        enNomina(activa, compartido, otroEquipo);

        assertThat(inscripcionService.crear(capitan, torneo, existente(equipo, compartido)).estado()).isEqualTo(EstadoInscripcion.BORRADOR);
    }

    // --- editar -------------------------------------------------------------

    @Test
    void editarReemplazaLaNominaDelBorrador() {
        Long sale = integranteNuevo("sale_eq");
        Long entra = integranteNuevo("entra_eq");
        long id = inscripcionService.crear(capitan, torneo, existente(equipo, sale)).id();

        InscripcionDetalle editado = inscripcionService.editar(capitan, id, existente(equipo, entra));

        assertThat(editado.id()).isEqualTo(id);
        assertThat(editado.nomina()).extracting(UsuarioPublico::id).containsExactlyInAnyOrder(capitan, entra);
        assertThat(inscripcionService.detalle(capitan, id).nomina()).extracting(UsuarioPublico::id)
                .containsExactlyInAnyOrder(capitan, entra);
    }

    @Test
    void editarPuedeCambiarElEquipoPorOtroDelCapitan() {
        Long jugador = integranteNuevo("jug2_eq");
        long id = inscripcionService.crear(capitan, torneo, existente(equipo, jugador)).id();
        Long otroEquipo = equipo("Los Gavilanes", capitan);

        InscripcionDetalle editado = inscripcionService.editar(capitan, id, existente(otroEquipo));

        assertThat(editado.equipo().id()).isEqualTo(otroEquipo);
        assertThat(editado.nomina()).extracting(UsuarioPublico::id).containsExactly(capitan);
    }

    @Test
    void unEquipoQueNoEsDelCapitanNoSeUsaAlEditar() {
        long id = inscripcionService.crear(capitan, torneo, existente(equipo)).id();
        Long ajeno = equipo("Ajeno", usuario("cap_ajeno_eq").getId());

        assertError(() -> inscripcionService.editar(capitan, id, existente(ajeno)), HttpStatus.NOT_FOUND, CodigoError.EQUIPO_NO_ENCONTRADO);
    }

    @Test
    void unEquipoDadoDeBajaNoSeUsaParaInscribirse() {
        jdbc.update("UPDATE equipo SET eliminado_en = now() WHERE id = ?", equipo);

        assertError(() -> inscripcionService.crear(capitan, torneo, existente(equipo)), HttpStatus.NOT_FOUND, CodigoError.EQUIPO_NO_ENCONTRADO);
    }

    @Test
    void alEditarSeVuelveAChequearQueElJugadorNoFigureEnOtraInscripcionActiva() {
        long id = inscripcionService.crear(capitan, torneo, existente(equipo)).id();
        Long compartido = usuario("compartido5_eq").getId();
        integrante(equipo, compartido);
        inscripcionActivaDeOtroEquipoCon(compartido, "CONFIRMADA");

        assertError(() -> inscripcionService.editar(capitan, id, existente(equipo, compartido)), HttpStatus.CONFLICT, CodigoError.JUGADOR_YA_INSCRIPTO);
    }

    // --- más reglas al crear y al editar ------------------------------------

    @Test
    void siGanaOtroPedidoSimultaneoDelMismoEquipoRespondeDuplicadaYNoUnErrorDeLaBase() {
        inscripcionDeEquipo(torneo, equipo, "BORRADOR");
        // los chequeos previos no ven a la otra inscripción, pero la clave única de la base sí
        doReturn(List.of()).when(inscripcionRepository).borradoresDe(anyLong(), anyLong());
        doReturn(Optional.empty()).when(inscripcionRepository).findByTorneoIdAndEquipoId(anyLong(), anyLong());

        assertError(() -> inscripcionService.crear(capitan, torneo, existente(equipo)), HttpStatus.CONFLICT, CodigoError.INSCRIPCION_DUPLICADA);
    }

    // --- confirmar ----------------------------------------------------------

    @Test
    void confirmarUnaNominaValidaLaDejaPendienteDePagoConLaFechaDelReglamento() {
        long dosATres = torneoPorEquipos(2, 3);
        Long jugador = integranteNuevo("conf1_eq");
        long id = inscripcionService.crear(capitan, dosATres, existente(equipo, jugador)).id();
        invitaciones.aceptar(jugador, id);
        Instant antes = Instant.now();

        InscripcionDetalle confirmada = inscripcionService.confirmar(capitan, id, true);

        assertThat(confirmada.estado()).isEqualTo(EstadoInscripcion.PENDIENTE_PAGO);
        assertThat(confirmada.reglamentoAceptadoEn()).isBetween(antes.minusSeconds(1), Instant.now().plusSeconds(1));
        assertThat(confirmada.nomina()).extracting(UsuarioPublico::id).containsExactlyInAnyOrder(capitan, jugador);
    }

    @Test
    void conMenosJugadoresQueElTamanioDeEquipoNoSeConfirma() {
        long dosATres = torneoPorEquipos(2, 3);
        long id = inscripcionService.crear(capitan, dosATres, existente(equipo)).id();

        assertError(() -> inscripcionService.confirmar(capitan, id, true), HttpStatus.CONFLICT, CodigoError.NOMINA_INVALIDA);

        InscripcionDetalle vista = inscripcionService.detalle(capitan, id);
        assertThat(vista.estado()).isEqualTo(EstadoInscripcion.BORRADOR);
        assertThat(vista.reglamentoAceptadoEn()).isNull();
    }

    @Test
    void unJugadorQueQuedoInscriptoEnOtroEquipoMientrasTantoNoDejaConfirmar() {
        long dosATres = torneoPorEquipos(2, 3);
        Long compartido = usuario("compartido6_eq").getId();
        long id = inscripcionService.crear(capitan, dosATres, existente(equipo, compartido)).id();
        invitaciones.aceptar(compartido, id);
        // otro capitán confirmó antes a un equipo con el mismo jugador
        Long otroCapitan = usuario("cap5_eq").getId();
        Long otroEquipo = equipo("Los Gavilanes", otroCapitan);
        integrante(otroEquipo, compartido);
        long activa = inscripcionDeEquipo(dosATres, otroEquipo, "PENDIENTE_PAGO");
        enNomina(activa, otroCapitan, otroEquipo);
        enNomina(activa, compartido, otroEquipo);

        assertError(() -> inscripcionService.confirmar(capitan, id, true), HttpStatus.CONFLICT, CodigoError.JUGADOR_YA_INSCRIPTO);
        assertThat(inscripcionService.detalle(capitan, id).estado()).isEqualTo(EstadoInscripcion.BORRADOR);
    }

    // --- resumen de pago y pago ---------------------------------------------

    @Test
    void elCapitanPagaLaInscripcionDeEquipoYElCupoDisponibleBajaEnUno() {
        long dosATres = torneoPorEquipos(2, 3);
        Long jugador = integranteNuevo("pago1_eq");
        long id = inscripcionService.crear(capitan, dosATres, existente(equipo, jugador)).id();
        invitaciones.aceptar(jugador, id);
        inscripcionService.confirmar(capitan, id, true);
        assertThat(pagoInscripcionService.resumenPago(capitan, id).cupoDisponible()).isEqualTo(8);

        InscripcionDetalle pagada = pagoInscripcionService.pagar(capitan, id);

        assertThat(pagada.estado()).isEqualTo(EstadoInscripcion.CONFIRMADA);
        assertThat(pagada.nomina()).extracting(UsuarioPublico::id).containsExactlyInAnyOrder(capitan, jugador);
        Map<String, Object> cobro = jdbc.queryForMap("""
                SELECT m.tipo, m.estado, m.monto, b.usuario_id
                FROM movimiento m JOIN billetera b ON b.id = m.billetera_id
                WHERE m.inscripcion_id = ?
                """, id);
        assertThat(cobro).containsEntry("tipo", "INSCRIPCION").containsEntry("estado", "CONFIRMADO").containsEntry("usuario_id", capitan);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM inscripcion WHERE torneo_id = ? AND estado = 'CONFIRMADA'", Integer.class, dosATres))
                .isEqualTo(1);
    }

    // PICA-541: entre confirmar y pagar dan de baja a un jugador (la baja deja el estado ACTIVO) o el organizador baja
    // la nómina máxima; el pago vuelve a mirar la nómina y no cobra
    @Test
    void unJugadorDadoDeBajaDespuesDeConfirmarNoDejaPagar() {
        long dosATres = torneoPorEquipos(2, 3);
        Long jugador = integranteNuevo("pago_baja_eq");
        long id = inscripcionService.crear(capitan, dosATres, existente(equipo, jugador)).id();
        invitaciones.aceptar(jugador, id);
        inscripcionService.confirmar(capitan, id, true);
        jdbc.update("UPDATE usuario SET eliminado_en = now() WHERE id = ?", jugador);
        entityManager.clear();

        assertError(() -> pagoInscripcionService.pagar(capitan, id), HttpStatus.CONFLICT, CodigoError.USUARIO_NO_ACTIVO);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM movimiento WHERE inscripcion_id = ?", Integer.class, id)).isZero();
    }

    @Test
    void siBajaronLaNominaMaximaDespuesDeConfirmarNoSePaga() {
        long dosATres = torneoPorEquipos(2, 3);
        Long uno = integranteNuevo("pago_max1_eq");
        Long dos = integranteNuevo("pago_max2_eq");
        long id = inscripcionService.crear(capitan, dosATres, existente(equipo, uno, dos)).id();
        invitaciones.aceptar(uno, id);
        invitaciones.aceptar(dos, id);
        inscripcionService.confirmar(capitan, id, true);
        jdbc.update("UPDATE torneo SET nomina_maxima = 2 WHERE id = ?", dosATres);
        entityManager.clear();

        assertError(() -> pagoInscripcionService.pagar(capitan, id), HttpStatus.CONFLICT, CodigoError.NOMINA_INVALIDA);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM movimiento WHERE inscripcion_id = ?", Integer.class, id)).isZero();
    }

    @Test
    void soloElCapitanPagaLaInscripcionDeEquipo() {
        long dosATres = torneoPorEquipos(2, 3);
        Long jugador = integranteNuevo("pago3_eq");
        long id = inscripcionService.crear(capitan, dosATres, existente(equipo, jugador)).id();
        invitaciones.aceptar(jugador, id);
        inscripcionService.confirmar(capitan, id, true);

        assertError(() -> pagoInscripcionService.pagar(jugador, id), HttpStatus.NOT_FOUND, CodigoError.INSCRIPCION_NO_ENCONTRADA);
        assertError(() -> pagoInscripcionService.pagar(organizador, id), HttpStatus.NOT_FOUND, CodigoError.INSCRIPCION_NO_ENCONTRADA);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM movimiento WHERE inscripcion_id = ?", Integer.class, id)).isZero();
    }

    @Test
    void cancelarUnaPendienteDePagoDeEquipoLiberaALosJugadoresDeLaNomina() {
        long dosATres = torneoPorEquipos(2, 3);
        Long jugador = integranteNuevo("libre_eq");
        long id = inscripcionService.crear(capitan, dosATres, existente(equipo, jugador)).id();
        invitaciones.aceptar(jugador, id);
        inscripcionService.confirmar(capitan, id, true);
        Long otroCapitan = usuario("cap6_eq").getId();
        Long otroEquipo = equipo("Los Gavilanes", otroCapitan);
        assertError(() -> inscripcionService.crear(otroCapitan, dosATres, existente(otroEquipo, jugador)), HttpStatus.CONFLICT, CodigoError.JUGADOR_YA_INSCRIPTO);

        inscripcionService.cancelar(capitan, id);

        assertThat(inscripcionService.crear(otroCapitan, dosATres, existente(otroEquipo, jugador)).nomina())
                .extracting(UsuarioPublico::id).contains(jugador);
    }

    @Test
    void lasNominasYaConfirmadasNoCambianSiDespuesCrecenLosIntegrantesDelEquipo() {
        long dosATres = torneoPorEquipos(2, 3);
        Long jugador = integranteNuevo("antes_eq");
        long id = inscripcionService.crear(capitan, dosATres, existente(equipo, jugador)).id();
        invitaciones.aceptar(jugador, id);
        inscripcionService.confirmar(capitan, id, true);

        integranteNuevo("despues_eq");

        assertThat(inscripcionService.detalle(capitan, id).nomina()).extracting(UsuarioPublico::id)
                .containsExactlyInAnyOrder(capitan, jugador);
    }

    // --- ver y cancelar -----------------------------------------------------

    @Test
    void elCapitanElOrganizadorYLosDeLaNominaVenElBorradorConSuEquipoYSuNomina() {
        Long enNomina = integranteNuevo("nom_eq");
        long id = inscripcionService.crear(capitan, torneo, existente(equipo, enNomina)).id();

        for (Long quien : List.of(capitan, organizador, enNomina)) {
            InscripcionDetalle vista = inscripcionService.detalle(quien, id);

            assertThat(vista.id()).isEqualTo(id);
            assertThat(vista.equipo().nombre()).isEqualTo("Los Halcones");
            assertThat(vista.nomina()).extracting(UsuarioPublico::id).containsExactlyInAnyOrder(capitan, enNomina);
        }
    }

    @Test
    void darDeBajaAUnIntegranteNoLoSacaDeLaNominaDeLaInscripcion() {
        Long jugador = integranteNuevo("baja_eq");
        long id = inscripcionService.crear(capitan, torneo, existente(equipo, jugador)).id();

        jdbc.update("UPDATE usuario_equipo SET eliminado_en = now() WHERE usuario_id = ? AND equipo_id = ?", jugador, equipo);

        assertThat(inscripcionService.detalle(capitan, id).nomina()).extracting(UsuarioPublico::id)
                .containsExactlyInAnyOrder(capitan, jugador);
    }

    // --- reabrir ------------------------------------------------------------

    @Test
    void despuesDeReabrirSeEditaLaNominaYSeConfirmaDeNuevo() {
        long dosATres = torneoPorEquipos(2, 3);
        Long primero = integranteNuevo("reab3a_eq");
        Long segundo = integranteNuevo("reab3b_eq");
        long id = inscripcionService.crear(capitan, dosATres, existente(equipo, primero)).id();
        invitaciones.aceptar(primero, id);
        inscripcionService.confirmar(capitan, id, true);

        inscripcionService.reabrir(capitan, id);
        inscripcionService.editar(capitan, id, existente(equipo, segundo));
        invitaciones.aceptar(segundo, id);
        InscripcionDetalle confirmada = inscripcionService.confirmar(capitan, id, true);

        assertThat(confirmada.estado()).isEqualTo(EstadoInscripcion.PENDIENTE_PAGO);
        assertThat(confirmada.reglamentoAceptadoEn()).isNotNull();
        assertThat(confirmada.nomina()).extracting(UsuarioPublico::id).containsExactlyInAnyOrder(capitan, segundo);
    }

    // --- invitación a la nómina --------------------------------------------

    @Test
    void elJugadorQueSumaElCapitanQuedaInvitadoYElBorradorNoSeConfirmaHastaQueAcepte() {
        long dosATres = torneoPorEquipos(2, 3);
        Long jugador = usuario("inv1_eq").getId();
        long id = inscripcionService.crear(capitan, dosATres, existente(equipo, jugador)).id();

        assertThat(inscripcionService.detalle(capitan, id).pendientes()).containsExactly(jugador);
        assertThat(inscripcionService.detalle(capitan, id).invitacion()).isNull();
        assertThat(inscripcionService.detalle(jugador, id).invitacion())
                .isEqualTo(new InscripcionDetalle.Invitacion(InscripcionDetalle.TipoInvitacion.NOMINA, null));
        ApiException error = catchThrowableOfType(ApiException.class, () -> inscripcionService.confirmar(capitan, id, true));
        assertThat(error.getCodigo()).isEqualTo(CodigoError.NOMINA_PENDIENTE);
        assertThat(error.getPropiedades().get("pendientes")).asInstanceOf(InstanceOfAssertFactories.LIST)
                .extracting(p -> ((UsuarioPublico) p).id()).containsExactly(jugador);
        assertThat(integranteActivo(jugador, equipo)).isFalse();

        InscripcionDetalle aceptada = invitaciones.aceptar(jugador, id);

        assertThat(aceptada.pendientes()).isEmpty();
        assertThat(aceptada.invitacion()).isNull();
        assertThat(integranteActivo(jugador, equipo)).isTrue();
        assertThat(inscripcionService.confirmar(capitan, id, true).estado()).isEqualTo(EstadoInscripcion.PENDIENTE_PAGO);
    }

    @Test
    void unInvitadoQueRechazaSaleDeLaNominaYDelEquipoYElRepartoVuelveAlCapitan() {
        Long jugador = usuario("inv2_eq").getId();
        InscripcionDetalle borrador = inscripcionService.crear(capitan, torneo, nuevo("Los Teros", jugador));
        long id = borrador.id();

        invitaciones.rechazar(jugador, id);

        InscripcionDetalle vista = inscripcionService.detalle(capitan, id);
        assertThat(vista.nomina()).extracting(UsuarioPublico::id).containsExactly(capitan);
        assertThat(vista.reparto()).extracting(r -> r.pct()).containsExactly(new BigDecimal("100.00"));
        assertThat(integranteActivo(jugador, borrador.equipo().id())).isFalse();
        assertError(() -> inscripcionService.detalle(jugador, id), HttpStatus.NOT_FOUND, CodigoError.INSCRIPCION_NO_ENCONTRADA);
        assertError(() -> invitaciones.aceptar(jugador, id), HttpStatus.NOT_FOUND, CodigoError.INVITACION_NO_ENCONTRADA);
    }

    @Test
    void quienNoTieneUnaInvitacionPendienteNoAceptaNiRechaza() {
        Long jugador = usuario("inv3_eq").getId();
        Long ajeno = usuario("inv3_ajeno_eq").getId();
        long id = inscripcionService.crear(capitan, torneo, existente(equipo, jugador)).id();
        invitaciones.aceptar(jugador, id);

        for (Long quien : List.of(capitan, organizador, ajeno, jugador)) {
            assertError(() -> invitaciones.aceptar(quien, id), HttpStatus.NOT_FOUND, CodigoError.INVITACION_NO_ENCONTRADA);
            assertError(() -> invitaciones.rechazar(quien, id), HttpStatus.NOT_FOUND, CodigoError.INVITACION_NO_ENCONTRADA);
        }
        assertError(() -> invitaciones.aceptar(jugador, 999_999L), HttpStatus.NOT_FOUND, CodigoError.INVITACION_NO_ENCONTRADA);
    }

    @Test
    void alEditarElBorradorLosQueYaAceptaronSiguenAceptadosYLosNuevosQuedanInvitados() {
        Long a = usuario("inv4a_eq").getId();
        Long b = usuario("inv4b_eq").getId();
        long id = inscripcionService.crear(capitan, torneo, existente(equipo, a)).id();
        invitaciones.aceptar(a, id);

        InscripcionDetalle editada = inscripcionService.editar(capitan, id, existente(equipo, a, b));

        assertThat(editada.nomina()).extracting(UsuarioPublico::id).containsExactlyInAnyOrder(capitan, a, b);
        assertThat(editada.pendientes()).containsExactly(b);
    }

    @Test
    void unaInvitacionSinResponderNoImpideAnotarseEnOtroEquipoDelTorneo() {
        Long jugador = usuario("inv5_eq").getId();
        inscripcionService.crear(capitan, torneo, existente(equipo, jugador));
        Long otroCapitan = usuario("inv5_cap_eq").getId();
        Long otroEquipo = equipo("Los Chimangos", otroCapitan);

        long otra = inscripcionService.crear(otroCapitan, torneo, existente(otroEquipo, jugador)).id();
        invitaciones.aceptar(jugador, otra);

        assertThat(inscripcionService.detalle(jugador, otra).pendientes()).isEmpty();
    }

    @Test
    void unReemplazoRechazadoPorElQueEntraDejaLaNominaComoEstaba() {
        Long sale = integranteNuevo("inv6_sale_eq");
        Long entra = usuario("inv6_entra_eq").getId();
        long id = inscripcionDeEquipo(torneo, equipo, "CONFIRMADA");
        enNomina(id, capitan, equipo);
        enNomina(id, sale, equipo);
        reemplazoInscripcionService.reemplazar(capitan, id, new ReemplazoRequest(sale, entra));

        InscripcionDetalle comoLaVeElQueEntra = inscripcionService.detalle(entra, id);
        assertThat(comoLaVeElQueEntra.invitacion().tipo()).isEqualTo(InscripcionDetalle.TipoInvitacion.REEMPLAZO);
        assertThat(comoLaVeElQueEntra.invitacion().sale().id()).isEqualTo(sale);
        assertThat(reemplazoInscripcionService.reemplazos(capitan, id)).extracting(ReemplazoDetalle::pendiente)
                .containsExactly(true);
        assertThat(integranteActivo(entra, equipo)).isFalse();

        invitaciones.rechazar(entra, id);

        assertThat(jdbc.queryForList("SELECT usuario_id FROM nomina WHERE inscripcion_id = ?", Long.class, id))
                .containsExactlyInAnyOrder(capitan, sale);
        assertThat(reemplazoInscripcionService.reemplazos(capitan, id)).isEmpty();
        assertError(() -> inscripcionService.detalle(entra, id), HttpStatus.NOT_FOUND, CodigoError.INSCRIPCION_NO_ENCONTRADA);
    }

    @Test
    void unReemplazoNuevoParaElMismoQueSaleDescartaAlPendiente() {
        Long sale = integranteNuevo("inv7_sale_eq");
        Long primero = usuario("inv7_a_eq").getId();
        Long segundo = usuario("inv7_b_eq").getId();
        long id = inscripcionDeEquipo(torneo, equipo, "CONFIRMADA");
        enNomina(id, capitan, equipo);
        enNomina(id, sale, equipo);

        reemplazoInscripcionService.reemplazar(capitan, id, new ReemplazoRequest(sale, primero));
        reemplazoInscripcionService.reemplazar(capitan, id, new ReemplazoRequest(sale, segundo));

        assertThat(reemplazoInscripcionService.reemplazos(capitan, id)).extracting(r -> r.entra().id())
                .containsExactly(segundo);
        assertError(() -> invitaciones.aceptar(primero, id), HttpStatus.NOT_FOUND, CodigoError.INVITACION_NO_ENCONTRADA);
    }

    // --- reparto del premio (CR-05) -----------------------------------------

    @Test
    void alCambiarLaNominaDelBorradorElRepartoVuelveAPartesIguales() {
        Long a = integranteNuevo("rep_c_eq");
        Long b = integranteNuevo("rep_d_eq");
        InscripcionDetalle borrador = inscripcionService.crear(capitan, torneo, existente(equipo, a, b));
        inscripcionService.cambiarReparto(capitan, borrador.id(), List.of(new RepartoIntegrante(capitan, new BigDecimal("70")),
                new RepartoIntegrante(a, new BigDecimal("20")), new RepartoIntegrante(b, new BigDecimal("10"))));

        InscripcionDetalle editado = inscripcionService.editar(capitan, borrador.id(), existente(equipo, a));

        assertThat(editado.reparto()).containsExactlyInAnyOrder(
                new RepartoIntegrante(capitan, new BigDecimal("50.00")), new RepartoIntegrante(a, new BigDecimal("50.00")));
    }

    @Test
    void elCapitanCambiaElRepartoAunqueYaPagoYQuedaAuditado() {
        Long a = integranteNuevo("rep_e_eq");
        long id = confirmadaConReparto(a, "60.00", "40.00");

        InscripcionDetalle detalle = inscripcionService.cambiarReparto(capitan, id,
                List.of(new RepartoIntegrante(a, new BigDecimal("25.5")), new RepartoIntegrante(capitan, new BigDecimal("74.5"))));

        assertThat(detalle.reparto()).containsExactlyInAnyOrder(
                new RepartoIntegrante(capitan, new BigDecimal("74.50")), new RepartoIntegrante(a, new BigDecimal("25.50")));
        Map<String, Object> entrada = jdbc.queryForMap(
                "SELECT usuario_id, accion, detalle::text AS detalle FROM auditoria WHERE entidad = 'INSCRIPCION' AND entidad_id = ?",
                String.valueOf(id));
        assertThat(entrada).containsEntry("usuario_id", capitan).containsEntry("accion", "MODIFICACION");
        assertThat(entrada.get("detalle").toString())
                .contains("\"antes\"").contains("\"despues\"")
                .contains("\"" + capitan + "\": \"60.00\"").contains("\"" + capitan + "\": \"74.50\"")
                .contains("\"" + a + "\": \"25.50\"");
    }

    private long confirmadaConReparto(Long integrante, String pctCapitan, String pctIntegrante) {
        long id = inscripcionDeEquipo(torneo, equipo, "CONFIRMADA");
        enNominaConPct(id, capitan, pctCapitan);
        enNominaConPct(id, integrante, pctIntegrante);
        return id;
    }

    private void enNominaConPct(long inscripcionId, Long usuarioId, String pct) {
        jdbc.update("INSERT INTO nomina (inscripcion_id, usuario_id, equipo_id, pct_premio, aceptada_en) VALUES (?, ?, ?, ?, now())",
                inscripcionId, usuarioId, equipo, new BigDecimal(pct));
    }

    // --- escenario ----------------------------------------------------------

    private void assertError(ThrowingCallable accion, HttpStatus status, CodigoError codigo) {
        ApiException error = catchThrowableOfType(ApiException.class, accion);
        assertThat(error).isNotNull();
        assertThat(error.getStatus()).isEqualTo(status);
        assertThat(error.getCodigo()).isEqualTo(codigo);
    }

    // CE4-4: el 409 dice cuál es el jugador, con lo mismo que muestra la nómina
    private void assertJugadorYaInscripto(ThrowingCallable accion, Long jugadorId) {
        ApiException error = catchThrowableOfType(ApiException.class, accion);
        assertThat(error).isNotNull();
        assertThat(error.getCodigo()).isEqualTo(CodigoError.JUGADOR_YA_INSCRIPTO);
        assertThat(error.getPropiedades().get("jugador")).isInstanceOfSatisfying(UsuarioPublico.class, jugador -> {
            assertThat(jugador.id()).isEqualTo(jugadorId);
            assertThat(jugador.username()).isNotBlank();
            assertThat(jugador.nombres()).isNotBlank();
        });
    }

    // una inscripción de otro equipo en el mismo torneo, con el jugador en su nómina
    private void inscripcionActivaDeOtroEquipoCon(Long jugador, String estado) {
        Long otroCapitan = usuario("capx_" + estado.toLowerCase() + "_" + jugador).getId();
        Long otroEquipo = equipo("Rival " + estado + jugador, otroCapitan);
        integrante(otroEquipo, jugador);
        long inscripcion = inscripcionDeEquipo(torneo, otroEquipo, estado);
        enNomina(inscripcion, otroCapitan, otroEquipo);
        enNomina(inscripcion, jugador, otroEquipo);
    }

    private Long integranteNuevo(String nombre) {
        Long id = usuario(nombre).getId();
        integrante(equipo, id);
        return id;
    }

    private boolean integranteActivo(Long usuarioId, long equipoId) {
        return jdbc.queryForObject("SELECT count(*) FROM usuario_equipo WHERE usuario_id = ? AND equipo_id = ? AND eliminado_en IS NULL",
                Integer.class, usuarioId, equipoId) == 1;
    }

    private InscripcionEquipoRequest existente(long equipoId, Long... nomina) {
        return new InscripcionEquipoRequest(equipoId, null, List.of(nomina));
    }

    private InscripcionEquipoRequest nuevo(String nombre, Long... nomina) {
        return new InscripcionEquipoRequest(null, nombre, List.of(nomina));
    }

    private long torneoPorEquipos(int tamanio, Integer nominaMaxima) {
        return jdbc.queryForObject("""
                INSERT INTO torneo (organizador_id, nombre, reglamento_url, disciplina, formato, modalidad,
                                    tipo_participante, cupo_maximo, cupo_minimo, tamanio_equipo, nomina_maxima,
                                    valor_inscripcion, pct_pozo_competidores, pct_premio_rifa, cierre_inscripcion_en,
                                    fecha_inicio, estado)
                VALUES (?, 'Torneo', 'https://r', 'Futbol', 'ELIMINACION_DIRECTA', 'PRESENCIAL', 'EQUIPO', 8, 2, ?, ?,
                        1000, 50, 10, now() + interval '1 day', now() + interval '7 days', 'INSCRIPCION_ABIERTA')
                RETURNING id
                """, Long.class, organizador, tamanio, nominaMaxima);
    }

    private long equipo(String nombre, Long capitanId) {
        long id = jdbc.queryForObject("INSERT INTO equipo (capitan_id, nombre) VALUES (?, ?) RETURNING id", Long.class, capitanId, nombre);
        integrante(id, capitanId);
        return id;
    }

    private void integrante(long equipoId, Long usuarioId) {
        jdbc.update("INSERT INTO usuario_equipo (usuario_id, equipo_id) VALUES (?, ?)", usuarioId, equipoId);
    }

    private long inscripcionDeEquipo(long torneoId, long equipoId, String estado) {
        return jdbc.queryForObject("""
                INSERT INTO inscripcion (torneo_id, equipo_id, estado, reglamento_aceptado_en)
                VALUES (?, ?, ?, CASE WHEN ? = 'BORRADOR' THEN NULL ELSE now() END)
                RETURNING id
                """, Long.class, torneoId, equipoId, estado, estado);
    }

    private void enNomina(long inscripcionId, Long usuarioId, long equipoId) {
        jdbc.update("INSERT INTO nomina (inscripcion_id, usuario_id, equipo_id, aceptada_en) VALUES (?, ?, ?, now())", inscripcionId, usuarioId, equipoId);
    }

    private Usuario usuario(String nombre) {
        Persona persona = new Persona();
        persona.setNombres(nombre);
        persona.setApellidos("Test");
        persona.setEstado(EstadoGeneral.ACTIVO);
        persona = personaRepository.save(persona);

        Usuario usuario = new Usuario();
        usuario.setUsername(nombre);
        usuario.setEmail(nombre + "@example.com");
        usuario.setEstado(EstadoUsuario.ACTIVO);
        usuario.setEmailVerificado(true);
        usuario.setPersona(persona);
        return usuarioRepository.save(usuario);
    }
}
