package com.hydra.pica.plataforma_pica.inscripcion.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;

import com.hydra.pica.plataforma_pica.TestcontainersConfiguration;
import com.hydra.pica.plataforma_pica.billetera.service.CobroService;
import com.hydra.pica.plataforma_pica.common.error.ApiException;
import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import com.hydra.pica.plataforma_pica.control.service.BloqueoService;
import com.hydra.pica.plataforma_pica.inscripcion.domain.EstadoInscripcion;
import com.hydra.pica.plataforma_pica.inscripcion.dto.InscripcionDetalle;
import com.hydra.pica.plataforma_pica.inscripcion.dto.ResumenPago;
import com.hydra.pica.plataforma_pica.inscripcion.repository.InscripcionRepository;
import com.hydra.pica.plataforma_pica.user.domain.EstadoGeneral;
import com.hydra.pica.plataforma_pica.user.domain.EstadoUsuario;
import com.hydra.pica.plataforma_pica.user.domain.Persona;
import com.hydra.pica.plataforma_pica.user.domain.Usuario;
import com.hydra.pica.plataforma_pica.user.repository.PersonaRepository;
import com.hydra.pica.plataforma_pica.user.repository.UsuarioRepository;
import jakarta.persistence.EntityManager;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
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
 * Borrador de inscripción individual (PICA-208) contra Postgres, con V14: el camino de cada operación con la base,
 * las consultas que deciden duplicados y cupo, el cobro y las reglas de la base. Lo que se decide en Java está en
 * {@link InscripcionServiceTest}, {@link PagoInscripcionServiceTest} e {@link InscripcionComunTest}. Cada test hace
 * rollback al terminar.
 */
@SpringBootTest
@ActiveProfiles("dev")
@Import(TestcontainersConfiguration.class)
@Transactional
class InscripcionServiceIntegracionTest {

    @Autowired private InscripcionService inscripcionService;
    @Autowired private PagoInscripcionService pagoInscripcionService;
    @MockitoSpyBean private InscripcionRepository inscripcionRepository;
    @MockitoSpyBean private CobroService cobroService;
    @Autowired private BloqueoService bloqueoService;
    @Autowired private UsuarioRepository usuarioRepository;
    @Autowired private PersonaRepository personaRepository;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private EntityManager entityManager;

    private Long organizador;
    private Long jugador;
    private Long torneo;

    @BeforeEach
    void escenario() {
        organizador = usuario("org_insc").getId();
        jugador = usuario("jug_insc").getId();
        torneo = torneoIndividual("INSCRIPCION_ABIERTA", "now() + interval '1 day'");
    }

    // --- crear --------------------------------------------------------------

    @Test
    void creaUnBorradorDelUsuarioEnElTorneo() {
        InscripcionDetalle inscripcion = inscripcionService.crear(jugador, torneo, null);

        assertThat(inscripcion.id()).isNotNull();
        assertThat(inscripcion.torneoId()).isEqualTo(torneo);
        assertThat(inscripcion.usuarioId()).isEqualTo(jugador);
        assertThat(inscripcion.estado()).isEqualTo(EstadoInscripcion.BORRADOR);
        assertThat(inscripcion.reglamentoAceptadoEn()).isNull();
        assertThat(inscripcion.creadoEn()).isNotNull();
    }

    @Test
    void unTorneoDadoDeBajaNoSeEncuentra() {
        jdbc.update("UPDATE torneo SET eliminado_en = now() WHERE id = ?", torneo);

        assertError(() -> inscripcionService.crear(jugador, torneo, null), HttpStatus.NOT_FOUND, CodigoError.TORNEO_NO_ENCONTRADO);
    }

    // --- quién puede inscribirse --------------------------------------------

    @Test
    void conUnaInscripcionActivaNoSeInscribeDeNuevo() {
        inscripcionDe(jugador, "PENDIENTE_PAGO");

        assertError(() -> inscripcionService.crear(jugador, torneo, null), HttpStatus.CONFLICT, CodigoError.INSCRIPCION_DUPLICADA);
    }

