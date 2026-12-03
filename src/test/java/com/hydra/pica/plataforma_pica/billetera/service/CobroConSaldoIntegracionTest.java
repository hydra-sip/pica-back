package com.hydra.pica.plataforma_pica.billetera.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

import jakarta.persistence.EntityManager;

import com.hydra.pica.plataforma_pica.common.config.RelojConfig;
import com.hydra.pica.plataforma_pica.TestcontainersConfiguration;
import com.hydra.pica.plataforma_pica.billetera.domain.Billetera;
import com.hydra.pica.plataforma_pica.billetera.domain.EstadoMovimiento;
import com.hydra.pica.plataforma_pica.billetera.domain.Movimiento;
import com.hydra.pica.plataforma_pica.billetera.domain.TipoMovimiento;
import com.hydra.pica.plataforma_pica.billetera.repository.BilleteraRepository;
import com.hydra.pica.plataforma_pica.billetera.repository.MovimientoRepository;
import com.hydra.pica.plataforma_pica.common.config.JpaAuditingConfig;
import com.hydra.pica.plataforma_pica.common.security.SecurityContextCurrentUserProvider;
import com.hydra.pica.plataforma_pica.control.service.AuditoriaService;
import com.hydra.pica.plataforma_pica.inscripcion.domain.Inscripcion;
import com.hydra.pica.plataforma_pica.inscripcion.repository.InscripcionRepository;
import com.hydra.pica.plataforma_pica.torneo.domain.Modalidad;
import com.hydra.pica.plataforma_pica.torneo.domain.TipoParticipante;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;
import com.hydra.pica.plataforma_pica.torneo.repository.TorneoRepository;
import com.hydra.pica.plataforma_pica.user.domain.EstadoGeneral;
import com.hydra.pica.plataforma_pica.user.domain.EstadoUsuario;
import com.hydra.pica.plataforma_pica.user.domain.Persona;
import com.hydra.pica.plataforma_pica.user.domain.Usuario;
import com.hydra.pica.plataforma_pica.user.repository.PersonaRepository;
import com.hydra.pica.plataforma_pica.user.repository.UsuarioRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;

/**
 * HU-603: el cobro con el saldo de la billetera, contra Postgres: el pago entra a la custodia de su torneo. Cada test
 * hace rollback; las reglas están en {@link CobroConSaldoTest} y la concurrencia en
 * {@link CobroConSaldoConcurrenteIntegracionTest}.
 */
@DataJpaTest(properties = "app.cobro.modo=saldo")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({
        RelojConfig.class,
        CobroConSaldo.class,
        CustodiaService.class,
        AuditoriaService.class,
        JpaAuditingConfig.class,
        SecurityContextCurrentUserProvider.class,
        TestcontainersConfiguration.class
})
class CobroConSaldoIntegracionTest {

    private static final BigDecimal MIL = new BigDecimal("1000.00");

    @Autowired private CobroService cobroService;
    @Autowired private EntityManager entityManager;
    @Autowired private PersonaRepository personaRepository;
    @Autowired private UsuarioRepository usuarioRepository;
    @Autowired private TorneoRepository torneoRepository;
    @Autowired private InscripcionRepository inscripcionRepository;
    @Autowired private BilleteraRepository billeteraRepository;
    @Autowired private MovimientoRepository movimientoRepository;

    private Usuario jugador;
    private Torneo torneo;
    private Inscripcion inscripcion;

    @BeforeEach
    void datos() {
        Usuario organizador = usuario("organizador");
        jugador = usuario("jugador");
        torneo = torneoRepository.save(torneo(organizador));
        inscripcion = new Inscripcion();
        inscripcion.setTorneo(torneo);
        inscripcion.setUsuario(jugador);
        inscripcion.setReglamentoAceptadoEn(Instant.now());
        inscripcion = inscripcionRepository.save(inscripcion);
    }

    @Test
    void descuentaDelDisponibleYLoPasaAlRetenidoConUnMovimientoConfirmado() {
        billeteraCon("1500.00");

        Movimiento movimiento = cobroService.cobrar(pagoDeInscripcion("inscripcion-1", MIL));
        entityManager.flush();
        entityManager.clear();

        Movimiento leido = movimientoRepository.findById(movimiento.getId()).orElseThrow();
        assertThat(leido.getEstado()).isEqualTo(EstadoMovimiento.CONFIRMADO);
        assertThat(leido.getTipo()).isEqualTo(TipoMovimiento.INSCRIPCION);
        assertThat(leido.getMonto()).isEqualByComparingTo(MIL);
        assertThat(leido.getSaldoResultante()).isEqualByComparingTo("500.00");
        assertThat(leido.getReferenciaExterna()).isEqualTo("pago-inscripcion-1");
        assertThat(leido.getInscripcion().getId()).isEqualTo(inscripcion.getId());
        assertThat(leido.getTorneo().getId()).isEqualTo(torneo.getId());
        // sin rifa, el pago entra a la custodia del torneo
        assertThat(leido.getCustodia().getTorneo().getId()).isEqualTo(torneo.getId());

        Billetera billetera = billeteraRepository.findByUsuarioId(jugador.getId()).orElseThrow();
        assertThat(billetera.getSaldoDisponible()).isEqualByComparingTo("500.00");
        assertThat(billetera.getSaldoRetenido()).isEqualByComparingTo(MIL);
    }

    private Billetera billeteraCon(String disponible) {
        Billetera billetera = new Billetera();
        billetera.setUsuario(jugador);
        billetera.setSaldoDisponible(new BigDecimal(disponible));
        return billeteraRepository.saveAndFlush(billetera);
    }

    private SolicitudCobro pagoDeInscripcion(String clave, BigDecimal monto) {
        return new SolicitudCobro(jugador.getId(), TipoMovimiento.INSCRIPCION, monto, torneo.getId(),
                inscripcion.getId(), clave, "Inscripción al torneo");
    }

    private Usuario usuario(String nombre) {
        Persona persona = new Persona();
        persona.setNombres(nombre);
        persona.setApellidos("Test");
        persona.setEstado(EstadoGeneral.ACTIVO);
        persona = personaRepository.save(persona);

        Usuario usuario = new Usuario();
        usuario.setUsername("b603_" + nombre);
        usuario.setEmail("b603_" + nombre + "@example.com");
        usuario.setEstado(EstadoUsuario.ACTIVO);
        usuario.setEmailVerificado(true);
        usuario.setPersona(persona);
        return usuarioRepository.save(usuario);
    }

    private Torneo torneo(Usuario organizador) {
        Torneo torneo = new Torneo();
        torneo.setOrganizador(organizador);
        torneo.setNombre("Torneo de prueba");
        torneo.setReglamentoUrl("https://reglamento");
        torneo.setDisciplina("Ajedrez");
        torneo.setModalidad(Modalidad.ONLINE);
        torneo.setTipoParticipante(TipoParticipante.INDIVIDUAL);
        torneo.setCupoMaximo(8);
        torneo.setCupoMinimo(2);
        torneo.setValorInscripcion(MIL);
        torneo.setCierreInscripcionEn(Instant.now());
        torneo.setFechaInicio(Instant.now().plus(1, ChronoUnit.DAYS));
        return torneo;
    }
}
