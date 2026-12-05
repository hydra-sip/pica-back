package com.hydra.pica.plataforma_pica.rifa.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;

import com.hydra.pica.plataforma_pica.TestcontainersConfiguration;
import com.hydra.pica.plataforma_pica.rifa.domain.EstadoNumero;
import com.hydra.pica.plataforma_pica.rifa.dto.FiltroVentasRifa;
import com.hydra.pica.plataforma_pica.rifa.dto.PremioRifaRequest;
import com.hydra.pica.plataforma_pica.rifa.dto.RifaDetalle;
import com.hydra.pica.plataforma_pica.rifa.dto.RifaRequest;
import com.hydra.pica.plataforma_pica.rifa.dto.VentaRifa;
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
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

/**
 * La consulta de las ventas de rifas contra Postgres: lo que depende de la base (qué números entran, los filtros en SQL
 * y el orden). El armado de los archivos y las reglas del servicio tienen sus tests unitarios. Dos organizadores con
 * una rifa cada uno y dos compradores; cada test hace rollback al terminar.
 */
@SpringBootTest
@ActiveProfiles("dev")
@Import(TestcontainersConfiguration.class)
@Transactional
class VentasRifaIntegracionTest {

    private static final Instant MANIANA = Instant.now().plus(1, ChronoUnit.DAYS);
    private static final Instant EN_UNA_SEMANA = Instant.now().plus(7, ChronoUnit.DAYS);
    private static final Instant SORTEO = EN_UNA_SEMANA.plus(1, ChronoUnit.DAYS);

    @Autowired private VentasRifaService ventasRifaService;
    @Autowired private VentaRifaService ventaRifaService;
    @Autowired private RifaService rifaService;
    @Autowired private UsuarioRepository usuarioRepository;
    @Autowired private PersonaRepository personaRepository;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private EntityManager entityManager;

    private Long organizadorClub;
    private Long organizadorBarrio;
    private Long juan;
    private Long maria;
    private Long rifaClub;
    private Long rifaBarrio;

    @BeforeEach
    void escenario() {
        organizadorClub = usuario("org_ventas_club", "Ramón", "Ventaclub", null).getId();
        organizadorBarrio = usuario("org_ventas_barrio", "Lucía", "Ventabarrio", null).getId();
        juan = usuario("juan_ventas", "Juan", "Pérez Ventas", "39876501").getId();
        maria = usuario("maria_ventas", "María", "Gómez Ventas", null).getId();
        rifaClub = enVentaAbierta(organizadorClub, "Rifa ventastest del club");
        rifaBarrio = enVentaAbierta(organizadorBarrio, "Rifa ventastest del barrio");

        comprar(juan, rifaClub, List.of(7, 3));
        comprar(maria, rifaClub, List.of(15));
        comprar(maria, rifaBarrio, List.of(1));
        ventaRifaService.reservar(juan, rifaBarrio, List.of(2));
        entityManager.flush();
        entityManager.clear();
    }

    @Test
    void sinFiltrosTraeLosVendidosDeTodasLasRifasYNoLasReservas() {
        List<VentaRifa> ventas = ventasRifaService.todas(filtro("ventastest", null, null, null, null, null));

        assertThat(ventas).extracting(VentaRifa::rifaId, VentaRifa::numero)
                .containsExactlyInAnyOrder(
                        tuple(rifaClub, 3),
                        tuple(rifaClub, 7),
                        tuple(rifaClub, 15),
                        tuple(rifaBarrio, 1));
        VentaRifa siete = ventas.stream().filter(v -> v.numero() == 7).findFirst().orElseThrow();
        assertThat(siete.compradorNombre()).isEqualTo("Juan Pérez Ventas");
        assertThat(siete.compradorUsername()).isEqualTo("juan_ventas");
        assertThat(siete.compradorDocumento()).isEqualTo("DNI 39876501");
        assertThat(siete.organizadorUsername()).isEqualTo("org_ventas_club");
        assertThat(siete.precio()).isEqualByComparingTo("500");
        assertThat(siete.estado()).isEqualTo(EstadoNumero.VENDIDO);
    }