    @Test
    void alConfirmarConOtraActivaElErrorTraeElIdDeLaOtra() {
        long borrador = inscripcionDe(jugador, "BORRADOR");
        long otra = inscripcionDe(jugador, "PENDIENTE_PAGO");

        assertThat(inscripcionIdDelError(() -> inscripcionService.confirmar(jugador, borrador, true))).isEqualTo(otra);
    }

    @Test
    void conUnBorradorEnElTorneoNoSeCreaOtroYElErrorTraeElIdDelExistente() {
        long existente = inscripcionDe(jugador, "BORRADOR");

        ApiException error = catchThrowableOfType(ApiException.class, () -> inscripcionService.crear(jugador, torneo, null));

        assertThat(error).isNotNull();
        assertThat(error.getStatus()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(error.getCodigo()).isEqualTo(CodigoError.INSCRIPCION_DUPLICADA);
        assertThat(error.getMessage()).contains("borrador " + existente);
    }

    @Test
    void elBorradorDeOtroUsuarioNoImpideCrearElPropio() {
        inscripcionDe(usuario("otro_borr").getId(), "BORRADOR");

        assertThat(inscripcionService.crear(jugador, torneo, null).estado()).isEqualTo(EstadoInscripcion.BORRADOR);
    }

    @Test
    void unaCanceladaNoImpideInscribirseDeNuevo() {
        inscripcionDe(jugador, "CANCELADA");

        assertThat(inscripcionService.crear(jugador, torneo, null).estado()).isEqualTo(EstadoInscripcion.BORRADOR);
    }

    // --- ver ----------------------------------------------------------------

    @Test
    void elParticipanteVeSuInscripcion() {
        long id = inscripcionDe(jugador, "BORRADOR");

        InscripcionDetalle vista = inscripcionService.detalle(jugador, id);

        assertThat(vista.id()).isEqualTo(id);
        assertThat(vista.usuarioId()).isEqualTo(jugador);
        assertThat(vista.estado()).isEqualTo(EstadoInscripcion.BORRADOR);
    }

    // --- cancelar -----------------------------------------------------------

    @Test
    void cancelarUnBorradorQuedaGuardadoEnLaBase() {
        long id = inscripcionDe(jugador, "BORRADOR");

        inscripcionService.cancelar(jugador, id);
        entityManager.flush(); // sin flush el test no ve lo que la base rechaza al guardar

        assertThat(jdbc.queryForObject("SELECT estado FROM inscripcion WHERE id = ?", String.class, id)).isEqualTo("CANCELADA");
    }

    // --- confirmar ----------------------------------------------------------

    // PICA-539: con el borrador ya creado lo designan árbitro (la designación solo mira las activas) y no confirma
    @Test
    void unArbitroDesignadoConElBorradorYaCreadoNoConfirma() {
        long id = inscripcionDe(jugador, "BORRADOR");
        jdbc.update("INSERT INTO torneo_arbitro (torneo_id, usuario_id, estado) VALUES (?, ?, 'PENDIENTE')", torneo,
                jugador);

        assertError(() -> inscripcionService.confirmar(jugador, id, true), HttpStatus.FORBIDDEN,
                CodigoError.INSCRIPCION_NO_PERMITIDA_EN_TORNEO);
        assertThat(jdbc.queryForObject("SELECT estado FROM inscripcion WHERE id = ?", String.class, id))
                .isEqualTo("BORRADOR");
    }

    @Test
    void confirmarPasaElBorradorAPendienteDePagoYGuardaCuandoSeAceptoElReglamento() {
        long id = inscripcionDe(jugador, "BORRADOR");
        Instant antes = Instant.now();

        InscripcionDetalle confirmada = inscripcionService.confirmar(jugador, id, true);

        assertThat(confirmada.estado()).isEqualTo(EstadoInscripcion.PENDIENTE_PAGO);
        assertThat(confirmada.reglamentoAceptadoEn()).isAfterOrEqualTo(antes.minusSeconds(1));
        assertThat(inscripcionService.detalle(jugador, id).estado()).isEqualTo(EstadoInscripcion.PENDIENTE_PAGO);
    }

    @Test
    void lasPendientesDePagoNoOcupanCupo() {
        long id = inscripcionDe(jugador, "BORRADOR");
        jdbc.update("UPDATE torneo SET cupo_maximo = 2 WHERE id = ?", torneo);
        inscripcionDe(usuario("conf_cupo").getId(), "CONFIRMADA");
        inscripcionDe(usuario("pend_cupo").getId(), "PENDIENTE_PAGO");

        assertThat(inscripcionService.confirmar(jugador, id, true).estado()).isEqualTo(EstadoInscripcion.PENDIENTE_PAGO);
    }

    @Test
    void enUnTorneoGratisLaInscripcionQuedaConfirmadaSinPasarPorElPago() {
        long gratis = torneoIndividualGratis();
        long id = inscripcionEn(gratis, jugador, "BORRADOR");

        InscripcionDetalle confirmada = inscripcionService.confirmar(jugador, id, true);

        assertThat(confirmada.estado()).isEqualTo(EstadoInscripcion.CONFIRMADA);
        assertThat(confirmada.reglamentoAceptadoEn()).isNotNull();
    }

    @Test
    void siLaBaseDetectaLaDuplicadaDespuesDelChequeoEsUn409Duplicada() {
        long borrador = inscripcionDe(jugador, "BORRADOR");
        inscripcionDe(jugador, "PENDIENTE_PAGO");
        // otra confirmación concurrente ganó la carrera después de que este chequeo pasó
        doReturn(false).when(inscripcionRepository).existsByTorneoIdAndUsuarioIdAndEstadoIn(anyLong(), anyLong(), any());

        assertError(() -> inscripcionService.confirmar(jugador, borrador, true), HttpStatus.CONFLICT, CodigoError.INSCRIPCION_DUPLICADA);
    }

    // --- pagar --------------------------------------------------------------

    @Test
    void pagarConfirmaLaInscripcionYRegistraElCobroDelValorDelTorneo() {
        long id = inscripcionDe(jugador, "PENDIENTE_PAGO");

        InscripcionDetalle pagada = pagoInscripcionService.pagar(jugador, id);

        assertThat(pagada.estado()).isEqualTo(EstadoInscripcion.CONFIRMADA);
        assertThat(inscripcionService.detalle(jugador, id).estado()).isEqualTo(EstadoInscripcion.CONFIRMADA);
        Map<String, Object> cobro = jdbc.queryForMap("""
                SELECT m.tipo, m.estado, m.monto, b.usuario_id
                FROM movimiento m JOIN billetera b ON b.id = m.billetera_id
                WHERE m.inscripcion_id = ?
                """, id);
        assertThat(cobro).containsEntry("tipo", "INSCRIPCION").containsEntry("estado", "CONFIRMADO")
                .containsEntry("usuario_id", jugador);
        assertThat((BigDecimal) cobro.get("monto")).isEqualByComparingTo("1000");
    }

    @Test
    void losGastosAdministrativosSeCobranAparteEnOtroMovimiento() {
        jdbc.update("UPDATE torneo SET pct_gastos_administrativos = 10 WHERE id = ?", torneo);
        long id = inscripcionDe(jugador, "PENDIENTE_PAGO");

        pagoInscripcionService.pagar(jugador, id);

        assertThat(jdbc.queryForList("SELECT tipo, monto FROM movimiento WHERE inscripcion_id = ? ORDER BY id", id))
                .extracting(m -> m.get("tipo") + " " + ((BigDecimal) m.get("monto")).stripTrailingZeros().toPlainString())
                .containsExactly("INSCRIPCION 1000", "COMISION 100");
        // reintentar no cobra de nuevo ninguno de los dos
        pagoInscripcionService.pagar(jugador, id);
        assertThat(movimientosDe(id)).isEqualTo(2);
    }

    @Test
    void soloElParticipantePagaSuInscripcion() {
        long id = inscripcionDe(jugador, "PENDIENTE_PAGO");

        assertError(() -> pagoInscripcionService.pagar(organizador, id), HttpStatus.NOT_FOUND, CodigoError.INSCRIPCION_NO_ENCONTRADA);
        assertError(() -> pagoInscripcionService.pagar(usuario("otro_pago").getId(), id), HttpStatus.NOT_FOUND, CodigoError.INSCRIPCION_NO_ENCONTRADA);
        assertError(() -> pagoInscripcionService.pagar(jugador, 999_999L), HttpStatus.NOT_FOUND, CodigoError.INSCRIPCION_NO_ENCONTRADA);
        assertThat(movimientosDe(id)).isZero();
    }

    @Test
    void alPagarElTorneoTieneQueSeguirConLaInscripcionAbierta() {
        long id = inscripcionDe(jugador, "PENDIENTE_PAGO");
        jdbc.update("UPDATE torneo SET estado = 'INSCRIPCION_CERRADA' WHERE id = ?", torneo);

        assertError(() -> pagoInscripcionService.pagar(jugador, id), HttpStatus.CONFLICT, CodigoError.INSCRIPCION_NO_ABIERTA);
        assertThat(movimientosDe(id)).isZero();
        assertThat(inscripcionService.detalle(jugador, id).estado()).isEqualTo(EstadoInscripcion.PENDIENTE_PAGO);
    }

    @Test
    void unUsuarioBloqueadoDespuesDeConfirmarNoPagaNiSeLeCobra() {
        Usuario bloqueado = usuario("bloq_pago");
        long id = inscripcionDe(bloqueado.getId(), "PENDIENTE_PAGO");
        bloqueoService.bloquear(bloqueado, "Mala conducta", Instant.now().plus(5, ChronoUnit.DAYS));

        assertError(() -> pagoInscripcionService.pagar(bloqueado.getId(), id), HttpStatus.FORBIDDEN, CodigoError.USUARIO_BLOQUEADO);
        assertThat(movimientosDe(id)).isZero();
    }

    @Test
    void conElCupoCompletoElPagoSeRechazaAntesDeCobrar() {
        long id = inscripcionDe(jugador, "PENDIENTE_PAGO");
        llenarElCupo(2);

        assertError(() -> pagoInscripcionService.pagar(jugador, id), HttpStatus.CONFLICT, CodigoError.CUPO_COMPLETO);

        verify(cobroService, never()).cobrar(any());
        assertThat(movimientosDe(id)).isZero();
        assertThat(inscripcionService.detalle(jugador, id).estado()).isEqualTo(EstadoInscripcion.PENDIENTE_PAGO);
    }

    // --- resumen de pago ----------------------------------------------------

    @Test
    void elResumenMuestraElTorneoElParticipanteElMontoLaMonedaElCupoQueQuedaYElCierre() {
        long id = inscripcionDe(jugador, "PENDIENTE_PAGO");
        inscripcionDe(usuario("conf1_res").getId(), "CONFIRMADA");
        inscripcionDe(usuario("conf2_res").getId(), "CONFIRMADA");
        inscripcionDe(usuario("pend_res").getId(), "PENDIENTE_PAGO");

        ResumenPago resumen = pagoInscripcionService.resumenPago(jugador, id);

        assertThat(resumen.inscripcionId()).isEqualTo(id);
        assertThat(resumen.torneo().id()).isEqualTo(torneo);
        assertThat(resumen.torneo().nombre()).isEqualTo("Torneo");
        assertThat(resumen.participante().id()).isEqualTo(jugador);
        assertThat(resumen.participante().username()).isEqualTo("jug_insc");
        assertThat(resumen.participante().nombres()).isEqualTo("jug_insc");
        assertThat(resumen.monto()).isEqualByComparingTo("1000");
        assertThat(resumen.moneda()).isEqualTo("ARS");
        assertThat(resumen.cupoMaximo()).isEqualTo(8);
        assertThat(resumen.cupoDisponible()).isEqualTo(6);
        assertThat(resumen.cierreInscripcionEn()).isAfter(Instant.now());
    }

    // --- reabrir ------------------------------------------------------------

    @Test
    void reabrirVuelveUnaPendienteDePagoAEnBorradorSinReglamentoAceptadoYLoGuardaEnLaBase() {
        long id = inscripcionDe(jugador, "PENDIENTE_PAGO");

        InscripcionDetalle reabierta = inscripcionService.reabrir(jugador, id);

        assertThat(reabierta.id()).isEqualTo(id);
        assertThat(reabierta.estado()).isEqualTo(EstadoInscripcion.BORRADOR);
        assertThat(reabierta.reglamentoAceptadoEn()).isNull();
        Map<String, Object> guardada = jdbc.queryForMap("SELECT estado, reglamento_aceptado_en FROM inscripcion WHERE id = ?", id);
        assertThat(guardada).containsEntry("estado", "BORRADOR").containsEntry("reglamento_aceptado_en", null);
    }

    // --- reglas de la base --------------------------------------------------

    @Test
    void fueraDeBorradorLaBaseExigeElReglamentoAceptado() {
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO inscripcion (torneo_id, usuario_id, estado) VALUES (?, ?, 'PENDIENTE_PAGO')", torneo, jugador))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_inscripcion_reglamento");
    }

