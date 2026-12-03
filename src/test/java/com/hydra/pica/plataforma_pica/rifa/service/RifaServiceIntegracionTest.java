package com.hydra.pica.plataforma_pica.rifa.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;
import static org.assertj.core.groups.Tuple.tuple;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

import com.hydra.pica.plataforma_pica.TestcontainersConfiguration;
import com.hydra.pica.plataforma_pica.common.error.ApiException;
import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import com.hydra.pica.plataforma_pica.rifa.domain.EstadoRifa;
import com.hydra.pica.plataforma_pica.rifa.domain.Rifa;
import com.hydra.pica.plataforma_pica.rifa.dto.PremioRifaDetalle;
import com.hydra.pica.plataforma_pica.rifa.dto.PremioRifaRequest;
import com.hydra.pica.plataforma_pica.rifa.dto.RifaDetalle;
import com.hydra.pica.plataforma_pica.rifa.dto.RifaRequest;
import com.hydra.pica.plataforma_pica.rifa.dto.RifaResumen;
import com.hydra.pica.plataforma_pica.rifa.repository.RifaRepository;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;
import com.hydra.pica.plataforma_pica.torneo.repository.TorneoRepository;
import com.hydra.pica.plataforma_pica.user.domain.EstadoGeneral;
import com.hydra.pica.plataforma_pica.user.domain.EstadoUsuario;
import com.hydra.pica.plataforma_pica.user.domain.Persona;
import com.hydra.pica.plataforma_pica.user.domain.Usuario;
import com.hydra.pica.plataforma_pica.user.repository.PersonaRepository;
import com.hydra.pica.plataforma_pica.user.repository.UsuarioRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

/**
 * Alta, modificación, premios y listado de rifas sin torneo (PICA-226) y con torneo (PICA-218) contra Postgres,
 * con V10: una rifa en BORRADOR se guarda sin ventana ni términos, y fuera de BORRADOR la base los exige. Las
 * reglas que se deciden en Java están en {@link RifaServiceTest}. Cada test hace rollback al terminar.
 */
@SpringBootTest
@ActiveProfiles("dev")
@Import(TestcontainersConfiguration.class)
@Transactional
class RifaServiceIntegracionTest {

    private static final Instant MANIANA = Instant.now().plus(1, ChronoUnit.DAYS);
    private static final Instant EN_UNA_SEMANA = Instant.now().plus(7, ChronoUnit.DAYS);
    private static final Instant SORTEO = EN_UNA_SEMANA.plus(1, ChronoUnit.DAYS);

    @Autowired private RifaService rifaService;
    @Autowired private VentaRifaService ventaRifaService;
    @Autowired private RifaRepository rifaRepository;
    @Autowired private UsuarioRepository usuarioRepository;
    @Autowired private PersonaRepository personaRepository;
    @Autowired private TorneoRepository torneoRepository;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private EntityManager entityManager;

    private Long organizador;
    private Long otro;

    @BeforeEach
    void usuarios() {
        organizador = usuario("org_rifa").getId();
        otro = usuario("otro_rifa").getId();
    }

    // --- alta ---------------------------------------------------------------

    @Test
    void creaEnBorradorSinPremios() {
        RifaDetalle rifa = rifaService.crear(organizador, request(1, 100, MANIANA, EN_UNA_SEMANA));

        assertThat(rifa.id()).isNotNull();
        assertThat(rifa.estado()).isEqualTo(EstadoRifa.BORRADOR);
        assertThat(rifa.moneda()).isEqualTo("ARS");
        assertThat(rifa.terminosAceptadosEn()).isNull();
        assertThat(rifa.creadoEn()).isNotNull();
        assertThat(rifa.premios()).isEmpty();
    }

    // --- modificación -------------------------------------------------------