    @Test
    void filtraPorRifaOrganizadorYCompradorSinTildesOPorDni() {
        assertThat(ventasRifaService.todas(filtro("ventastest barrio", null, null, null, null, null)))
                .extracting(VentaRifa::rifaId).containsOnly(rifaBarrio);
        assertThat(ventasRifaService.todas(filtro(null, "ramon ventaclub", null, null, null, null)))
                .extracting(VentaRifa::numero).containsExactlyInAnyOrder(3, 7, 15);
        assertThat(ventasRifaService.todas(filtro("ventastest", null, "MARIA gomez", null, null, null)))
                .extracting(VentaRifa::numero).containsExactlyInAnyOrder(15, 1);
        assertThat(ventasRifaService.todas(filtro("ventastest", null, "3987650", null, null, null)))
                .extracting(VentaRifa::compradorUsername).containsOnly("juan_ventas");
        // el reporte del organizador filtra por el id de su rifa
        assertThat(ventasRifaService.todas(FiltroVentasRifa.deLaRifa(rifaBarrio)))
                .extracting(VentaRifa::numero).containsExactly(1);
    }

    @Test
    void filtraPorEstadoYPorDiaDeCompra() {
        jdbc.update("UPDATE numero SET estado = 'REINTEGRADO' WHERE rifa_id = ? AND estado = 'VENDIDO'", rifaBarrio);
        jdbc.update("UPDATE ticket SET creado_en = '2026-11-10T15:00:00Z' WHERE rifa_id = ? AND comprador_id = ?",
                rifaClub, maria);
        entityManager.clear();

        assertThat(ventasRifaService.todas(filtro("ventastest", null, null, EstadoNumero.REINTEGRADO, null, null)))
                .extracting(VentaRifa::numero).containsExactly(1);
        // el 10/11 a las 12 en Argentina entra en el día 10 y en ningún otro
        assertThat(ventasRifaService.todas(filtro("ventastest", null, null, null, LocalDate.of(2026, 11, 10),
                LocalDate.of(2026, 11, 10)))).extracting(VentaRifa::numero).containsExactly(15);
        assertThat(ventasRifaService.todas(filtro("ventastest", null, null, null, LocalDate.of(2026, 11, 11), null)))
                .extracting(VentaRifa::numero).doesNotContain(15);
    }

    @Test
    void elListadoPaginaDelMasNuevoAlMasViejo() {
        jdbc.update("UPDATE ticket SET creado_en = now() - interval '1 day' WHERE rifa_id = ? AND comprador_id = ?",
                rifaClub, juan);
        entityManager.clear();

        Page<VentaRifa> pagina = ventasRifaService.listar(filtro("ventastest club", null, null, null, null, null),
                PageRequest.of(0, 2));

        assertThat(pagina.getTotalElements()).isEqualTo(3);
        assertThat(pagina.getContent()).extracting(VentaRifa::numero).containsExactly(15, 3);
    }

    // --- ayudas -------------------------------------------------------------------------------------

    private static FiltroVentasRifa filtro(String rifa, String organizador, String comprador, EstadoNumero estado,
            LocalDate desde, LocalDate hasta) {
        return new FiltroVentasRifa(null, rifa, organizador, comprador, estado, desde, hasta);
    }

    private void comprar(Long comprador, Long rifa, List<Integer> numeros) {
        ventaRifaService.reservar(comprador, rifa, numeros);
        ventaRifaService.comprar(comprador, rifa, numeros, "compra-" + comprador + "-" + numeros);
    }

    /** Una rifa del 1 al 100 a $500, publicada y con la venta abierta desde hace una hora. */
    private Long enVentaAbierta(Long organizador, String titulo) {
        RifaDetalle creada = rifaService.crear(organizador, new RifaRequest(titulo, null, 1, 100,
                new BigDecimal("500"), MANIANA, EN_UNA_SEMANA, SORTEO, null, null));
        rifaService.reemplazarPremios(organizador, creada.id(), List.of(new PremioRifaRequest(new BigDecimal("100"), null)));
        rifaService.publicar(organizador, creada.id());
        jdbc.update("UPDATE rifa SET venta_desde = now() - interval '1 hour' WHERE id = ?", creada.id());
        entityManager.clear();
        return creada.id();
    }

    private Usuario usuario(String username, String nombres, String apellidos, String dni) {
        Persona persona = new Persona();
        persona.setNombres(nombres);
        persona.setApellidos(apellidos);
        if (dni != null) {
            persona.setTipoDoc("DNI");
            persona.setNroDoc(dni);
        }
        persona.setEstado(EstadoGeneral.ACTIVO);
        persona = personaRepository.save(persona);

        Usuario usuario = new Usuario();
        usuario.setUsername(username);
        usuario.setEmail(username + "@example.com");
        usuario.setEstado(EstadoUsuario.ACTIVO);
        usuario.setEmailVerificado(true);
        usuario.setPersona(persona);
        return usuarioRepository.save(usuario);
    }
}