    @Test
    void laBaseNoAceptaDosInscripcionesActivasDelMismoUsuario() {
        inscripcionDe(jugador, "PENDIENTE_PAGO");

        assertThatThrownBy(() -> inscripcionDe(jugador, "CONFIRMADA"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("uq_inscripcion_activa_torneo_usuario");
    }

    // --- escenario ----------------------------------------------------------

    /** El inscripcionId que el 409 INSCRIPCION_DUPLICADA agrega al ProblemDetail para no parsear el detail. */
    private Object inscripcionIdDelError(ThrowingCallable accion) {
        ApiException error = catchThrowableOfType(ApiException.class, accion);
        assertThat(error).isNotNull();
        assertThat(error.getCodigo()).isEqualTo(CodigoError.INSCRIPCION_DUPLICADA);
        return error.getPropiedades().get("inscripcionId");
    }

    private void assertError(ThrowingCallable accion, HttpStatus status, CodigoError codigo) {
        ApiException error = catchThrowableOfType(ApiException.class, accion);
        assertThat(error).isNotNull();
        assertThat(error.getStatus()).isEqualTo(status);
        assertThat(error.getCodigo()).isEqualTo(codigo);
    }

    private long inscripcionDe(long usuario, String estado) {
        return inscripcionEn(torneo, usuario, estado);
    }

    private void llenarElCupo(int lugares) {
        jdbc.update("UPDATE torneo SET cupo_maximo = ? WHERE id = ?", lugares, torneo);
        for (int i = 0; i < lugares; i++) {
            inscripcionDe(usuario("lleno_" + i).getId(), "CONFIRMADA");
        }
    }

    private long inscripcionEn(long torneoId, long usuario, String estado) {
        return jdbc.queryForObject("""
                INSERT INTO inscripcion (torneo_id, usuario_id, estado, reglamento_aceptado_en)
                VALUES (?, ?, ?, CASE WHEN ? = 'BORRADOR' THEN NULL ELSE now() END)
                RETURNING id
                """, Long.class, torneoId, usuario, estado, estado);
    }

    private int movimientosDe(long inscripcionId) {
        return jdbc.queryForObject("SELECT count(*) FROM movimiento WHERE inscripcion_id = ?", Integer.class, inscripcionId);
    }

    private long torneoIndividualGratis() {
        long gratis = torneoIndividual("INSCRIPCION_ABIERTA", "now() + interval '1 day'");
        jdbc.update("UPDATE torneo SET valor_inscripcion = 0 WHERE id = ?", gratis);
        return gratis;
    }

    private long torneoIndividual(String estado, String cierre) {
        return jdbc.queryForObject("""
                INSERT INTO torneo (organizador_id, nombre, reglamento_url, disciplina, formato, modalidad,
                                    tipo_participante, cupo_maximo, cupo_minimo, valor_inscripcion,
                                    pct_pozo_competidores, pct_premio_rifa, cierre_inscripcion_en, fecha_inicio, estado)
                VALUES (?, 'Torneo', 'https://r', 'Ajedrez', 'ELIMINACION_DIRECTA', 'ONLINE', 'INDIVIDUAL', 8, 2,
                        1000, 50, 10, %s, now() + interval '7 days', ?)
                RETURNING id
                """.formatted(cierre), Long.class, organizador, estado);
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