    @Test
    void modificarCambiaLosDatosGeneralesSinTocarLosPremios() {
        RifaDetalle creada = rifaService.crear(organizador, request(1, 100, null, null));
        rifaService.reemplazarPremios(organizador, creada.id(), List.of(premio("60", "Primero"), premio("40", null)));

        RifaDetalle modificada = rifaService.modificar(organizador, creada.id(), new RifaRequest(
                "Rifa nueva", "  Con descripción  ", 0, 49, new BigDecimal("1000"), MANIANA, EN_UNA_SEMANA, null,
                null, null));

        assertThat(modificada.titulo()).isEqualTo("Rifa nueva");
        assertThat(modificada.descripcion()).isEqualTo("Con descripción");
        assertThat(modificada.numeroDesde()).isZero();
        assertThat(modificada.numeroHasta()).isEqualTo(49);
        assertThat(modificada.ventaHasta()).isEqualTo(EN_UNA_SEMANA);
        assertThat(modificada.premios()).extracting(PremioRifaDetalle::puesto, PremioRifaDetalle::descripcion)
                .containsExactly(tuple(1, "Primero"), tuple(2, null));
    }

    @Test
    void laRifaDeOtroNoSeEncuentra() {
        RifaDetalle ajena = rifaService.crear(otro, request(1, 10, null, null));

        assertThatThrownBy(() -> rifaService.modificar(organizador, ajena.id(), request(1, 10, null, null)))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.RIFA_NO_ENCONTRADA);
                });
        assertThatThrownBy(() -> rifaService.reemplazarPremios(organizador, ajena.id(), List.of()))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getCodigo()).isEqualTo(CodigoError.RIFA_NO_ENCONTRADA));
        assertThatThrownBy(() -> rifaService.detalle(organizador, ajena.id()))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getCodigo()).isEqualTo(CodigoError.RIFA_NO_ENCONTRADA));
    }

    // --- premios ------------------------------------------------------------

    @Test
    void reemplazarPremiosPisaLosAnterioresYVacioLosBorra() {
        RifaDetalle creada = rifaService.crear(organizador, request(1, 100, null, null));
        rifaService.reemplazarPremios(organizador, creada.id(),
                List.of(premio("50", "Primero"), premio("30", "Segundo"), premio("20", "Tercero")));

        RifaDetalle uno = rifaService.reemplazarPremios(organizador, creada.id(), List.of(premio("100", "Único")));
        assertThat(uno.premios()).extracting(PremioRifaDetalle::puesto, PremioRifaDetalle::descripcion)
                .containsExactly(tuple(1, "Único"));

        RifaDetalle ninguno = rifaService.reemplazarPremios(organizador, creada.id(), List.of());
        assertThat(ninguno.premios()).isEmpty();
        assertThat(rifaService.detalle(organizador, creada.id()).premios()).isEmpty();
    }

    // --- fecha del sorteo y publicación (PICA-219) ---------------------------

    @Test
    void publicaUnaRifaCompletaYQuedaEnVenta() {
        Long id = rifaLista(premio("60", null), premio("40", null));

        RifaDetalle publicada = rifaService.publicar(organizador, id);

        assertThat(publicada.estado()).isEqualTo(EstadoRifa.EN_VENTA);
        assertThat(publicada.terminosAceptadosEn()).isNotNull();
        assertThat(publicada.loteriaDeclaradaEn()).isNotNull();
        // Postgres guarda microsegundos
        assertThat(publicada.fechaSorteo()).isCloseTo(SORTEO, within(1, ChronoUnit.MILLIS));
        assertThat(publicada.premios()).hasSize(2);
        // los gastos administrativos vigentes (V26) quedan fijos en la rifa (PICA-222)
        assertThat(rifaRepository.findById(id).orElseThrow().getPctGastosAdministrativos()).isEqualByComparingTo("10");
    }

    // --- volver a borrador y eliminar (PICA-287) -------------------------------------------------------

    @Test
    void conAlguienPagandoNoVuelveABorradorPeroConLaReservaVencidaSi() {
        Long id = rifaLista(premio("100", null));
        rifaService.publicar(organizador, id);
        abrirLaVenta(id);
        ventaRifaService.reservar(otro, id, List.of(5));

        assertThatThrownBy(() -> rifaService.volverABorrador(organizador, id)).isInstanceOfSatisfying(
                ApiException.class, e -> assertThat(e.getCodigo()).isEqualTo(CodigoError.RIFA_CON_RESERVAS));

        jdbc.update("UPDATE numero SET creado_en = now() - interval '11 minutes' WHERE rifa_id = ?", id);
        entityManager.clear();
        assertThat(rifaService.volverABorrador(organizador, id).estado()).isEqualTo(EstadoRifa.BORRADOR);
        // la reserva vencida se borró
        assertThat(jdbc.queryForObject("SELECT count(*) FROM numero WHERE rifa_id = ?", Integer.class, id)).isZero();
    }

    @Test
    void unBorradorSeEliminaYDejaDeAparecer() {
        RifaDetalle borrador = rifaService.crear(organizador, request(1, 10, null, null));

        rifaService.eliminar(organizador, borrador.id());

        assertThat(rifaService.listarMias(organizador, PageRequest.of(0, 20)).getContent()).isEmpty();
        assertThatThrownBy(() -> rifaService.detalle(organizador, borrador.id())).isInstanceOfSatisfying(
                ApiException.class, e -> assertThat(e.getCodigo()).isEqualTo(CodigoError.RIFA_NO_ENCONTRADA));
    }

    // --- con torneo (HU-401) -------------------------------------------------

    @Test
    void unTorneoPuedeTenerVariasRifas() {
        Long torneo = torneo(organizador, null, null);
        RifaDetalle primera = rifaService.crear(organizador, conTorneo(null, null, null, torneo, 0));
        RifaDetalle segunda = rifaService.crear(organizador, conTorneo(null, null, null, torneo, 0));
        RifaDetalle tercera = rifaService.crear(organizador, request(1, 10, null, null));

        assertThat(rifaService.modificar(organizador, tercera.id(), conTorneo(null, null, null, torneo, 0)).torneoId())
                .isEqualTo(torneo);
        assertThat(rifaRepository.findByTorneoIdAndEliminadoEnIsNull(torneo)).extracting(Rifa::getId)
                .containsExactlyInAnyOrder(primera.id(), segunda.id(), tercera.id());
    }

    @Test
    void reemplazarLosPremiosDevuelveElTorneoAunqueSeLimpieLaSesion() {
        Long torneo = torneo(organizador, null, null);
        RifaDetalle creada = rifaService.crear(organizador, conTorneo(null, null, null, torneo, 20));
        // como en un pedido nuevo: la rifa y el torneo se vuelven a leer de la base
        entityManager.clear();

        RifaDetalle rifa = rifaService.reemplazarPremios(organizador, creada.id(), List.of(premio("80", null)));

        assertThat(rifa.torneoNombre()).isEqualTo("Copa de prueba");
    }

    @Test
    void laBaseNoAceptaDestinarATorneoSinTorneo() {
        RifaDetalle rifa = rifaService.crear(organizador, request(1, 10, null, null));

        assertThatThrownBy(() -> jdbc.update("UPDATE rifa SET pct_destinado_torneo = 10 WHERE id = ?", rifa.id()))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_rifa_pct_destinado_torneo");
    }

    // --- listado ------------------------------------------------------------

    @Test
    void misRifasTraeSoloLasPropiasNoEliminadasLaMasNuevaPrimero() {
        RifaDetalle vieja = rifaService.crear(organizador, request(1, 10, null, null));
        RifaDetalle nueva = rifaService.crear(organizador, request(1, 10, null, null));
        RifaDetalle eliminada = rifaService.crear(organizador, request(1, 10, null, null));
        rifaService.crear(otro, request(1, 10, null, null));
        Rifa baja = rifaRepository.findById(eliminada.id()).orElseThrow();
        baja.setEliminadoEn(Instant.now());
        rifaRepository.saveAndFlush(baja);

        Page<RifaResumen> pagina = rifaService.listarMias(organizador, PageRequest.of(0, 20));

        assertThat(pagina.getContent()).extracting(RifaResumen::id).containsExactly(nueva.id(), vieja.id());
    }

    // --- V10 ----------------------------------------------------------------

    @Test
    void fueraDeBorradorLaBaseExigeVentanaYTerminos() {
        RifaDetalle rifa = rifaService.crear(organizador, request(1, 10, null, null));

        assertThatThrownBy(() -> jdbc.update("UPDATE rifa SET estado = 'EN_VENTA' WHERE id = ?", rifa.id()))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_rifa_completa_fuera_de_borrador");
    }

    @Test
    void fueraDeBorradorLaBaseExigeLoteriaYFechaDeSorteo() {
        RifaDetalle rifa = rifaService.crear(organizador, request(1, 10, MANIANA, EN_UNA_SEMANA));

        // con ventana y términos alcanzaba en V10; V17 pide también la lotería y el sorteo
        assertThatThrownBy(() -> jdbc.update(
                "UPDATE rifa SET estado = 'EN_VENTA', terminos_aceptados_en = now() WHERE id = ?", rifa.id()))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_rifa_completa_fuera_de_borrador");
    }

    @Test
    void laBaseNoAceptaUnSorteoAntesDelFinDeLaVenta() {
        RifaDetalle rifa = rifaService.crear(organizador, request(1, 10, MANIANA, EN_UNA_SEMANA));

        assertThatThrownBy(() -> jdbc.update("UPDATE rifa SET sorteada_en = venta_hasta WHERE id = ?", rifa.id()))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_rifa_sorteo_despues_de_la_venta");
    }

    // --- ayudas -------------------------------------------------------------

    private static RifaRequest requestConSorteo(Instant ventaDesde, Instant ventaHasta, Instant fechaSorteo) {
        return conTorneo(ventaDesde, ventaHasta, fechaSorteo, null, 0);
    }

    private static RifaRequest conTorneo(Instant ventaDesde, Instant ventaHasta, Instant fechaSorteo, Long torneoId,
            int pctDestinadoTorneo) {
        return new RifaRequest("Rifa de prueba", null, 1, 100, new BigDecimal("500"), ventaDesde, ventaHasta,
                fechaSorteo, torneoId, BigDecimal.valueOf(pctDestinadoTorneo));
    }

    /**
     * Un torneo en BORRADOR con las fechas que se le pasen: a la rifa solo le importan {@code publicadoEn} y
     * {@code fechaInicio}, y en BORRADOR la base no exige el resto.
     */
    private Long torneo(Long organizadorId, Instant publicadoEn, Instant fechaInicio) {
        Torneo torneo = new Torneo();
        torneo.setOrganizador(usuarioRepository.getReferenceById(organizadorId));
        torneo.setNombre("Copa de prueba");
        torneo.setDisciplina("Paddle");
        torneo.setPublicadoEn(publicadoEn);
        torneo.setFechaInicio(fechaInicio);
        return torneoRepository.saveAndFlush(torneo).getId();
    }

    /** La venta de una rifa publicada, abierta desde hace una hora, para poder comprar. */
    private void abrirLaVenta(Long id) {
        jdbc.update("UPDATE rifa SET venta_desde = now() - interval '1 hour' WHERE id = ?", id);
        entityManager.clear();
    }

    /** Una rifa con ventana y sorteo cargados, lista para publicar si los premios suman 100. */
    private Long rifaLista(PremioRifaRequest... premios) {
        RifaDetalle creada = rifaService.crear(organizador, requestConSorteo(MANIANA, EN_UNA_SEMANA, SORTEO));
        rifaService.reemplazarPremios(organizador, creada.id(), List.of(premios));
        return creada.id();
    }

    private static RifaRequest request(int desde, int hasta, Instant ventaDesde, Instant ventaHasta) {
        return new RifaRequest("Rifa de prueba", null, desde, hasta, new BigDecimal("500"), ventaDesde, ventaHasta, null,
                null, null);
    }

    private static PremioRifaRequest premio(String pct, String descripcion) {
        return new PremioRifaRequest(new BigDecimal(pct), descripcion);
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
