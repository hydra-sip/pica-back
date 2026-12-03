package com.hydra.pica.plataforma_pica.torneo.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;

import java.time.Instant;
import java.util.Set;

import com.hydra.pica.plataforma_pica.TestcontainersConfiguration;
import com.hydra.pica.plataforma_pica.common.email.EmailService;
import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import com.hydra.pica.plataforma_pica.torneo.domain.EstadoDesignacion;
import com.hydra.pica.plataforma_pica.torneo.domain.PermisoArbitro;
import com.hydra.pica.plataforma_pica.torneo.dto.ArbitroDetalle;
import com.hydra.pica.plataforma_pica.torneo.dto.DesignarArbitroRequest;
import com.hydra.pica.plataforma_pica.torneo.dto.InformacionTorneoRequest;
import com.hydra.pica.plataforma_pica.torneo.dto.MiDesignacion;
import com.hydra.pica.plataforma_pica.torneo.event.DesignacionRespondida;
import com.hydra.pica.plataforma_pica.torneo.repository.TorneoRepository;
import com.hydra.pica.plataforma_pica.user.domain.EstadoGeneral;
import com.hydra.pica.plataforma_pica.user.domain.EstadoUsuario;
import com.hydra.pica.plataforma_pica.user.domain.Persona;
import com.hydra.pica.plataforma_pica.user.domain.Usuario;
import com.hydra.pica.plataforma_pica.user.domain.UsuarioRol;
import com.hydra.pica.plataforma_pica.user.repository.PersonaRepository;
import com.hydra.pica.plataforma_pica.user.repository.RolRepository;
import com.hydra.pica.plataforma_pica.user.repository.UsuarioRepository;
import com.hydra.pica.plataforma_pica.user.repository.UsuarioRolRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;

/**
 * Aceptar y rechazar la designación (HU-807, PICA-313) contra Postgres: los caminos felices y el rol con baja lógica;
 * las demás reglas están en DesignacionesServiceTest. Los mails van después del commit, que en los tests no llega: el
 * aviso se llama a mano. Cada test hace rollback.
 */
@SpringBootTest
@ActiveProfiles("dev")
@Import(TestcontainersConfiguration.class)
@Transactional
class DesignacionesServiceIntegracionTest {

    @Autowired private DesignacionesService designacionesService;
    @Autowired private ArbitrosTorneoService arbitrosService;
    @Autowired private TorneoService torneoService;
    @Autowired private Arbitraje arbitraje;
    @Autowired private AvisoDesignacion avisoDesignacion;
    @Autowired private TorneoRepository torneoRepository;
    @Autowired private UsuarioRepository usuarioRepository;
    @Autowired private PersonaRepository personaRepository;
    @Autowired private RolRepository rolRepository;
    @Autowired private UsuarioRolRepository usuarioRolRepository;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private EntityManager entityManager;

    @MockitoBean private EmailService emailService;

    private Long organizador;
    private Long torneo;
    private Usuario arbitro;

    @BeforeEach
    void escenario() {
        organizador = usuario("org_desig", "ORGANIZADOR").getId();
        arbitro = usuario("juez_desig", "ARBITRO");
        torneo = torneoService.crear(organizador, new InformacionTorneoRequest("Apertura F5", "Fútbol 5", null, null,
                null, null, null, null, null, null, null, null, 16, 2, null, null)).id();
        arbitrosService.designar(organizador, torneo,
                new DesignarArbitroRequest(arbitro.getId(), Set.of(PermisoArbitro.RESOLVER_OBJECIONES)));
    }

    @Test
    void elArbitroVeLaDesignacionConElTorneoYLosPermisosPropuestos() {
        assertThat(designacionesService.mias(arbitro.getId())).singleElement().satisfies(d -> {
            assertThat(d.torneoId()).isEqualTo(torneo);
            assertThat(d.torneo()).isEqualTo("Apertura F5");
            assertThat(d.organizador()).isEqualTo("org_desig Test");
            assertThat(d.estado()).isEqualTo(EstadoDesignacion.PENDIENTE);
            assertThat(d.permisos()).containsExactly(PermisoArbitro.RESOLVER_OBJECIONES);
            assertThat(d.disciplina()).isEqualTo("Fútbol 5");
        });
        assertThat(designacionesService.mias(organizador)).isEmpty();
    }

    @Test
    void alAceptarArbitraConLosPermisosDefinidosYSeLeAvisaAlOrganizador() {
        MiDesignacion aceptada = designacionesService.aceptar(arbitro.getId(), torneo, true);

        assertThat(aceptada.estado()).isEqualTo(EstadoDesignacion.ACEPTADO);
        assertThat(arbitraje.puedeArbitrar(torneo, arbitro.getId(), PermisoArbitro.RESOLVER_OBJECIONES)).isTrue();
        assertThat(arbitraje.puedeArbitrar(torneo, arbitro.getId(), PermisoArbitro.CARGAR_RESULTADOS)).isFalse();

        avisoDesignacion.avisarRespuesta(new DesignacionRespondida(torneo, arbitro.getId(), EstadoDesignacion.ACEPTADO));
        verify(emailService).enviarAviso(eq("org_desig@example.com"),
                eq("juez_desig Test aceptó ser árbitro de Apertura F5"), contains("resolver objeciones"));
    }

    @Test
    void alRechazarNoQuedaComoArbitroYSeLeAvisaAlOrganizadorConElMotivo() {
        MiDesignacion rechazada = designacionesService.rechazar(arbitro.getId(), torneo, "  Viajo ese fin de semana ");

        assertThat(rechazada.estado()).isEqualTo(EstadoDesignacion.RECHAZADO);
        assertThat(rechazada.motivoRechazo()).isEqualTo("Viajo ese fin de semana");
        assertThat(rechazada.respondidoEn()).isNotNull();
        assertThat(arbitrosService.listar(organizador, torneo)).singleElement()
                .extracting(ArbitroDetalle::motivoRechazo).isEqualTo("Viajo ese fin de semana");
        assertThat(torneoRepository.esArbitro(torneo, arbitro.getId())).isFalse();
        assertThat(arbitraje.puedeArbitrar(torneo, arbitro.getId(), PermisoArbitro.RESOLVER_OBJECIONES)).isFalse();
        assertThat(arbitrosService.listar(organizador, torneo)).extracting(ArbitroDetalle::estado)
                .containsExactly(EstadoDesignacion.RECHAZADO);

        avisoDesignacion.avisarRespuesta(new DesignacionRespondida(torneo, arbitro.getId(), EstadoDesignacion.RECHAZADO));
        verify(emailService).enviarAviso(eq("org_desig@example.com"),
                eq("juez_desig Test rechazó ser árbitro de Apertura F5"), contains("Motivo: Viajo ese fin de semana"));
    }

    @Test
    void sinElRolDeArbitroNoAcepta() {
        jdbc.update("UPDATE usuario_rol SET eliminado_en = now() WHERE usuario_id = ?", arbitro.getId());
        entityManager.clear();

        assertThatThrownBy(() -> designacionesService.aceptar(arbitro.getId(), torneo, true))
                .extracting("codigo").isEqualTo(CodigoError.USUARIO_NO_ES_ARBITRO);
    }

    private Usuario usuario(String nombre, String rol) {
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
        usuario = usuarioRepository.save(usuario);
        UsuarioRol asignacion = new UsuarioRol(usuario, rolRepository.findByNombre(rol).orElseThrow());
        asignacion.setAsignadoEn(Instant.now());
        usuarioRolRepository.save(asignacion);
        return usuario;
    }
}
